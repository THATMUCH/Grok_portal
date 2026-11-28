package com.portalmuse.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.security.KeyStore
import java.security.cert.CertificateException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

private const val KEY = "abcdefghij0123456789"
private const val GROUPS = """{
    "1":{"name":"Salon","type":"Room","state":{"any_on":true},"action":{"bri":127}},
    "2":{"name":"Chambre d'amis","type":"Room","state":{"any_on":false},"action":{"on":false}},
    "3":{"name":"Coin lecture","type":"Zone","state":{"any_on":false},"action":{"bri":1}},
    "4":{"name":"TV","type":"Entertainment","state":{"any_on":false},"action":{}},
    "x":{"name":"Odd","type":"Room"}}"""

class HueTest {
    private class FakeBridge(var answer: (String, String) -> String = { _, _ -> GROUPS }) : HueTransport {
        val calls = mutableListOf<Triple<String, String, String?>>()
        override fun call(method: String, path: String, body: String?): String {
            calls.add(Triple(method, path, body))
            return answer(method, path)
        }
    }

    @Test fun pairingWaitsForTheButton() {
        val waiting = FakeBridge { _, _ -> """[{"error":{"type":101,"description":"link button not pressed"}}]""" }
        assertNull(HueApi.pair(waiting))
        assertEquals("POST", waiting.calls.single().first)
        assertEquals("/api", waiting.calls.single().second)
        assertEquals(KEY, HueApi.pair(FakeBridge { _, _ -> """[{"success":{"username":"$KEY"}}]""" }))
        assertThrows(HueRefused::class.java) { HueApi.pair(FakeBridge { _, _ -> """[{"error":{"type":7}}]""" }) }
        for (bad in listOf("x", "[]", """[{"success":{"username":"a/../b"}}]""")) {
            assertThrows(bad, IOException::class.java) { HueApi.pair(FakeBridge { _, _ -> bad }) }
        }
    }

    @Test fun roomsAndZonesAreListedByName() {
        val rooms = HueApi.rooms(FakeBridge(), KEY)
        assertEquals(listOf("Chambre d'amis", "Coin lecture", "Salon"), rooms.map { it.name })
        assertEquals(Room("1", "Salon", true, 50), rooms[2])
        assertNull(rooms[0].brightness)
        assertEquals(1, rooms[1].brightness)
    }

    @Test fun aRefusalIsToldApartFromAnUnreadableAnswer() {
        val refused = FakeBridge { _, _ -> """[{"error":{"type":1,"description":"unauthorized user"}}]""" }
        assertEquals(1, assertThrows(HueRefused::class.java) { HueApi.rooms(refused, KEY) }.type)
        assertThrows(IOException::class.java) { HueApi.rooms(FakeBridge { _, _ -> "<html>" }, KEY) }
        assertThrows(HueRefused::class.java) { HueApi.set(refused, KEY, "1", true, null) }
    }

    private fun sent(on: Boolean?, brightness: Int?): JSONObject {
        val bridge = FakeBridge { _, _ -> """[{"success":{}}]""" }
        HueApi.set(bridge, KEY, "1", on, brightness)
        assertEquals("/api/$KEY/groups/1/action", bridge.calls.single().second)
        return JSONObject(bridge.calls.single().third!!)
    }

    @Test fun ordersSwitchAndDim() {
        assertEquals(false, sent(false, null).getBoolean("on"))
        assertFalse(sent(false, 80).has("bri"))
        assertEquals(true, sent(null, 100).getBoolean("on"))
        assertEquals(254, sent(null, 100).getInt("bri"))
        assertEquals(3, sent(null, 1).getInt("bri"))
        assertThrows(IllegalArgumentException::class.java) { HueApi.set(FakeBridge(), KEY, "1/..", true, null) }
        assertThrows(IllegalArgumentException::class.java) { HueApi.set(FakeBridge(), KEY, "1", null, null) }
    }

