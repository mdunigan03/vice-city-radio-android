package com.example.myapplication

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScheduleOrderTest {
    private fun segments(stationId: String): List<JSONObject> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val station = stations.single { it.id == stationId }
        val json = JSONObject(context.assets.open("schedules/${station.schedule}Schedule.json")
            .bufferedReader().use { it.readText() })
        val entries = json.getJSONArray("segments")
        return List(entries.length()) { entries.getJSONObject(it) }
    }

    @Test
    fun identifiedIntrosLeadToTheirSongs() {
        val cues = mapOf(
            "backcountry" to listOf(
                "0016" to "Don't Come Home A-Drinkin'", "0017" to "Louisiana Saturday Night",
                "0081" to "Polk Salad Annie", "0082" to "Just To Satisfy You",
                "0115" to "Need A Little Time Off", "0117" to "The Fireman",
                "0143" to "Need A Little Time Off", "0144" to "A Country Boy Can Survive",
                "0195" to "Rhinestone Cowboy", "0203" to "A Country Boy Can Survive",
                "0222" to "I've Been Down", "0234" to "The Conversation",
            ),
            "cocoteo" to listOf("0020" to "Suzuki", "0060" to "Largate"),
            "dirtySouthClassics" to listOf("0253" to "Seen It All"),
            "flashFM" to listOf("0085" to "Gabriela", "0094" to "Jaded", "0099" to "Turn Me On", "0120" to "Blow My Mind"),
            "honeyFM" to listOf("0006" to "Looking For A New Love"),
            "kaleidoscope" to listOf(
                "0046" to "Walking In The Rain", "0047" to "Say It R Ight",
                "0048" to "Tvoj Svijet", "0049" to "Say It R Ight", "0057" to "Tvoj Svijet",
                "0058" to "T Materiaal", "0059" to "Tvoj Svijet", "0072" to "Tvoj Svijet",
                "0073" to "Al Zman Saib",
            ),
            "radioLaOla" to listOf("0015" to "Que Viva Chango", "0029" to "Sopa De Caracol", "0035" to "Que Viva Chango"),
        )
        var addedPlays = 0
        cues.forEach { (station, cases) ->
            val entries = segments(station)
            cases.forEach { (suffix, title) ->
                val cue = entries.indexOfFirst { it.getString("id") == "$station-$suffix" }
                require(cue >= 0)
                val intro = entries[cue]
                val song = entries[(cue + 1) % entries.size]
                assertEquals(title, song.getString("title"))
                assertEquals("music", song.getString("type"))
                assertEquals(song.getString("title"), intro.getString("title"))
                assertEquals(song.getString("artist"), intro.getString("artist"))
                if ("-generic-intro-" in song.getString("id")) addedPlays++
            }
        }
        assertEquals(19, addedPlays)
    }

    @Test
    fun identifiedSongLinksAndShowHandoffsStayAdjacent() {
        val links = mapOf(
            "symphonyFM" to listOf(
                "0089" to "0024", "0024" to "0092", "0111" to "0115", "0171" to "0028",
            ),
            "vRock" to listOf("0003" to "0102"),
            "dirtySouthClassics" to listOf(
                "0201" to "0311", "0149" to "0429", "0429" to "0296",
                "0110" to "0430", "0132" to "0431", "0157" to "0432", "0236" to "0439",
                "0202" to "0440", "0242" to "0441", "0278" to "0442", "0301" to "0443",
                "0314" to "0444", "0317" to "0448", "0325" to "0449", "0328" to "0450",
                "0348" to "0451", "0354" to "0452", "0366" to "0453", "0368" to "0454",
                "0370" to "0456", "0379" to "0457", "0381" to "0458", "0400" to "0459",
                "0401" to "0460",
            ),
            "vcrr" to listOf("0022" to "0277", "0118" to "0325"),
        )
        links.forEach { (station, pairs) ->
            val entries = segments(station)
            pairs.forEach { (first, second) ->
                val index = entries.indexOfFirst { it.getString("id") == "$station-$first" }
                require(index >= 0)
                assertEquals("$station-$second", entries[(index + 1) % entries.size].getString("id"))
            }
        }
        val country = segments("dirtySouthClassics")
        val whiteTeeLink = country.single { it.getString("id") == "dirtySouthClassics-0311" }
        assertEquals("White Tee", whiteTeeLink.getString("title"))
        assertEquals("Demfranchizeboyz", whiteTeeLink.getString("artist"))
        assertFalse(country.any { it.getString("id") == "dirtySouthClassics-0389" })
        assertFalse(segments("symphonyFM").any { it.getString("id") == "symphonyFM-0023" })
        assertFalse(segments("kaleidoscope").any { it.getString("id") == "kaleidoscope-0142" })
    }

    @Test
    fun talkBumpersLeadToTheirProgramsAndAdBreaksStayShort() {
        listOf("wktt", "theWipe").forEach { station ->
            val entries = segments(station)
            var adverts = 0
            entries.forEachIndexed { index, cue ->
                adverts = if (cue.getString("type") == "advertisement") adverts + 1 else 0
                assertTrue("Too many consecutive ads on $station", adverts <= 3)
                val name = cue.getString("audioFileName")
                val number = Regex("^(?:WKTT|TheWipe) - Talk (\\d+)\\.mp3$")
                    .matchEntire(name)?.groupValues?.get(1)?.toInt() ?: return@forEachIndexed
                val program = when {
                    station == "wktt" && (number in 30..38 || number in 43..47) -> "The Richard Bastion Show"
                    station == "wktt" && number in setOf(48, 49, 51, 52) -> "Hit the Bricks"
                    station == "theWipe" && number in 24..32 -> "El Otro Lado"
                    station == "theWipe" && (number in 33..41 || number == 60) -> "She Got Assets"
                    station == "theWipe" && number in setOf(42, 43, 44, 45, 46, 47, 48, 50, 51) -> "Ask Dr. Nita"
                    else -> null
                }
                if (program != null) {
                    val next = entries[(index + 1) % entries.size].getString("audioFileName")
                    val special = when (program) {
                        "The Richard Bastion Show" -> next in setOf("WKTT - Talk 56.mp3", "WKTT - Talk 57.mp3")
                        "El Otro Lado" -> next in (53..58).map { "TheWipe - Talk $it.mp3" }
                        else -> false
                    }
                    assertTrue("$name does not lead to $program", special || " - $program - episode " in next)
                }
            }
            val expectedSeparators = if (station == "wktt") 5 else 6
            assertEquals(expectedSeparators, entries.count { "-ad-separator-" in it.getString("id") })
        }
    }
}
