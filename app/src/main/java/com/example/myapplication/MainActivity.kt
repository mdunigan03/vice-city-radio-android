package com.example.myapplication

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import kotlin.math.ceil

private val accent = Color(0xFFC7B2ED)
private val radioFade = tween<Float>(durationMillis = 180, easing = FastOutSlowInEasing)
private val artworkCache = object : LruCache<Pair<Int, Int>, Bitmap>(24 * 1024) {
    override fun sizeOf(key: Pair<Int, Int>, value: Bitmap): Int = value.byteCount / 1024
}

class MainActivity : ComponentActivity() {
    private val preferences by lazy { getSharedPreferences("radio", MODE_PRIVATE) }
    private var selected by mutableStateOf(stations.first { it.id == "flashFM" })
    private var title by mutableStateOf("Choose your audio folder")
    private var artist by mutableStateOf("")
    private var playing by mutableStateOf(false)
    private var message by mutableStateOf<String?>(null)
    private var loading by mutableStateOf(false)
    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var indexedTree: Uri? = null
    private var fileIndex: Map<String, Uri>? = null
    private var tuneJob: Job? = null
    private var tuneGeneration = 0
    private var activeSegments: List<Segment> = emptyList()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED &&
                player.playerError == null
            player.currentMediaItem?.mediaMetadata?.let {
                title = it.title?.toString() ?: selected.name
                artist = it.artist?.toString() ?: selected.description
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            message = "Playback failed: ${error.message ?: error.errorCodeName}"
            playing = false
        }
    }

    private val openFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                preferences.edit().putString("audioFolder", uri.toString()).apply()
                indexedTree = null
                fileIndex = null
                tune(selected, true)
            } catch (error: SecurityException) {
                message = "Can't access that folder: ${error.localizedMessage}"
            }
        }
    }

    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        selected = stations.firstOrNull { it.id == preferences.getString("station", "flashFM") }
            ?: stations.first { it.id == "flashFM" }
        val token = SessionToken(this, ComponentName(this, RadioService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync().also { future ->
            future.addListener({
                try {
                    val player = future.get()
                    controller = player
                    player.addListener(listener)
                    if (player.mediaItemCount > 0) {
                        val segments = loadSchedule(applicationContext, selected)
                        if (segments.size != player.mediaItemCount ||
                            player.currentMediaItemIndex !in segments.indices ||
                            segments[player.currentMediaItemIndex].id != player.currentMediaItem?.mediaId
                        ) {
                            throw IllegalArgumentException("The current playback queue does not match ${selected.name}.")
                        }
                        activeSegments = segments
                        title = player.mediaMetadata.title?.toString() ?: selected.name
                        artist = player.mediaMetadata.artist?.toString() ?: selected.description
                        playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
                    } else if (preferences.getString("audioFolder", null) != null) {
                        tune(selected, false)
                    }
                } catch (error: ExecutionException) {
                    message = "Unable to connect the radio player: ${error.localizedMessage}"
                } catch (error: InterruptedException) {
                    Thread.currentThread().interrupt()
                    message = "Connecting the radio player was interrupted."
                } catch (error: CancellationException) {
                    if (!isDestroyed) message = "Connecting the radio player was cancelled."
                } catch (error: IOException) {
                    message = "Unable to restore the station schedule: ${error.localizedMessage}"
                } catch (error: IllegalArgumentException) {
                    message = "Unable to restore the station schedule: ${error.localizedMessage}"
                } catch (error: org.json.JSONException) {
                    message = "Unable to restore the station schedule: ${error.localizedMessage}"
                }
            }, ContextCompat.getMainExecutor(this))
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        lifecycleScope.launch {
            while (isActive) {
                delay(5000)
                if (controller?.isPlaying == true) savePosition()
            }
        }
        setContent {
            MaterialTheme {
                RadioScreen(
                    station = selected,
                    title = title,
                    artist = artist,
                    playing = playing,
                    loading = loading,
                    message = message,
                    onSelect = { tune(it, controller?.playWhenReady == true) },
                    onToggle = { togglePlayback() },
                    onChooseFolder = { openFolder.launch(null) },
                )
            }
        }
    }

    private fun savePosition() {
        val player = controller ?: return
        if (activeSegments.isEmpty() || player.currentMediaItemIndex !in activeSegments.indices) return
        val offset = activeSegments.take(player.currentMediaItemIndex).sumOf { it.durationMs } +
            player.currentPosition.coerceAtLeast(0)
        preferences.edit().putLong("${selected.id}.position", offset)
            .putLong("${selected.id}.savedAt", System.currentTimeMillis()).apply()
    }

    private fun tune(station: Station, shouldPlay: Boolean) {
        savePosition()
        val generation = ++tuneGeneration
        tuneJob?.cancel()
        controller?.stop()
        controller?.clearMediaItems()
        activeSegments = emptyList()
        loading = false
        playing = false
        selected = station
        preferences.edit().putString("station", station.id).apply()
        message = null
        title = station.name
        artist = station.description
        val folder = preferences.getString("audioFolder", null)?.let(Uri::parse)
        if (folder == null) {
            message = "Copy the Audio folder to your device, then select it below."
            return
        }
        val player = controller ?: run {
            message = "The audio player is still connecting."
            return
        }
        loading = true
        val cachedFiles = fileIndex?.takeIf { indexedTree == folder }
        val previous = preferences.getLong("${station.id}.position", 0)
        val savedAt = preferences.getLong("${station.id}.savedAt", 0)
        tuneJob = lifecycleScope.launch {
            try {
                val (segments, files) = withContext(Dispatchers.IO) {
                    val schedule = loadSchedule(applicationContext, station)
                    val index = cachedFiles ?: indexAudioFiles(applicationContext, folder)
                    schedule to index
                }
                indexedTree = folder
                fileIndex = files
                val (items, location) = withContext(Dispatchers.IO) {
                    val missing = segments.firstOrNull { it.fileName !in files }
                    if (missing != null) throw IOException("Missing audio for ${station.name}: ${missing.fileName}")
                    val art = resources.getIdentifier(station.id.lowercase(), "drawable", packageName)
                    val artwork = Uri.parse("android.resource://$packageName/$art")
                    val queue = segments.map { segment ->
                        MediaItem.Builder().setMediaId(segment.id).setUri(files.getValue(segment.fileName))
                            .setMediaMetadata(MediaMetadata.Builder().setTitle(segment.title)
                                .setArtist(segment.artist).setArtworkUri(artwork).build()).build()
                    }
                    val elapsed = if (savedAt == 0L) 0 else (System.currentTimeMillis() - savedAt).coerceAtLeast(0)
                    queue to timelinePosition(segments.map { it.durationMs }, previous + elapsed)
                }
                val (index, position) = location
                activeSegments = segments
                player.repeatMode = Player.REPEAT_MODE_ALL
                player.setMediaItems(items, index, position)
                player.prepare()
                player.playWhenReady = shouldPlay
                title = segments[index].title
                artist = segments[index].artist
            } catch (error: IOException) {
                message = error.localizedMessage ?: "Unable to read the audio folder."
            } catch (error: SecurityException) {
                message = "Audio folder access expired. Please select it again."
            } catch (error: IllegalArgumentException) {
                message = error.localizedMessage ?: "Invalid station schedule."
            } catch (error: org.json.JSONException) {
                message = "Invalid station schedule: ${error.localizedMessage}"
            } finally {
                if (generation == tuneGeneration) loading = false
            }
        }
    }

    private fun togglePlayback() {
        val player = controller ?: run {
            message = "The audio player is still connecting."
            return
        }
        if (player.mediaItemCount == 0 || activeSegments.isEmpty()) {
            tune(selected, true)
        } else if (player.playWhenReady) {
            savePosition()
            player.pause()
        } else {
            player.play()
        }
    }

    override fun onStop() {
        savePosition()
        super.onStop()
    }

    override fun onDestroy() {
        tuneJob?.cancel()
        controller?.removeListener(listener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }
}

@Composable
private fun RadioScreen(
    station: Station,
    title: String,
    artist: String,
    playing: Boolean,
    loading: Boolean,
    message: String?,
    onSelect: (Station) -> Unit,
    onToggle: () -> Unit,
    onChooseFolder: () -> Unit,
) {
    var picker by remember { mutableStateOf(false) }
    val index = stations.indexOf(station)
    Column(
        Modifier.fillMaxSize()
            .background(Brush.linearGradient(listOf(Color(0xFF070815), Color(0xFF191429), Color(0xFF060611))))
            .verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 38.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text("VICE RADIO", color = Color.White, fontWeight = FontWeight.Black, letterSpacing = 2.sp, fontSize = 12.sp)
            Text("YOUR FREQUENCY, YOUR CITY", color = Color.White.copy(alpha = .56f), letterSpacing = 1.sp, fontSize = 9.sp)
        }
        Spacer(Modifier.height(20.dp))
        Crossfade(targetState = station, animationSpec = radioFade, label = "station artwork") { current ->
            StationArt(current, 270.dp, Modifier.size(270.dp))
        }
        Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
            Text(station.name, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(station.genres, color = Color.White.copy(alpha = .62f), fontSize = 10.sp, letterSpacing = 1.sp)
        }
        Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            for (offset in -2..2) {
                val item = stations[Math.floorMod(index + offset, stations.size)]
                StationSelectorArt(item, offset == 0, onSelect)
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(top = 22.dp)
                .clip(RoundedCornerShape(24.dp)).background(Color(0x99574D6B))
                .border(1.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(24.dp)).padding(18.dp),
        ) {
            Text("NOW PLAYING", color = Color.White.copy(alpha = .66f), fontSize = 10.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
            Text(title, Modifier.padding(top = 14.dp), color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(artist, color = Color.White.copy(alpha = .6f), fontSize = 12.sp, maxLines = 1)
            Text(message ?: if (loading) "LOADING AUDIO…" else if (playing) "LIVE" else "PAUSED",
                Modifier.padding(top = 14.dp), color = accent, fontSize = 11.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onToggle) { Text(if (playing) "❚❚" else "▶", color = accent, fontSize = 22.sp) }
                VolumeControl(Modifier.weight(1f))
            }
        }
        Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = { onSelect(stations[Math.floorMod(index - 1, stations.size)]) }) { Text("◀ Previous", color = Color.White) }
            TextButton(onClick = { picker = true }) { Text("Stations", color = accent) }
            TextButton(onClick = { onSelect(stations[(index + 1) % stations.size]) }) { Text("Next ▶", color = Color.White) }
        }
        TextButton(onClick = onChooseFolder) { Text("Choose audio folder", color = accent) }
        Text("Copy the project’s Audio folder to this device, then select it here.",
            color = Color.White.copy(alpha = .6f), fontSize = 11.sp)
    }
    if (picker) {
        AlertDialog(
            onDismissRequest = { picker = false },
            title = { Text("Stations") },
            text = {
                LazyColumn(Modifier.height(420.dp)) {
                    items(stations, key = { it.id }) {
                        Row(Modifier.fillMaxWidth().clickable { picker = false; onSelect(it) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            StationArt(it, 45.dp, Modifier.size(45.dp))
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(it.name, fontWeight = FontWeight.SemiBold)
                                Text(it.description, fontSize = 11.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picker = false }) { Text("Done") } },
        )
    }
}

@Composable
private fun StationSelectorArt(station: Station, selected: Boolean, onSelect: (Station) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) .92f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "station press",
    )
    val size = if (selected) 58.dp else 48.dp
    StationArt(
        station = station,
        size = size,
        modifier = Modifier.size(size).scale(scale)
            .clip(RoundedCornerShape(15.dp))
            .clickable(interactionSource = interaction, indication = null) { onSelect(station) },
    )
}

@Composable
private fun StationArt(station: Station, size: Dp, modifier: Modifier) {
    val context = LocalContext.current
    val resources = context.resources
    val id = remember(station.id) {
        resources.getIdentifier(station.id.lowercase(), "drawable", context.packageName)
    }
    val pixels = with(LocalDensity.current) { ceil(size.toPx()).toInt().coerceAtLeast(1) }
    val key = id to pixels
    val artwork by produceState<Pair<Pair<Int, Int>, Bitmap>?>(
        initialValue = artworkCache.get(key)?.let { key to it }, key,
    ) {
        value = key to withContext(Dispatchers.IO) {
            artworkCache.get(key) ?: run {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeResource(resources, id, options)
                var sample = 1
                while (options.outWidth / (sample * 2) >= pixels &&
                    options.outHeight / (sample * 2) >= pixels) {
                    sample *= 2
                }
                val bitmap = requireNotNull(BitmapFactory.decodeResource(
                    resources, id, BitmapFactory.Options().apply { inSampleSize = sample },
                )) { "Unable to decode artwork for ${station.name}." }
                artworkCache.put(key, bitmap)
                bitmap
            }
        }
    }
    val bitmap = artwork?.takeIf { it.first == key }?.second ?: artworkCache.get(key)
    val description = "${station.name} cover art"
    if (bitmap == null) {
        Box(modifier.clip(RoundedCornerShape(15.dp)).background(Color(0xFF191429))
            .semantics { contentDescription = description })
    } else {
        Image(bitmap.asImageBitmap(), contentDescription = description,
            modifier = modifier.clip(RoundedCornerShape(15.dp)))
    }
}

@Composable
private fun VolumeControl(modifier: Modifier = Modifier) {
    val audio = LocalContext.current.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    var volume by androidx.compose.runtime.remember { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()) }
    LaunchedEffect(audio) {
        while (true) {
            volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
            delay(500)
        }
    }
    Column(modifier) {
        Text("OUTPUT VOLUME  ${(volume / max * 100).toInt()}%", color = Color.White.copy(alpha = .7f), fontSize = 9.sp)
        Slider(value = volume, onValueChange = {
            volume = it
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, it.toInt(), 0)
        }, valueRange = 0f..max.toFloat())
    }
}
