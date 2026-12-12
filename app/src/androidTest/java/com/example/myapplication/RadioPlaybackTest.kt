package com.example.myapplication

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import android.content.ComponentName
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class RadioPlaybackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext

    @Test
    fun allStationsHaveValidSchedulesAndArtwork() {
        assertEquals(22, stations.size)
        stations.forEach { station ->
            assertTrue(loadSchedule(context, station).isNotEmpty())
            assertNotEquals(0, context.resources.getIdentifier(station.id.lowercase(), "drawable", context.packageName))
        }
    }

    @Test
    fun schedulesExcludeMusicBedsWithoutChangingOtherSegments() {
        var excludedBeds = 0
        stations.forEach { station ->
            val json = org.json.JSONObject(
                context.assets.open("schedules/${station.schedule}Schedule.json")
                    .bufferedReader().use { it.readText() }
            )
            val entries = json.getJSONArray("segments")
            val expected = mutableListOf<String>()
            for (index in 0 until entries.length()) {
                val entry = entries.getJSONObject(index)
                if (entry.getString("title").matches(Regex("(?i)music bed(?: \\d+)?"))) {
                    excludedBeds++
                } else {
                    expected.add(entry.getString("id"))
                }
            }
            val actual = loadSchedule(context, station)
            assertEquals(station.name, expected, actual.map { it.id })
            assertTrue(actual.none { it.fileName.contains(" - Music bed ", ignoreCase = true) })
        }
        assertEquals(61, excludedBeds)
        assertTrue(loadSchedule(context, stations.single { it.id == "flashFM" })
            .any { it.artist == "Natasha Bedingfield" })
    }

    @Test
    fun songSpecificLinksStayWithTheirSongs() {
        fun files(stationId: String) = loadSchedule(context, stations.single { it.id == stationId })
            .map { it.fileName }

        val vcrr = files("vcrr")
        val shirt = vcrr.indexOf("VCRR - Migos - T-Shirt.mp3")
        assertTrue(shirt > 0 && shirt < vcrr.lastIndex)
        assertEquals("VCRR - DJ line 267.mp3", vcrr[shirt - 1])
        assertEquals("VCRR - DJ line 266.mp3", vcrr[shirt + 1])
        assertTrue("VCRR - DJ intro 13.mp3" !in vcrr)

        val country = files("backcountry")
        listOf(
            "BackCountry - Jerryreed - When Youre Hot.mp3" to "BackCountry - DJ outro - When Youre Hot (1).mp3",
            "BackCountry - Lorettalynn - Dnt Cm Hm A Drnkn.mp3" to "BackCountry - DJ outro - Dnt Cm Hm A Drnkn (1).mp3",
        ).forEach { (song, outro) ->
            val index = country.indexOf(song)
            assertTrue(index >= 0 && index < country.lastIndex)
            assertEquals(outro, country[index + 1])
        }
        assertTrue("BackCountry - DJ outro - You Can Have Her (2).mp3" !in country)
    }

    @Test
    fun schedulesDoNotQueueUnbackedNewsHandoffs() {
        val stationIds = setOf(
            "backcountry", "circoloco", "cocoteo", "dirtySouthClassics", "emotion983",
            "flashFM", "glorianaBlues", "honeyFM", "kaleidoscope", "leonidaJazz",
        )
        val affected = stations.filter { it.id in stationIds }
        assertEquals(stationIds.size, affected.size)
        affected.forEach { station ->
            assertTrue(loadSchedule(context, station).none {
                " - DJ - over to the news " in it.fileName
            })
        }
    }

    @Test
    fun servicePlaysContentUrisAndContinuesAcrossControllerReconnect() {
        val resolver = context.contentResolver
        val uris = mutableListOf<android.net.Uri>()
        try {
            repeat(2) { index ->
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, "vr-playback-test-${System.nanoTime()}-$index.wav")
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/VRPlaybackTest")
                }
                val uri = requireNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values))
                uris.add(uri)
                DataOutputStream(requireNotNull(resolver.openOutputStream(uri))).use { output ->
                    val sampleRate = 8000
                    val dataSize = sampleRate * 2 * 3
                    fun intLE(value: Int) = Integer.reverseBytes(value)
                    fun shortLE(value: Int) = java.lang.Short.reverseBytes(value.toShort()).toInt()
                    output.writeBytes("RIFF")
                    output.writeInt(intLE(36 + dataSize))
                    output.writeBytes("WAVEfmt ")
                    output.writeInt(intLE(16))
                    output.writeShort(shortLE(1))
                    output.writeShort(shortLE(1))
                    output.writeInt(intLE(sampleRate))
                    output.writeInt(intLE(sampleRate * 2))
                    output.writeShort(shortLE(2))
                    output.writeShort(shortLE(16))
                    output.writeBytes("data")
                    output.writeInt(intLE(dataSize))
                    output.write(ByteArray(dataSize))
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                val token = SessionToken(context, ComponentName(context, RadioService::class.java))
                val future = MediaController.Builder(context, token).buildAsync()
                val controller = future.get(20, TimeUnit.SECONDS)
                instrumentation.runOnMainSync {
                    controller.setMediaItems(uris.mapIndexed { index, uri ->
                        MediaItem.Builder().setMediaId("test-$index").setUri(uri)
                            .setMediaMetadata(MediaMetadata.Builder().setTitle("Test $index").build()).build()
                    })
                    controller.prepare()
                    controller.play()
                }
                waitUntil {
                    controller.isPlaying && controller.currentPosition > 300
                }
                waitUntil {
                    controller.currentMediaItemIndex == 1 && controller.isPlaying
                }
                instrumentation.runOnMainSync { MediaController.releaseFuture(future) }
                val reconnectedFuture = MediaController.Builder(context, token).buildAsync()
                val reconnected = reconnectedFuture.get(20, TimeUnit.SECONDS)
                instrumentation.runOnMainSync {
                    assertEquals("test-1", reconnected.currentMediaItem?.mediaId)
                    assertTrue(reconnected.playWhenReady)
                    reconnected.stop()
                    reconnected.clearMediaItems()
                    MediaController.releaseFuture(reconnectedFuture)
                }
            }
        } finally {
            uris.forEach { resolver.delete(it, null, null) }
        }
    }

    @Test
    fun providedMp3PlaysWhenTestFixtureIsAvailable() {
        val fixture = File(context.getExternalFilesDir(null), "vr-playback-fixture.mp3")
        assumeTrue(fixture.isFile)
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "vr-fixture-test-${System.nanoTime()}.mp3")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/VRPlaybackTest")
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values))
        try {
            fixture.inputStream().use { input ->
                requireNotNull(resolver.openOutputStream(uri)).use { output -> input.copyTo(output) }
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                val token = SessionToken(context, ComponentName(context, RadioService::class.java))
                val future = MediaController.Builder(context, token).buildAsync()
                val controller = future.get(20, TimeUnit.SECONDS)
                instrumentation.runOnMainSync {
                    controller.setMediaItem(MediaItem.fromUri(uri))
                    controller.prepare()
                    controller.play()
                }
                waitUntil { controller.isPlaying && controller.currentPosition > 300 }
                instrumentation.runOnMainSync {
                    controller.stop()
                    controller.clearMediaItems()
                    MediaController.releaseFuture(future)
                }
            }
        } finally {
            resolver.delete(uri, null, null)
        }
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 15000
        while (System.currentTimeMillis() < deadline) {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            Thread.sleep(100)
        }
        throw AssertionError("Playback did not reach the expected state.")
    }
}
