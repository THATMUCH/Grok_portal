package com.portalmuse.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimeRequestTest {
    private fun asked(phrase: String) = LocalRequest.parse(phrase)

    private fun timer(seconds: Long, label: String? = null) = LocalRequest.StartTimer(seconds, label)

    @Test fun timersAreStartedAloud() {
        for ((phrase, wanted) in listOf(
            "Mets un minuteur de 10 minutes." to timer(600),
            "lance un minuteur de cinq minutes pour les pâtes" to timer(300, "les pâtes"),
            "minuteur 3 minutes" to timer(180),
            "mets un minuteur d'une heure" to timer(3_600),
            "mets un minuteur de 1h30" to timer(5_400),
            "mets un minuteur de 2 minutes et demie" to timer(150),
            "mets un minuteur de 1 minute 30 secondes" to timer(90),
            "mets un minuteur d'une demi-heure" to timer(1_800),
            "réveille-moi dans 20 minutes" to timer(1_200),
            "Set a timer for 5 minutes" to timer(300),
            "start a 30 second timer" to timer(30),
        )) assertEquals(phrase, wanted, asked(phrase))
    }

    private fun alarm(hour: Int, minute: Int = 0, station: String? = null) =
        LocalRequest.SetAlarm(hour, minute, Stations.byId(station))

    @Test fun alarmsAreSetAloud() {
        for ((phrase, wanted) in listOf(
            "Réveille-moi à 7 heures." to alarm(7),
            "réveille moi demain à 6h45" to alarm(6, 45),
            "mets un réveil à 7:30" to alarm(7, 30),
            "mets le réveil à sept heures et demie" to alarm(7, 30),
            "alarme à midi" to alarm(12),
            "mets une alarme à 8 heures moins le quart" to alarm(7, 45),
            "réveille-moi à 9 heures du soir" to alarm(21),
            "réveille moi à 7 h avec fip" to alarm(7, 0, "fip"),
            "wake me up at 7" to alarm(7),
            "set an alarm for 7 30 pm" to alarm(19, 30),
        )) assertEquals(phrase, wanted, asked(phrase))
    }

    @Test fun otherTalkAndImpossibleTimesAreLeftAlone() {
        for (phrase in listOf("il faut dix minutes pour cuire les pâtes", "à quelle heure dois-je me réveiller",
            "mets un minuteur de 1 seconde", "réveille-moi à 31 heures", "mets un réveil à 7 heures 90",
            "le minuteur a sonné il y a 3 minutes")) {
            assertNull(phrase, asked(phrase))
        }
        assertEquals(LocalRequest.StopAlarm, asked("arrête le réveil"))
        assertEquals(LocalRequest.StopTimer, asked("arrête le minuteur"))
    }
}
