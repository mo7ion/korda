package app.marea.player

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

/** Posizione aggiornata quattro volte al secondo, solo mentre serve. */
@Composable
private fun rememberPosition(vm: MareaViewModel): State<Long> {
    val ui = vm.player
    return produceState(vm.position(), ui) {
        while (true) {
            value = vm.position()
            if (!ui.isPlaying) break
            delay(250)
        }
    }
}

@Composable
fun MiniPlayer(vm: MareaViewModel) {
    val ui = vm.player
    val track = ui.trackId?.let { vm.byId[it] } ?: return
    val position by rememberPosition(vm)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(12.dp))
            .background(lerp(coverTint(if (track.remoteId == null) track.albumId else track.id), Night, 0.62f)).clickable(onClickLabel = tr(R.string.open_player)) { vm.playerOpen = true }
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TrackCover(track, Modifier.size(44.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Mist, fontSize = 13.sp)
            }
            IconAction(
                if (ui.isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                if (ui.isPlaying) tr(R.string.pause) else tr(R.string.play), size = 28
            ) { vm.toggle() }
            IconAction(R.drawable.ic_next, tr(R.string.next_song)) { vm.next() }
        }
        val fraction = if (ui.durationMs > 0) (position.toFloat() / ui.durationMs).coerceIn(0f, 1f) else 0f
        Box(Modifier.fillMaxWidth().height(2.dp).background(Foam.copy(alpha = 0.15f))) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Amber))
        }
    }
}

@Composable
fun PlayerScreen(vm: MareaViewModel, onMenu: (MenuTarget) -> Unit) {
    val ui = vm.player
    val track = ui.trackId?.let { vm.byId[it] } ?: return
    val data by Store.data.collectAsStateWithLifecycle()
    val sleep by SleepTimer.minutes.collectAsStateWithLifecycle()
    var showLyrics by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }

    BackHandler { vm.playerOpen = false }

    // Assorbe i tocchi, così non arrivano alla schermata sotto.
    Box(Modifier.fillMaxSize().background(lerp(coverTint(if (track.remoteId == null) track.albumId else track.id), Night, 0.35f))
        .pointerInput(Unit) { detectTapGestures { } }) {
        AsyncImage(
            model = if (track.remoteId == null) coverUri(track.albumId) else track.artworkUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            // La sfocatura esiste da Android 12: prima l'immagine resta appena accennata.
            alpha = if (Build.VERSION.SDK_INT >= 31) 0.55f else 0.12f,
            modifier = Modifier.fillMaxSize().blur(70.dp)
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Night.copy(alpha = 0.35f), Night))))
    }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconAction(R.drawable.ic_down, tr(R.string.close_player), size = 30) { vm.playerOpen = false }
            Spacer(Modifier.weight(1f))
            IconAction(R.drawable.ic_more, tr(R.string.options)) { onMenu(MenuTarget(track)) }
        }

        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
            if (showLyrics) LyricsPanel(vm, track)
            else TrackCover(track, Modifier.aspectRatio(1f).shadow(24.dp, RoundedCornerShape(12.dp)), corner = 12)
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(track.title, Modifier.basicMarquee(), maxLines = 1, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Mist)
            }
            val favorite = track.id in data.favorites
            IconAction(
                if (favorite) R.drawable.ic_heart else R.drawable.ic_heart_outline,
                if (favorite) tr(R.string.fav_remove) else tr(R.string.fav_add),
                if (favorite) Amber else Foam, 28
            ) { Store.toggleFavorite(track.id) }
        }

        OwnSeekBar(vm, track)

        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconAction(
                R.drawable.ic_shuffle, if (ui.shuffle) tr(R.string.shuffle_on) else tr(R.string.shuffle_off),
                if (ui.shuffle) Amber else Mist
            ) { vm.toggleShuffle() }
            IconAction(R.drawable.ic_prev, tr(R.string.prev_song), size = 34) { vm.previous() }
            FilledIconButton(onClick = { vm.toggle() }, Modifier.size(72.dp), shape = CircleShape) {
                Icon(
                    painterResource(if (ui.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                    if (ui.isPlaying) tr(R.string.pause) else tr(R.string.play), Modifier.size(36.dp)
                )
            }
            IconAction(R.drawable.ic_next, tr(R.string.next_song), size = 34) { vm.next() }
            IconAction(
                if (ui.repeatMode == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat,
                when (ui.repeatMode) {
                    Player.REPEAT_MODE_ONE -> tr(R.string.repeat_one)
                    Player.REPEAT_MODE_ALL -> tr(R.string.repeat_all)
                    else -> tr(R.string.repeat_off)
                },
                if (ui.repeatMode == Player.REPEAT_MODE_OFF) Mist else Amber
            ) { vm.cycleRepeat() }
        }

        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            PanelButton(R.drawable.ic_lyrics, tr(R.string.lyrics), showLyrics) { showLyrics = !showLyrics }
            PanelButton(R.drawable.ic_moon, sleep?.let { tr(R.string.min_short, it) } ?: tr(R.string.timer), sleep != null) { showSleep = true }
            PanelButton(R.drawable.ic_queue, tr(R.string.queue), false) { showQueue = true }
        }
    }

    if (showQueue) QueueSheet(vm) { showQueue = false }
    if (showSleep) SleepSheet(sleep != null) { showSleep = false }
}

