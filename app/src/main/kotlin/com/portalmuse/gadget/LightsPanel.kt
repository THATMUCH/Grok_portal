package com.portalmuse.gadget

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.portalmuse.core.LightColor
import com.portalmuse.core.Room
import com.portalmuse.core.Scene
import com.portalmuse.core.tr
import java.io.IOException
import kotlin.concurrent.thread

private const val CLOSE_AFTER_MS = 60_000L
private const val STEP = 20

/** The Hue lights, room by room: on or off, brighter or dimmer. */
class LightsPanel(private val activity: Activity, root: FrameLayout, private val onVisibility: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val idle = Runnable { close() }
    private val status = Ui.label(activity, 24f, Ui.MUTED)
    private val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private var scenes = emptyList<Scene>()
    /** Only the answer to the latest reading is shown. */
    private var reading = 0

    private val panel = object : FrameLayout(activity) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            closeLater()
            return super.dispatchTouchEvent(event)
        }
    }.apply {
        setBackgroundColor(Ui.PANEL)
        isClickable = true
        visibility = View.GONE
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(64), dp(40), dp(64), dp(24))
            val header = LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    Ui.label(activity, 40f).apply { text = tr("Lights", "Lumières") },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                )
                addView(button(tr("All off", "Tout éteindre"), Ui.SURFACE) { order(null, false, null) }, size(260))
                addView(button(tr("All on", "Tout allumer"), Ui.SURFACE) { order(null, true, null) }, size(260))
                addView(
                    Ui.round(activity, R.drawable.ic_close, Ui.SURFACE, tr("Close", "Fermer"))
                        .apply { setOnClickListener { close() } },
                    LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginStart = dp(24) },
                )
            }
            addView(header)
            addView(status, Ui.spaced(activity, top = 12))
            addView(
                ScrollView(activity).apply { addView(list) },
                LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) },
            )
        }
        addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    init {
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    val isOpen get() = panel.visibility == View.VISIBLE

    fun open() {
        list.removeAllViews()
        status.text = tr("Reaching the bridge…", "Connexion au pont…")
        panel.visibility = View.VISIBLE
        closeLater()
        onVisibility()
        read()
    }

    fun close() {
        if (!isOpen) return
        main.removeCallbacks(idle)
        panel.visibility = View.GONE
        onVisibility()
    }

    private fun closeLater() {
        main.removeCallbacks(idle)
        main.postDelayed(idle, CLOSE_AFTER_MS)
    }

    private fun read() {
        val asked = ++reading
        thread(name = "lights-read") {
            val rooms = try {
                HueCenter.rooms(activity)
            } catch (e: IOException) {
                null
            }
            val found = try {
                if (rooms == null) emptyList() else HueCenter.scenes(activity)
            } catch (e: IOException) {
                emptyList()
            }
            main.post {
                if (asked == reading) {
                    scenes = found
                    show(rooms)
                }
            }
        }
    }

    private fun show(rooms: List<Room>?) {
        list.removeAllViews()
        status.text = when {
            rooms == null -> HueCenter.unreachable()
            rooms.isEmpty() -> tr(
                "No room yet: create one in the Hue app.",
                "Aucune pièce : créez-en une dans l'application Hue.",
            )
            else -> ""
        }
        for (room in rooms.orEmpty()) list.addView(row(room), Ui.spaced(activity, top = 12))
    }

    /** On one line; upright, the name above its buttons. */
    private fun row(room: Room) = LinearLayout(activity).apply {
        val narrow = Ui.narrow(activity)
        orientation = if (narrow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val name = Ui.label(activity, 30f).apply { text = room.name }
        addView(
            name,
            if (narrow) LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            else LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        val controls = if (narrow) LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL } else this
        if (narrow) addView(controls, Ui.spaced(activity, top = 8))
        controls.addView(button(tr("Mood", "Ambiance"), Ui.SURFACE) { choose(room) }, size(180))
        room.brightness?.let { level ->
            controls.addView(
                button("−", Ui.SURFACE) { order(room.name, true, (level - STEP).coerceAtLeast(1)) }, size(104),
            )
            controls.addView(
                Ui.label(activity, 26f, Ui.MUTED).apply {
                    text = if (room.on) "$level %" else "–"
                    gravity = Gravity.CENTER
                },
                LinearLayout.LayoutParams(dp(if (narrow) 90 else 120), WRAP_CONTENT),
            )
            controls.addView(
                button("+", Ui.SURFACE) { order(room.name, true, (level + STEP).coerceAtMost(100)) }, size(104),
            )
        }
        controls.addView(
            button(
                if (room.on) tr("On", "Allumé") else tr("Off", "Éteint"),
                if (room.on) Ui.ACCENT else Ui.SURFACE,
            ) { order(room.name, !room.on, null) },
            size(if (narrow) 170 else 220),
        )
    }

    /** The scenes saved for the room, then the colours. */
    private fun choose(room: Room) {
        val mine = scenes.filter { it.roomId == room.id }
        val names = mine.map { it.name } + LightColor.entries.map { it.label }
        AlertDialog.Builder(activity, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(room.name)
            .setItems(names.toTypedArray()) { _, which ->
                status.text = ""
                if (which < mine.size) {
                    HueCenter.scene(activity, mine[which].name, room.name)
                    main.postDelayed({ if (isOpen) read() }, 1_500)
                } else {
                    HueCenter.change(activity, room.name, true, null, LightColor.entries[which - mine.size]) { done(it) }
                }
            }
            .setNegativeButton(tr("Close", "Fermer"), null)
            .show()
    }

    private fun order(room: String?, on: Boolean, brightness: Int?) {
        status.text = ""
        HueCenter.change(activity, room, on, brightness) { done(it) }
    }

    private fun done(ok: Boolean) {
        if (!isOpen) return
        if (ok) read() else status.text = HueCenter.unreachable()
    }

    private fun button(text: String, fill: Int, run: () -> Unit) =
        Ui.pill(activity, text, fill).apply { setOnClickListener { run() } }

    private fun size(width: Int) = LinearLayout.LayoutParams(dp(width), dp(72)).apply { marginStart = dp(16) }

    private fun dp(value: Int) = Ui.dp(activity, value)
}
