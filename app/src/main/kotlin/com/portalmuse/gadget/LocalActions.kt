package com.portalmuse.gadget

import android.content.Context
import android.widget.Toast
import com.portalmuse.core.Alarm
import com.portalmuse.core.LocalRequest
import com.portalmuse.core.tr

/** Carries out what was asked aloud during a call; a beep says it is done. */
object LocalActions {
    /** [onScreen]: the home screen must be looked at again. */
    fun apply(context: Context, request: LocalRequest, onScreen: (dimNow: Boolean) -> Unit) {
        val settings = Settings(context)
        when (request) {
            is LocalRequest.Volume -> Loudness.apply(context, request.request)
            is LocalRequest.Night -> {
                settings.changeNight { it.force(request.on, Clock.minuteOfDay(), System.currentTimeMillis()) }
                onScreen(request.on)
            }
            is LocalRequest.PlayRadio -> RadioCenter.play(context, request.station ?: RadioCenter.last(context))
            LocalRequest.StopRadio -> RadioCenter.stop()
            LocalRequest.StopTimer -> {
                // The ringing ones if any; otherwise all those running.
                if (TimerCenter.ringing.isNotEmpty()) TimerCenter.stopRinging() else TimerCenter.cancel(null)
            }
            LocalRequest.StopAlarm -> AlarmCenter.stopRinging()
            is LocalRequest.RunRoutine -> Routines.run(context, request.routine)
            is LocalRequest.Cooking -> ScreenBridge.presenter?.moveRecipe(request.move)
            is LocalRequest.StartTimer -> {
                if (TimerCenter.start(request.seconds * 1000, request.label) == null) {
                    say(context, tr("Too many timers already.", "Il y a déjà trop de minuteurs."))
                }
            }
            is LocalRequest.SetAlarm -> {
                val alarm = Alarm(0, request.hour, request.minute, emptySet(), null, request.station?.id)
                val saved = AlarmCenter.add(alarm)
                say(
                    context,
                    if (saved == null) tr("Too many alarms already.", "Il y a déjà trop de réveils.")
                    else tr("Alarm set for ${alarm.time}.", "Réveil réglé à ${alarm.time}."),
                )
            }
            is LocalRequest.Lights -> HueCenter.switch(context, request.room, request.on)
            is LocalRequest.LightLevel -> HueCenter.level(context, request.room.name, request.percent, request.step)
            is LocalRequest.LightColored -> HueCenter.color(context, request.room.name, request.color)
            is LocalRequest.LightScene -> HueCenter.scene(context, request.scene, request.room)
        }
        Chime.heard()
    }

    private fun say(context: Context, message: String) =
        Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
}
