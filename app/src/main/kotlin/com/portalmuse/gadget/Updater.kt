package com.portalmuse.gadget

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings as SystemSettings
import android.util.Log
import android.widget.Toast
import com.portalmuse.core.Release
import com.portalmuse.core.UpdateClient
import com.portalmuse.core.tr
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

private const val TAG = "PortalMuse"
private const val FILE = "update.apk"

/**
 * Updates the app from the releases of its repository, only when the person asks. The file is installed only if
 * it is this app, newer, and signed with the same key; Android checks the signature again, and asks the person
 * to confirm on screen.
 */
object Updater {
    private val main = Handler(Looper.getMainLooper())
    private val busy = AtomicBoolean()

    private fun client(context: Context) =
        UpdateClient(OkHttpClient(), MuseHttp.userAgent(context), BuildConfig.UPDATE_REPOSITORY)

    fun installedBuild(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    /** [done] runs on the main thread: a newer release, or `null` and the sentence to show. */
    fun check(context: Context, done: (release: Release?, message: String) -> Unit) {
        val app = context.applicationContext
        thread(name = "update-check") {
            // Said in the logs: without it no update could be accepted.
            Log.i(TAG, "update: own signature readable: ${signers(app, app.packageCodePath) != null}")
            val installed = installedBuild(app)
            val (release, message) = try {
                val latest = client(app).latest()
                Log.i(TAG, "update: installed $installed, latest ${latest?.build}")
                if (latest != null && latest.build > installed) {
                    latest to tr(
                        "Version ${latest.build} is available (${latest.size / 1_000_000} MB). Installed: $installed.",
                        "La version ${latest.build} est disponible (${latest.size / 1_000_000} Mo). Installée : $installed.",
                    )
                } else {
                    null to tr("Version $installed is up to date.", "La version $installed est à jour.")
                }
            } catch (e: IOException) {
                Log.w(TAG, "update: check failed (${e.javaClass.simpleName})")
                null to tr("GitHub does not answer. Try again later.", "GitHub ne répond pas. Réessayez plus tard.")
            }
            main.post { done(release, message) }
        }
    }

    /** False if the person must first allow this app to install; the setting is then opened. */
    fun allowed(context: Context): Boolean {
        if (context.packageManager.canRequestPackageInstalls()) return true
        context.startActivity(
            Intent(SystemSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return false
    }

    fun install(context: Context, release: Release) {
        val app = context.applicationContext
        if (!busy.compareAndSet(false, true)) return
        say(app, tr("Downloading version ${release.build}…", "Téléchargement de la version ${release.build}…"))
        thread(name = "update") {
            val file = File(app.cacheDir, FILE)
            try {
                client(app).download(release, file) { Log.i(TAG, "update: downloaded $it %") }
                val refusal = refusal(app, file)
                if (refusal != null) {
                    Log.w(TAG, "update refused: $refusal")
                    say(app, tr("This file cannot be installed: $refusal.", "Ce fichier ne peut pas être installé."))
                } else {
                    commit(app, file)
                }
            } catch (e: IOException) {
                Log.w(TAG, "update failed (${e.javaClass.simpleName}: ${e.message})")
                say(app, tr("The download failed.", "Le téléchargement a échoué."))
            } finally {
                file.delete()
                busy.set(false)
            }
        }
    }

    /** Why the file must not be installed; `null` if it may. */
    private fun refusal(context: Context, file: File): String? {
        val info = context.packageManager.getPackageArchiveInfo(file.path, 0) ?: return "unreadable package"
        if (info.packageName != context.packageName) return "another app"
        if (info.longVersionCode <= installedBuild(context)) return "not newer"
        val mine = signers(context, context.packageCodePath) ?: return "own signature unreadable"
        if (signers(context, file.path) != mine) return "signed with another key"
        return null
    }

    /** The digests of the certificates that signed a package file. */
    @Suppress("DEPRECATION")
    private fun signers(context: Context, path: String): Set<String>? {
        val packages = context.packageManager
        fun read(flags: Int): PackageInfo? = packages.getPackageArchiveInfo(path, flags)
        // Android 10 does not always fill the newer field for a file: the older one is the fallback.
        val certificates = read(PackageManager.GET_SIGNING_CERTIFICATES)?.signingInfo?.apkContentsSigners
            ?: read(PackageManager.GET_SIGNATURES)?.signatures
        return certificates?.takeIf { it.isNotEmpty() }?.map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }?.toSet()
    }

    @Throws(IOException::class)
    private fun commit(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite(FILE, 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            // The system adds its answer to this intent: it stays open to changes.
            val answer = PendingIntent.getBroadcast(
                context, id, Intent(context, InstallReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT,
            )
            // The system's screen covers the kiosk, which must come back after the update.
            KioskReturn.expectUpdate(context)
            session.commit(answer.intentSender)
        }
    }

    fun say(context: Context, message: String) {
        main.post { Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show() }
    }
}

/** What the system's installer answers. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Log.i(TAG, "update: installer status $status")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                Updater.say(context, tr("Update cancelled.", "Mise à jour annulée."))
            else -> Updater.say(context, tr("Installation failed.", "L'installation a échoué."))
        }
    }
}
