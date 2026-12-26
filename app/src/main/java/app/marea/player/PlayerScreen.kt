package app.marea.player

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
fun MiniPlayer(vm: MareaViewModel, colors: ArtColors) {
    val ui = vm.player
    val track = ui.trackId?.let { vm.byId[it] } ?: return
    val position by rememberPosition(vm)
    val fraction = if (ui.durationMs > 0) (position.toFloat() / ui.durationMs).coerceIn(0f, 1f) else 0f
    MiniFrame(track.asPlaying(), track.artist, ui.isPlaying, fraction, colors, { vm.playerOpen = true }, { vm.toggle() }, { vm.next() })
}

@Composable
fun MiniFrame(
    playing: Playing, subtitle: String, isPlaying: Boolean, fraction: Float?, colors: ArtColors,
    onOpen: () -> Unit, onToggle: () -> Unit, onNext: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp))
            .background(Brush.horizontalGradient(listOf(colors.first, colors.second)))
            .glass(RoundedCornerShape(16.dp), 0.06f)
            .clickable(onClickLabel = tr(R.string.open_player), onClick = onOpen)
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AnimatedContent(
                playing, Modifier.weight(1f), contentKey = { it.key },
                transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) }, label = "mini"
            ) { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Cover(p.seed, p.title, Modifier.size(44.dp), corner = 10, art = p.art)
                    Column(Modifier.padding(horizontal = 12.dp)) {
                        Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                        Text(
                            subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = Foam.copy(alpha = 0.7f), fontSize = 13.sp
                        )
                    }
                }
            }
            IconAction(
                if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                if (isPlaying) tr(R.string.pause) else tr(R.string.play), size = 28, onClick = onToggle
            )
            IconAction(R.drawable.ic_next, tr(R.string.next_song), onClick = onNext)
        }
        if (fraction != null) Box(Modifier.fillMaxWidth().height(2.dp).background(Foam.copy(alpha = 0.15f))) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(colors.accent))
        }
    }
}

enum class Panel { NONE, LYRICS, QUEUE }

/**
 * Struttura comune ai due player. In verticale il pannello prende il posto della copertina,
 * in orizzontale le sta accanto. Trascinando verso il basso si chiude.
 */
@Composable
fun PlayerFrame(
    playing: Playing, isPlaying: Boolean, colors: ArtColors, panel: Panel, credits: Credits, onClose: () -> Unit,
    menu: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    controls: @Composable ColumnScope.() -> Unit,
    panelContent: @Composable (Panel) -> Unit
) {
    BackHandler(onBack = onClose)
    val scope = rememberCoroutineScope()
    val pulled = remember { Animatable(0f) }
    val limit = with(LocalDensity.current) { 140.dp.toPx() }
    val drag = rememberDraggableState { d -> scope.launch { pulled.snapTo((pulled.value + d).coerceAtLeast(0f)) } }

    BoxWithConstraints(
        Modifier.fillMaxSize().graphicsLayer { translationY = pulled.value }
            // Assorbe i tocchi, così non arrivano alla schermata sotto.
            .pointerInput(Unit) { detectTapGestures { } }
            .draggable(drag, Orientation.Vertical, onDragStopped = { speed ->
                if (pulled.value > limit || speed > 2500f) onClose() else pulled.animateTo(0f, spring(dampingRatio = 0.8f))
            })
    ) {
        val wide = maxWidth > maxHeight
        FlowingBackground(colors, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                GlassButton(R.drawable.ic_down, tr(R.string.close_player), 44.dp, 26.dp, onClick = onClose)
                menu()
            }
            if (wide) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Box(Modifier.weight(1f).fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                            BigCover(playing, isPlaying, colors)
                        }
                        TitleRow(playing, colors, credits, actions)
                        controls()
                    }
                    if (panel != Panel.NONE) Box(Modifier.weight(1f).fillMaxHeight().padding(bottom = 12.dp)) { panelContent(panel) }
                }
            } else {
                AnimatedContent(
                    panel, Modifier.weight(1f).fillMaxWidth(),
                    transitionSpec = { (fadeIn(tween(320)) + scaleIn(tween(320), 0.94f)) togetherWith (fadeOut(tween(200)) + scaleOut(tween(200), 0.94f)) },
                    label = "pannello"
                ) { shown ->
                    if (shown == Panel.NONE) {
                        Box(Modifier.fillMaxSize().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                            BigCover(playing, isPlaying, colors)
                        }
                    } else {
                        Box(Modifier.fillMaxSize().padding(vertical = 8.dp)) { panelContent(shown) }
                    }
                }
                TitleRow(playing, colors, credits, actions, small = panel != Panel.NONE)
                controls()
            }
        }
    }
}

