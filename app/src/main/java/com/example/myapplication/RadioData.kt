package com.example.myapplication

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONObject
import java.io.IOException

data class Station(
    val id: String,
    val name: String,
    val description: String,
    val genres: String,
    val schedule: String,
)

data class Segment(
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val fileName: String,
)

val stations = listOf(
    Station("afrobank", "AfroBank FM", "African music", "AFROBEATS • AMAPIANO • 3-STEP", "AfroBank"),
    Station("backcountry", "Back Country Radio", "Renegades, country, and outlaw anthems", "COUNTRY", "BackCountry"),
    Station("circoloco", "CircoLoco Records Radio", "Club and electronic music", "CLUB • ELECTRONIC", "Circoloco"),
    Station("cocoteo", "Cocoteo FM", "Modern Latin music", "REGGAETON • DEMBOW • BACHATA", "Cocoteo"),
    Station("dirtySouthClassics", "Dirty South Classics", "Southern rap and hip-hop classics", "SOUTHERN RAP • HIP-HOP", "DirtySouthClassics"),
    Station("emotion983", "Emotion 98.3", "Classic pop and easy listening", "CLASSIC POP • EASY LISTENING", "Emotion983"),
    Station("flashFM", "Flash FM", "Pop and dance hits", "POP • DANCE", "FlashFM"),
    Station("glorianaBlues", "Gloriana Blues Radio", "Blues", "BLUES", "GlorianaBlues"),
    Station("honeyFM", "Honey FM", "’90s R&B and soul", "’90S R&B • SOUL", "HoneyFM"),
    Station("kaleidoscope", "Kaleidoscope FM", "Eclectic mix", "ECLECTIC", "Kaleidoscope"),
    Station("leonidaJazz", "Leonida Jazz Radio", "’70s fusion and jazz", "’70S FUSION • JAZZ", "LeonidaJazz"),
    Station("radioLaOla", "Radio La Ola", "Latin music", "LATIN", "RadioLaOla"),
    Station("radioOnU", "Radio On-U", "Reggae and dub", "REGGAE • DUB", "RadioOnU"),
    Station("stockyard", "Stockyard FM", "Indie and dance", "INDIE • DANCE", "Stockyard"),
    Station("symphonyFM", "Symphony FM", "Classical music", "CLASSICAL", "SymphonyFM"),
    Station("theChamber", "The Chamber 106.6", "Metal anthems", "METAL", "TheChamber"),
    Station("vRock", "V-Rock", "Classic rock", "CLASSIC ROCK", "VRock"),
    Station("vcrr", "VCRR", "Modern rap", "RAP", "VCRR"),
    Station("vicecityfm", "Vice City FM", "Retro and Vice City hits", "RETRO • VICE CITY HITS", "ViceCityFM"),
    Station("worldwideFM", "Worldwide FM", "World music and jazz", "WORLD MUSIC • JAZZ", "WorldwideFM"),
    Station("wktt", "WKTT", "Satirical conservative talk radio", "TALK", "WKTT"),
    Station("theWipe", "The Wipe", "Satirical talk, trivia, and absurdity", "TALK • TRIVIA", "TheWipe"),
)

private val musicBedFileName = Regex(
    " - music bed \\d+(?: \\(\\d+\\))?\\.mp3$",
    RegexOption.IGNORE_CASE,
)

fun loadSchedule(context: Context, station: Station): List<Segment> {
    val text = context.assets.open("schedules/${station.schedule}Schedule.json")
        .bufferedReader().use { it.readText() }
    val json = JSONObject(text)
    require(json.getString("stationID") == station.id) { "${station.name} schedule is invalid." }
    val values = json.getJSONArray("segments")
    require(values.length() > 0) { "${station.name} schedule is empty." }
    val segments = List(values.length()) { index ->
        val item = values.getJSONObject(index)
        val seconds = item.getDouble("duration")
        require(seconds.isFinite() && seconds > 0) { "Invalid duration in ${station.name}." }
        Segment(
            id = item.getString("id"),
            title = item.getString("title"),
            artist = item.optString("artist", station.name),
            durationMs = (seconds * 1000).toLong().coerceAtLeast(1),
            fileName = item.getString("audioFileName"),
        )
    }
    return segments.filterNot { musicBedFileName.containsMatchIn(it.fileName) }
        .also { require(it.isNotEmpty()) { "${station.name} schedule has no playable segments." } }
}

fun timelinePosition(durations: List<Long>, offsetMs: Long): Pair<Int, Long> {
    require(durations.isNotEmpty() && durations.all { it > 0 })
    val total = durations.sum()
    require(total > 0)
    var offset = Math.floorMod(offsetMs, total)
    durations.forEachIndexed { index, duration ->
        if (offset < duration) return index to offset
        offset -= duration
    }
    error("Unable to locate playback position")
}

fun indexAudioFiles(context: Context, tree: Uri): Map<String, Uri> {
    val resolver = context.contentResolver
    val result = mutableMapOf<String, Uri>()
    val pending = ArrayDeque<String>()
    pending.add(DocumentsContract.getTreeDocumentId(tree))
    val columns = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
    )
    while (pending.isNotEmpty()) {
        val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, pending.removeFirst())
        val cursor = resolver.query(childUri, columns, null, null, null)
            ?: throw IOException("Could not read the selected audio folder.")
        cursor.use {
            while (it.moveToNext()) {
                val id = it.getString(0) ?: throw IOException("Audio folder returned an invalid file ID.")
                val name = it.getString(1) ?: throw IOException("Audio folder returned a file without a name.")
                if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    pending.add(id)
                } else {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    if (result.put(name, uri) != null) {
                        throw IOException("Duplicate audio filename in selected folder: $name")
                    }
                }
            }
        }
    }
    return result
}