@Composable
private fun PanelButton(icon: Int, label: String, active: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        val color = if (active) Amber else Foam
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = color)
        Spacer(Modifier.width(6.dp))
        Text(label, color = color)
    }
}

@Composable
private fun OwnSeekBar(vm: MareaViewModel, track: Track) {
    val position by rememberPosition(vm)
    SeekBar(track.id, position, vm.player.durationMs) { vm.seek(it) }
}

@Composable
fun SeekBar(trackKey: Any, position: Long, duration: Long, onSeek: (Long) -> Unit) {
    var dragged by remember(trackKey) { mutableStateOf<Float?>(null) }
    val total = duration.coerceAtLeast(1L).toFloat()
    val shown = (dragged ?: position.toFloat()).coerceIn(0f, total)
    Column {
        Slider(
            value = shown,
            onValueChange = { dragged = it },
            onValueChangeFinished = {
                dragged?.let { onSeek(it.toLong()) }
                dragged = null
            },
            valueRange = 0f..total,
            thumb = {
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(if (dragged != null) 16.dp else 12.dp).background(Foam, CircleShape))
                }
            },
            track = {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Foam.copy(alpha = 0.22f))) {
                    Box(Modifier.fillMaxWidth(shown / total).fillMaxHeight().background(Amber))
                }
            }
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(shown.toLong()), color = Mist, fontSize = 13.sp)
            Text(formatTime(duration), color = Mist, fontSize = 13.sp)
        }
    }
}

@Composable
private fun LyricsPanel(vm: MareaViewModel, track: Track) {
    val lines by produceState<List<LyricLine>?>(null, track.id, vm.lyricsVersion) {
        value = null
        value = vm.lyrics(track.id)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importLyrics(track.id, uri)
    }
    val list = lines ?: return
    if (list.isEmpty()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tr(R.string.lyrics_none), fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text(tr(R.string.lyrics_pick)) }
        }
        return
    }
    val position by rememberPosition(vm)
    val active = activeLine(list, position)
    val scroll = rememberLazyListState()
    LaunchedEffect(active) {
        if (active >= 0) scroll.animateScrollToItem((active - 2).coerceAtLeast(0))
    }
    LazyColumn(Modifier.fillMaxSize(), state = scroll) {
        itemsIndexed(list) { i, line ->
            val time = line.timeMs
            Text(
                line.text.ifEmpty { "♪" },
                Modifier.fillMaxWidth()
                    .clickable(enabled = time != null) { if (time != null) vm.seek(time) }
                    .padding(vertical = 10.dp),
                fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold,
                color = if (i == active) Amber else if (time == null) Foam else Mist
            )
        }
        item {
            TextButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text(tr(R.string.lyrics_change)) }
        }
    }
}

@Composable
private fun QueueSheet(vm: MareaViewModel, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, containerColor = Deep, contentColor = Foam) {
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text(
                    if (vm.player.upNext.isEmpty()) tr(R.string.queue_end) else tr(R.string.queue_next),
                    Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontSize = 18.sp, fontWeight = FontWeight.Bold
                )
            }
            items(vm.player.upNext) { q ->
                val t = vm.byId[q.trackId]
                if (t != null) Row(
                    Modifier.fillMaxWidth().clickable { vm.jumpTo(q.index) }.padding(start = 24.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                        Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Mist, fontSize = 13.sp)
                    }
                    IconAction(R.drawable.ic_close, tr(R.string.queue_drop, t.title), Mist) { vm.removeFromQueue(q.index) }
                }
            }
        }
    }
}

@Composable
private fun SleepSheet(active: Boolean, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, containerColor = Deep, contentColor = Foam) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text(
                tr(R.string.sleep_title), Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                fontSize = 18.sp, fontWeight = FontWeight.Bold
            )
            listOf(15, 30, 45, 60).forEach { min ->
                MenuRow(R.drawable.ic_moon, tr(R.string.min_long, min)) { SleepTimer.start(min); onClose() }
            }
            if (active) MenuRow(R.drawable.ic_close, tr(R.string.sleep_cancel), Amber) { SleepTimer.cancel(); onClose() }
        }
    }
}