/** Con la musica ferma la copertina si ritira un poco; tra un brano e l'altro sfuma. */
@Composable
private fun BigCover(playing: Playing, isPlaying: Boolean, colors: ArtColors) {
    val scale by animateFloatAsState(if (isPlaying) 1f else 0.86f, spring(dampingRatio = 0.65f, stiffness = 220f), label = "copertina")
    AnimatedContent(
        playing, contentKey = { it.key },
        transitionSpec = { (fadeIn(tween(420)) + scaleIn(tween(420), 0.9f)) togetherWith fadeOut(tween(260)) },
        label = "copertina"
    ) { p ->
        Cover(
            p.seed, p.title,
            Modifier.aspectRatio(1f).graphicsLayer {
                scaleX = scale
                scaleY = scale
            }.shadow(36.dp, RoundedCornerShape(20.dp), ambientColor = colors.accent, spotColor = colors.accent),
            corner = 20, art = p.art
        )
    }
}

@Composable
private fun TitleRow(
    playing: Playing, colors: ArtColors, credits: Credits, actions: @Composable RowScope.() -> Unit, small: Boolean = false
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (small) Cover(playing.seed, playing.title, Modifier.size(52.dp), corner = 10, art = playing.art)
        Column(Modifier.weight(1f)) {
            Text(
                playing.title, Modifier.basicMarquee(), maxLines = 1, color = Foam,
                fontSize = if (small) 17.sp else 24.sp, fontWeight = FontWeight.ExtraBold
            )
            Text(
                playing.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = colors.accent, fontSize = if (small) 14.sp else 17.sp
            )
            AnimatedVisibility(credits.writers.isNotEmpty()) {
                Text(
                    tr(R.string.written_by, credits.writers.joinToString(", ")), Modifier.basicMarquee(),
                    maxLines = 1, color = Foam.copy(alpha = 0.65f), fontSize = 12.sp
                )
            }
        }
        actions()
    }
}

@Composable
fun PlayerScreen(vm: MareaViewModel, colors: ArtColors, onMenu: (MenuTarget) -> Unit) {
    val ui = vm.player
    val track = ui.trackId?.let { vm.byId[it] } ?: return
    val data by Store.data.collectAsStateWithLifecycle()
    val sleep by SleepTimer.minutes.collectAsStateWithLifecycle()
    val info = rememberSongInfo(vm, track.asPlaying(), track.id, ui.durationMs)
    var queue by remember { mutableStateOf(false) }
    var asked by remember(track.id) { mutableStateOf(false) }
    val panel = when {
        queue -> Panel.QUEUE
        vm.lyricsOn && (info.lines.isNotEmpty() || asked) -> Panel.LYRICS
        else -> Panel.NONE
    }
    var showSleep by remember { mutableStateOf(false) }

    PlayerFrame(
        track.asPlaying(), ui.isPlaying, colors, panel, info.credits, { vm.playerOpen = false },
        menu = { GlassButton(R.drawable.ic_more, tr(R.string.options), 44.dp, 22.dp) { onMenu(MenuTarget(track)) } },
        actions = {
            val favorite = track.id in data.favorites
            GlassButton(
                if (favorite) R.drawable.ic_heart else R.drawable.ic_heart_outline,
                if (favorite) tr(R.string.fav_remove) else tr(R.string.fav_add), 46.dp, 22.dp,
                if (favorite) colors.accent else Foam
            ) { Store.toggleFavorite(track.id) }
        },
        controls = {
            OwnSeekBar(vm, track, colors)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
            ) {
                GlassButton(
                    R.drawable.ic_shuffle, if (ui.shuffle) tr(R.string.shuffle_on) else tr(R.string.shuffle_off),
                    46.dp, 20.dp, if (ui.shuffle) colors.accent else Foam.copy(alpha = 0.7f), if (ui.shuffle) 0.26f else 0.08f
                ) { vm.toggleShuffle() }
                MainControls(ui.isPlaying, { vm.previous() }, { vm.toggle() }, { vm.next() })
                GlassButton(
                    if (ui.repeatMode == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat,
                    when (ui.repeatMode) {
                        Player.REPEAT_MODE_ONE -> tr(R.string.repeat_one)
                        Player.REPEAT_MODE_ALL -> tr(R.string.repeat_all)
                        else -> tr(R.string.repeat_off)
                    },
                    46.dp, 20.dp,
                    if (ui.repeatMode == Player.REPEAT_MODE_OFF) Foam.copy(alpha = 0.7f) else colors.accent,
                    if (ui.repeatMode == Player.REPEAT_MODE_OFF) 0.08f else 0.26f
                ) { vm.cycleRepeat() }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                PanelButton(R.drawable.ic_lyrics, tr(R.string.lyrics), panel == Panel.LYRICS, colors) {
                    val open = panel != Panel.LYRICS
                    queue = false
                    asked = open
                    vm.showLyrics(open)
                }
                PanelButton(
                    R.drawable.ic_moon, sleep?.let { tr(R.string.min_short, it) } ?: tr(R.string.timer), sleep != null, colors
                ) { showSleep = true }
                PanelButton(R.drawable.ic_queue, tr(R.string.queue), panel == Panel.QUEUE, colors) { queue = !queue }
            }
        }
    ) { shown ->
        if (shown == Panel.LYRICS) {
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) vm.importLyrics(track.id, uri)
            }
            LyricsPanel(info, rememberPosition(vm), colors, { vm.seek(it) }) { picker.launch(arrayOf("*/*")) }
        } else QueuePanel(vm)
    }

    if (showSleep) SleepSheet(sleep != null) { showSleep = false }
}