    @Test fun onlyHomeNetworkAddressesAreReached() {
        for (good in listOf("192.168.1.20", "10.0.0.2", "172.16.4.4", "172.31.0.1", "169.254.10.10")) {
            assertTrue(good, HueHttps.isHomeAddress(good))
        }
        for (bad in listOf("8.8.8.8", "172.32.0.1", "127.0.0.1", "192.168.1.300", "bridge.local", "example.com",
            "192.168.1.1.example.com", "::1", "")) {
            assertFalse(bad, HueHttps.isHomeAddress(bad))
        }
        assertThrows(IllegalArgumentException::class.java) { HueHttps("93.184.216.34", null) }
    }

    /** Two real certificates, from the machine's own trust store. */
    private fun certificates() = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(null as KeyStore?) }.trustManagers.filterIsInstance<X509TrustManager>()
        .first().acceptedIssuers.take(2)

    @Test fun theFirstCertificateIsTheOnlyOneAccepted() {
        val (first, second) = certificates()
        val trust = PinnedTrust(null)
        trust.checkServerTrusted(arrayOf(first), "ECDHE_ECDSA")
        val pin = trust.pin!!
        trust.checkServerTrusted(arrayOf(first), "ECDHE_ECDSA")
        assertThrows(CertificateException::class.java) { trust.checkServerTrusted(arrayOf(second), "ECDHE_ECDSA") }
        assertThrows(CertificateException::class.java) { PinnedTrust(pin).checkServerTrusted(arrayOf(second), "x") }
        assertThrows(CertificateException::class.java) { PinnedTrust(pin).checkServerTrusted(emptyArray(), "x") }
    }

    private class Home(var down: Boolean = false) : LightsHost {
        val orders = mutableListOf<Triple<String, Boolean?, Int?>>()
        val colors = mutableListOf<LightColor>()
        val recalled = mutableListOf<String>()
        override fun scenes() = listOf(Scene("a1", "Lecture", "1"), Scene("b2", "Nuit", "2"))
        override fun recall(scene: Scene) {
            recalled.add(scene.id)
        }
        override fun rooms(): List<Room> {
            if (down) throw IOException("off")
            return listOf(Room("1", "Salon", true, 50), Room("2", "Chambre d'amis", false, null))
        }
        override fun setRoom(roomId: String, on: Boolean?, brightness: Int?, color: LightColor?) {
            orders.add(Triple(roomId, on, brightness))
            color?.let(colors::add)
        }
    }

    private fun run(home: Home, command: String, params: String = "{}") =
        LightsCommands(home).run(command, JSONObject(params))!!

    @Test fun museListsAndDrivesTheLights() {
        val home = Home()
        val rooms = run(home, "lights.list").getJSONObject("payload").getJSONArray("rooms")
        assertEquals("Salon", rooms.getJSONObject(0).getString("name"))
        assertFalse(rooms.getJSONObject(1).has("brightness"))
        assertFalse(rooms.getJSONObject(0).has("id"))
        assertTrue(run(home, "lights.set", """{"room":"le salon","brightness":30}""").getBoolean("ok"))
        assertTrue(run(home, "lights.set", """{"room":"all","on":false}""").getBoolean("ok"))
        assertEquals(listOf(Triple("1", null, 30), Triple("0", false, null)), home.orders)
    }

    @Test fun invalidOrdersChangeNothing() {
        val home = Home()
        for (bad in listOf("{}", """{"on":true}""", """{"room":"Salon"}""", """{"room":"Cave","on":true}""",
            """{"room":"Salon","on":"yes"}""", """{"room":"Salon","brightness":0}""",
            """{"room":"Salon","brightness":"max"}""")) {
            assertFalse(bad, run(home, "lights.set", bad).getBoolean("ok"))
        }
        assertTrue(home.orders.isEmpty())
        assertFalse(run(Home(down = true), "lights.list").getBoolean("ok"))
        assertNull(LightsCommands(home).run("radio.play", JSONObject()))
    }

    private val names = Surroundings(
        listOf("Salon", "Chambre d'amis", "Entrée", "Living room"), listOf("Lecture", "Détente", "Coucher de soleil"),
    )

    private fun asked(phrase: String) = LocalRequest.parse(phrase, null, names)

    @Test fun lightsAreAskedAloud() {
        assertEquals(LocalRequest.Lights(true, "Salon"), asked("Allume la lumière du salon."))
        assertEquals(LocalRequest.Lights(false, "Salon"), asked("Hey Muse, éteins les lumières dans le salon"))
        assertEquals(LocalRequest.Lights(true, "Entrée"), asked("allume la lumière de l'entrée"))
        assertEquals(LocalRequest.Lights(false, "Chambre d'amis"), asked("éteins la lampe de la chambre d'amis"))
        assertEquals(LocalRequest.Lights(false, null), asked("Éteins les lumières, s'il te plaît."))
        assertEquals(LocalRequest.Lights(false, null), asked("éteins toutes les lumières dans toute la maison"))
        assertEquals(LocalRequest.Lights(true, "Living room"), asked("Turn on the living room lights"))
        assertEquals(LocalRequest.Lights(false, "Living room"), asked("turn the living room light off"))
        assertEquals(LocalRequest.Lights(false, null), asked("Switch off all the lights"))
    }

    @Test fun transcriptionsAndShortFormsAreUnderstood() {
        assertEquals(LocalRequest.Lights(false, "Salon"), asked("Éteint la lumière du salon."))
        assertEquals(LocalRequest.Lights(true, "Salon"), asked("Allumes la lumière du salon"))
        assertEquals(LocalRequest.Lights(true, "Salon"), asked("Mets la lumière dans le salon"))
        assertEquals(LocalRequest.Lights(true, "Salon"), asked("Hey Muse, allume le salon"))
        assertEquals(LocalRequest.Lights(false, "Entrée"), asked("tu peux éteindre l'entrée ?"))
        assertEquals(LocalRequest.Lights(false, "Chambre d'amis"), asked("éteint la chambre d'amis"))
        assertEquals(LocalRequest.StopRadio, asked("éteint la radio"))
        assertNull(asked("allume la télé"))
        assertNull(asked("mets le salon en ordre"))
        assertEquals(LocalRequest.LightLevel(RoomChoice(null), 50, null), asked("mets la lumière à 50"))
    }

    @Test fun museColoursAndRecalls() {
        val home = Home()
        assertTrue(run(home, "lights.set", """{"room":"Salon","color":"blue"}""").getBoolean("ok"))
        assertTrue(run(home, "lights.set", """{"room":"Salon","scene":"lecture"}""").getBoolean("ok"))
        assertFalse(run(home, "lights.set", """{"room":"Salon","scene":"Nuit"}""").getBoolean("ok"))
        assertFalse(run(home, "lights.set", """{"room":"Salon","color":"beige"}""").getBoolean("ok"))
        assertEquals(listOf(LightColor.BLUE), home.colors)
        assertEquals(listOf("a1"), home.recalled)
        assertEquals(1, home.orders.size)
        val listed = run(home, "lights.list").getJSONObject("payload").getJSONArray("rooms")
        assertEquals("Lecture", listed.getJSONObject(0).getJSONArray("scenes").getString(0))
    }

    @Test fun coloursAndScenesAreSentToTheBridge() {
        val bridge = FakeBridge { _, _ -> """[{"success":{}}]""" }
        HueApi.set(bridge, KEY, "1", null, null, LightColor.BLUE)
        HueApi.set(bridge, KEY, "1", true, 40, LightColor.WARM)
        HueApi.recall(bridge, KEY, Scene("ab-12", "x", "3"))
        val bodies = bridge.calls.map { JSONObject(it.third!!) }
        assertEquals(46_920, bodies[0].getInt("hue"))
        assertEquals(400, bodies[1].getInt("ct"))
        assertFalse(bodies[1].has("hue"))
        assertEquals("ab-12", bodies[2].getString("scene"))
        assertEquals("/api/$KEY/groups/3/action", bridge.calls[2].second)
        val listed = FakeBridge { _, _ ->
            """{"ab":{"name":"Lecture","group":"1"},"cd":{"name":"Sans pièce"},"e/f":{"name":"x","group":"1"}}"""
        }
        assertEquals(listOf(Scene("ab", "Lecture", "1")), HueApi.scenes(listed, KEY))
    }

    private fun room(name: String?) = RoomChoice(name)

    @Test fun brightnessIsAskedAloud() {
        assertEquals(LocalRequest.LightLevel(room("Salon"), 30, null), asked("Mets le salon à 30 %"))
        assertEquals(LocalRequest.LightLevel(room("Salon"), 50, null), asked("mets la lumière du salon à cinquante pour cent"))
        assertEquals(LocalRequest.LightLevel(room(null), 80, null), asked("règle les lumières à 80"))
        assertEquals(LocalRequest.LightLevel(room("Entrée"), null, -25), asked("Baisse la lumière de l'entrée"))
        assertEquals(LocalRequest.LightLevel(room(null), null, 25), asked("Hey Muse, monte les lumières"))
        assertEquals(LocalRequest.LightLevel(room("Living room"), 20, null), asked("Set the living room lights to 20 percent"))
        assertEquals(LocalRequest.LightLevel(room("Living room"), null, -25), asked("dim the living room lights"))
        assertEquals(LocalRequest.Volume(VolumeRequest.Level(50)), asked("mets le son à 50"))
        assertNull(asked("mets le minuteur à 5"))
    }

    @Test fun coloursAndScenesAreAskedAloud() {
        assertEquals(LocalRequest.LightColored(room("Salon"), LightColor.RED), asked("Mets le salon en rouge"))
        assertEquals(LocalRequest.LightColored(room("Salon"), LightColor.BLUE), asked("mets la lumière du salon en bleu"))
        assertEquals(LocalRequest.LightColored(room("Salon"), LightColor.WARM), asked("lumière blanc chaud dans le salon"))
        assertEquals(LocalRequest.LightColored(room(null), LightColor.PINK), asked("mets les lumières en rose"))
        assertEquals(LocalRequest.LightColored(room("Living room"), LightColor.GREEN), asked("turn the living room lights green"))
        assertEquals(LocalRequest.LightScene("Détente", null), asked("Mets l'ambiance détente"))
        assertEquals(LocalRequest.LightScene("Lecture", "Salon"), asked("active la scène lecture dans le salon"))
        assertEquals(LocalRequest.LightScene("Coucher de soleil", null), asked("ambiance coucher de soleil"))
        assertNull(asked("mets l'ambiance disco"))
        assertNull(asked("mets le salon en ordre"))
        assertNull(asked("le ciel est bleu"))
    }

    @Test fun theWholeHomeIsNotARoom() {
        for (said in listOf("Éteins toutes les lumières de la maison.", "éteins les lumières à la maison",
            "Éteint toutes les lumières de toute la maison", "éteins les lumières dans l'appartement",
            "coupe les lumières chez moi", "turn off all the lights in the house",
            "Switch off all of the lights at home")) {
            assertEquals(said, LocalRequest.Lights(false, null), asked(said))
        }
        assertEquals(LocalRequest.Lights(true, "Salon"), asked("turn on the lights in the salon"))
        assertNull(asked("éteins les lumières de la voiture"))
    }

    @Test fun otherRequestsAndUnknownRoomsAreLeftAlone() {
        assertNull(asked("allume la lumière de la cave"))
        assertNull(asked("quelle est la vitesse de la lumière"))
        assertNull(asked("je pense qu'il faudrait vraiment que tu allumes la lumière du salon"))
        assertNull(LocalRequest.parse("allume la lumière du salon"))
        assertEquals(LocalRequest.StopRadio, asked("éteins la radio"))
        assertEquals(LocalRequest.Night(true), asked("éteins l'écran"))
    }
}
