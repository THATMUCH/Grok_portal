package com.portalmuse.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TilesTest {
    private val shown = mutableListOf<TileSet>()
    private var visible = true
    private val commands = TileCommands(object : TileHost {
        override fun showTiles(set: TileSet): Boolean {
            if (visible) shown.add(set)
            return visible
        }
    })

    private fun run(params: String) = commands.run("display.tiles", JSONObject(params))!!

    @Test fun tilesAreShown() {
        val answer = run(
            """{"title":"Météo","tiles":[{"label":"Demain","value":"8°","detail":"Pluie","icon":"🌧"},
               {"label":"Lundi","value":11}]}""",
        )
        assertTrue(answer.getBoolean("ok"))
        assertEquals("Météo", shown.single().title)
        assertEquals(Tile("Demain", "8°", "Pluie", "🌧"), shown.single().tiles[0])
        assertEquals(Tile("Lundi", "11", null, null), shown.single().tiles[1])
    }

    @Test fun kindsOfTilesAreRead() {
        val answer = run(
            """{"layout":"list","tiles":[
               {"label":"Ligne 13","value":"Coupée","color":"red"},
               {"label":"Action","value":"12,4","points":[1,2.5,2]},
               {"label":"Colis","progress":60},
               {"label":"Plan","image":"https://example.com/m.png"}]}""",
        )
        assertTrue(answer.toString(), answer.getBoolean("ok"))
        val set = shown.single()
        assertTrue(set.asList)
        assertEquals(TileColor.RED, set.tiles[0].color)
        assertEquals(listOf(1.0, 2.5, 2.0), set.tiles[1].points)
        assertEquals(60, set.tiles[2].progress)
        assertEquals("https://example.com/m.png", set.tiles[3].image)
        val nine = (1..9).joinToString(",") { """{"label":"a","value":"b"}""" }
        for (bad in listOf("""{"layout":"wide","tiles":[{"label":"a","value":"b"}]}""",
            """{"layout":"list","tiles":[$nine]}""")) {
            assertFalse(bad, run(bad).getBoolean("ok"))
        }
        for (field in listOf("\"color\":\"mauve\"", "\"points\":[1]", "\"points\":[1,\"a\"]", "\"progress\":101",
            "\"image\":\"http://example.com/a\"", "\"image\":7")) {
            assertFalse(field, run("""{"tiles":[{"label":"a","value":"b",$field}]}""").getBoolean("ok"))
        }
        assertEquals(1, shown.size)
    }

    @Test fun invalidTilesAreRefused() {
        val seven = (1..7).joinToString(",") { """{"label":"a","value":"b"}""" }
        for (bad in listOf("{}", """{"tiles":[]}""", """{"tiles":[$seven]}""", """{"tiles":["x"]}""",
            """{"tiles":[{"label":"a"}]}""", """{"tiles":[{"value":"a"}]}""")) {
            assertFalse(bad, run(bad).getBoolean("ok"))
        }
        assertTrue(shown.isEmpty())
        visible = false
        assertFalse(run("""{"tiles":[{"label":"a","value":"b"}]}""").getBoolean("ok"))
        assertNull(commands.run("radio.play", JSONObject()))
    }

    private val answer = "Demain il fera huit degrés avec de la pluie."

    private fun heard(item: String, text: String) = CallEvent.Heard(item, text, true)

    @Test fun eachAnswerIsAskedOnScreenWithItsQuestion() {
        val exchange = TileExchange()
        assertNull(exchange.accept(CallEvent.Words(answer, true)))
        assertNull(exchange.accept(CallEvent.Heard("i1", "Quel", false)))
        assertNull(exchange.accept(heard("i1", "Quel temps « demain » ?")))
        assertNull(exchange.accept(CallEvent.Words("Je regarde.", true)))
        assertNull(exchange.accept(CallEvent.Words("Demain il fera", false)))
        val request = exchange.accept(CallEvent.Words(answer, true))!!
        assertTrue(request, "Quel temps demain ?" in request && answer in request && "display.tiles" in request)
        // A second reply to the same question may carry the facts.
        assertNotNull(exchange.accept(CallEvent.Words(answer, true)))
    }

    @Test fun droppedOrDeviceRequestsAskNothing() {
        val exchange = TileExchange()
        exchange.accept(heard("i1", "bla bla"))
        exchange.accept(CallEvent.Ignored("i1"))
        assertNull(exchange.accept(CallEvent.Words(answer, true)))
        exchange.accept(heard("i2", "éteins les lumières"))
        exchange.accept(CallEvent.Local(LocalRequest.Lights(false, null)))
        assertNull(exchange.accept(CallEvent.Words(answer, true)))
        exchange.accept(heard("i3", "et lundi ?"))
        exchange.accept(CallEvent.Ignored("i2"))
        assertNotNull(exchange.accept(CallEvent.Words(answer, true)))
    }
}