@Composable
fun MainControls(isPlaying: Boolean, onPrevious: () -> Unit, onToggle: () -> Unit, onNext: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassButton(R.drawable.ic_prev, tr(R.string.prev_song), 58.dp, 28.dp, onClick = onPrevious)
        GlassButton(
            if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
            if (isPlaying) tr(R.string.pause) else tr(R.string.play), 76.dp, 38.dp, strength = 0.2f, onClick = onToggle
        )
        GlassButton(R.drawable.ic_next, tr(R.string.next_song), 58.dp, 28.dp, onClick = onNext)
    }
}

@Composable
fun PanelButton(icon: Int, label: String, active: Boolean, colors: ArtColors, onClick: () -> Unit) {
    val color by animateColorAsState(if (active) colors.accent else Foam.copy(alpha = 0.75f), tween(220), label = "pannello")
    TextButton(onClick = onClick) {
        Icon(androidx.compose.ui.res.painterResource(icon), null, Modifier.size(19.dp), tint = color)
        Spacer(Modifier.width(6.dp))
        Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun OwnSeekBar(vm: MareaViewModel, track: Track, colors: ArtColors) {
    val position by rememberPosition(vm)
    SeekBar(track.id, position, vm.player.durationMs, colors) { vm.seek(it) }
}

@Composable
fun SeekBar(trackKey: Any, position: Long, duration: Long, colors: ArtColors, onSeek: (Long) -> Unit) {
    var dragged by remember(trackKey) { mutableStateOf<Float?>(null) }
    val total = duration.coerceAtLeast(1L).toFloat()
    val shown = (dragged ?: position.toFloat()).coerceIn(0f, total)
    val height by animateDpAsState(if (dragged != null) 9.dp else 5.dp, spring(dampingRatio = 0.6f), label = "barra")
    Column(Modifier.padding(top = 6.dp)) {
        Slider(
            value = shown,
            onValueChange = { dragged = it },
            onValueChangeFinished = {
                dragged?.let { onSeek(it.toLong()) }
                dragged = null
            },
            valueRange = 0f..total,
            thumb = {
                Box(Modifier.size(22.dp, 20.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(if (dragged != null) 22.dp else 16.dp, 12.dp).background(Foam, CircleShape))
                }
            },
            track = {
                Box(Modifier.fillMaxWidth().height(height).clip(CircleShape).background(Foam.copy(alpha = 0.22f))) {
                    Box(Modifier.fillMaxWidth(shown / total).fillMaxHeight().background(colors.accent))
                }
            }
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(shown.toLong()), color = Foam.copy(alpha = 0.75f), fontSize = 13.sp)
            Text("-" + formatTime(duration - shown.toLong()), color = Foam.copy(alpha = 0.75f), fontSize = 13.sp)
        }
    }
}

/** Sfuma il bordo alto e basso di un elenco. */
private fun Modifier.fadingEdges(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, 0.08f to Color.Black, 0.86f to Color.Black, 1f to Color.Transparent),
            blendMode = BlendMode.DstIn
        )
    }

/** Testo a tempo, seguito da autori e fonti. [onPick] manca quando il brano arriva da un'altra app. */
@Composable
fun LyricsPanel(info: InfoState, position: State<Long>, colors: ArtColors, onSeek: (Long) -> Unit, onPick: (() -> Unit)?) {
    val list = info.lines
    if (list.isEmpty()) {
        Column(
            Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (info.loading) {
                CircularProgressIndicator(color = colors.accent)
            } else {
                Text(tr(R.string.lyrics_none), fontWeight = FontWeight.Bold)
                if (onPick != null) {
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier.glass(CircleShape, 0.16f).clickable(onClick = onPick).padding(horizontal = 22.dp, vertical = 13.dp)
                    ) { Text(tr(R.string.lyrics_pick), fontWeight = FontWeight.Bold) }
                }
            }
        }
        return
    }
    val active by remember(list) { derivedStateOf { activeLine(list, position.value) } }
    val scroll = rememberLazyListState()
    LaunchedEffect(active) {
        if (active >= 0) scroll.animateScrollToItem((active - 1).coerceAtLeast(0))
    }
    LazyColumn(
        Modifier.fillMaxSize().fadingEdges(), state = scroll, contentPadding = PaddingValues(top = 24.dp, bottom = 120.dp)
    ) {
        itemsIndexed(list) { i, line ->
            val time = line.timeMs
            val on = i == active || time == null
            val color by animateColorAsState(
                if (i == active) colors.accent else Foam.copy(alpha = if (on) 0.92f else 0.42f), tween(320), label = "riga"
            )
            val scale by animateFloatAsState(if (i == active) 1f else 0.94f, spring(dampingRatio = 0.7f, stiffness = 260f), label = "riga")
            Text(
                line.text.ifEmpty { "♪" },
                Modifier.fillMaxWidth()
                    .clickable(enabled = time != null) { if (time != null) onSeek(time) }
                    .padding(vertical = 11.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(0f, 0.5f)
                    },
                fontSize = 25.sp, lineHeight = 32.sp, fontWeight = FontWeight.ExtraBold, color = color
            )
        }
        item {
            Column(Modifier.padding(top = 28.dp)) {
                val soft = Foam.copy(alpha = 0.7f)
                if (info.credits.writers.isNotEmpty()) {
                    Text(tr(R.string.written_by, info.credits.writers.joinToString(", ")), color = soft, fontSize = 14.sp, lineHeight = 20.sp)
                }
                if (info.credits.producers.isNotEmpty()) {
                    Text(tr(R.string.produced_by, info.credits.producers.joinToString(", ")), color = soft, fontSize = 14.sp, lineHeight = 20.sp)
                }
                val sources = listOfNotNull("LRCLIB".takeIf { info.online }, "MusicBrainz".takeIf { !info.credits.isEmpty })
                if (sources.isNotEmpty()) {
                    Text(tr(R.string.sources, sources.joinToString(", ")), Modifier.padding(top = 8.dp), color = Foam.copy(alpha = 0.5f), fontSize = 12.sp)
                }
                if (onPick != null) TextButton(onClick = onPick) { Text(tr(R.string.lyrics_change), color = soft) }
            }
        }
    }
}

@Composable
private fun QueuePanel(vm: MareaViewModel) {
    val next = vm.player.upNext
    Column(Modifier.fillMaxSize().glass(RoundedCornerShape(22.dp), 0.10f)) {
        Text(
            if (next.isEmpty()) tr(R.string.queue_end) else tr(R.string.queue_next),
            Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 8.dp), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 12.dp)) {
            items(next) { q ->
                val t = vm.byId[q.trackId]
                if (t != null) Row(
                    Modifier.fillMaxWidth().clickable { vm.jumpTo(q.index) }.padding(start = 18.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TrackCover(t, Modifier.size(46.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Foam.copy(alpha = 0.7f), fontSize = 13.sp)
                    }
                    IconAction(R.drawable.ic_close, tr(R.string.queue_drop, t.title), Foam.copy(alpha = 0.7f), 20) { vm.removeFromQueue(q.index) }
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
