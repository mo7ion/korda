package app.marea.player

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import kotlin.math.PI
import kotlin.math.sin

val Night = Color(0xFF130F17)
val Deep = Color(0xFF261E2E)
val Amber = Color(0xFFFFB547)
val Rose = Color(0xFFFF6F91)
val Mist = Color(0xFFB9AFC2)
val Foam = Color(0xFFFFF8EF)

private val Manrope = FontFamily(
    Font(R.font.manrope_medium, FontWeight.Normal),
    Font(R.font.manrope_medium, FontWeight.Medium),
    Font(R.font.manrope_bold, FontWeight.Bold),
    Font(R.font.manrope_extrabold, FontWeight.ExtraBold)
)

private fun TextStyle.korda() = copy(fontFamily = Manrope, letterSpacing = 0.sp)

private val kordaTypography = Typography().run {
    copy(
        headlineSmall = headlineSmall.korda(), titleLarge = titleLarge.korda(), titleMedium = titleMedium.korda(),
        bodyLarge = bodyLarge.korda(), bodyMedium = bodyMedium.korda(), bodySmall = bodySmall.korda(),
        labelLarge = labelLarge.korda(), labelMedium = labelMedium.korda(), labelSmall = labelSmall.korda()
    )
}

@Composable
fun MareaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Amber, onPrimary = Night,
            secondary = Rose, onSecondary = Night,
            secondaryContainer = Amber, onSecondaryContainer = Night,
            background = Night, onBackground = Foam,
            surface = Night, onSurface = Foam,
            surfaceVariant = Deep, onSurfaceVariant = Mist,
            surfaceContainerLow = Deep, surfaceContainer = Deep,
            surfaceContainerHigh = Deep, surfaceContainerHighest = Deep,
            outline = Mist
        ),
        typography = kordaTypography
    ) {
        CompositionLocalProvider(LocalContentColor provides Foam, content = content)
    }
}

/** Copertina grande per le file da scorrere di lato. */
@Composable
fun TrackCard(track: Track, playing: Boolean, onMenu: () -> Unit, onClick: () -> Unit) {
    Column(
        Modifier.width(148.dp).clip(RoundedCornerShape(10.dp))
            .combinedClickable(onLongClick = onMenu, onClick = onClick).padding(bottom = 8.dp)
    ) {
        TrackCover(track, Modifier.size(148.dp), corner = 10)
        Text(
            track.title, Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp), maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, color = if (playing) Amber else Foam
        )
        Text(
            track.artist, Modifier.padding(horizontal = 4.dp), maxLines = 1,
            overflow = TextOverflow.Ellipsis, color = Mist, fontSize = 13.sp
        )
    }
}

/** Brano su cui aprire il menu; [playlistId] se ci si trova dentro una playlist. */
data class MenuTarget(val track: Track, val playlistId: Long? = null)

private val coverColors = listOf(
    Color(0xFF3D5BD9), Color(0xFFB3476B), Color(0xFF1F8A8A), Color(0xFFC46A2B), Color(0xFF6C4BC0), Color(0xFF2E7DAF)
)

fun coverTint(seed: Long): Color = coverColors[Math.floorMod(seed, coverColors.size.toLong()).toInt()]

/** Motivo di Korda: corde che vibrano, diverse per ogni brano. */
@Composable
fun Strings(modifier: Modifier, seed: Long, color: Color = Foam) {
    Canvas(modifier) {
        val turns = 2 + Math.floorMod(seed, 4L).toInt()
        for (n in 0 until 5) {
            val y = size.height * (0.26f + n * 0.12f)
            val swing = size.height * 0.035f * (1 + (n + turns) % 3)
            val path = Path()
            path.moveTo(0f, y)
            for (i in 1..60) {
                val t = i / 60f
                path.lineTo(size.width * t, y + sin(t * PI.toFloat() * (turns + n)) * sin(t * PI.toFloat()) * swing)
            }
            drawPath(path, color.copy(alpha = 0.16f + n * 0.05f), style = Stroke(width = size.height * 0.012f))
        }
    }
}

/** Righe finte mentre arrivano i risultati. */
@Composable
fun SkeletonRows(count: Int = 6) {
    val pulse by rememberInfiniteTransition(label = "attesa").animateFloat(
        0.35f, 0.9f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "attesa"
    )
    Column(Modifier.graphicsLayer { alpha = pulse }) {
        repeat(count) { i ->
            Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(Deep))
                Column(Modifier.padding(start = 14.dp)) {
                    Box(Modifier.size((180 - i % 3 * 30).dp, 13.dp).clip(RoundedCornerShape(4.dp)).background(Deep))
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.size(96.dp, 11.dp).clip(RoundedCornerShape(4.dp)).background(Deep))
                }
            }
        }
    }
}

@Composable
fun TrackCover(track: Track, modifier: Modifier = Modifier, corner: Int = 8) {
    if (track.remoteId == null) Cover(track.albumId, track.album, modifier, corner)
    else Cover(track.id, track.title, modifier, corner, track.artworkUrl)
}

@Composable
fun Cover(
    albumId: Long, name: String, modifier: Modifier = Modifier, corner: Int = 8, art: Any? = coverUri(albumId)
) {
    val base = coverTint(albumId)
    Box(modifier.clip(RoundedCornerShape(corner.dp)).background(Brush.linearGradient(listOf(base, lerp(base, Night, 0.65f))))) {
        Strings(Modifier.matchParentSize(), albumId)
        AsyncImage(
            model = art,
            contentDescription = name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize()
        )
    }
}

@Composable
fun IconAction(icon: Int, label: String, tint: Color = Foam, size: Int = 24, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(painterResource(icon), label, Modifier.size(size.dp), tint = tint)
    }
}

@Composable
fun TrackRow(track: Track, playing: Boolean, onMenu: () -> Unit, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TrackCover(track, Modifier.size(52.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(
                track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (playing) Amber else Foam, fontWeight = FontWeight.Medium
            )
            Text(
                track.artist + " · " + formatTime(track.durationMs),
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = Mist, fontSize = 13.sp
            )
        }
        IconAction(R.drawable.ic_more, tr(R.string.options_for, track.title), Mist, onClick = onMenu)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text, Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 12.dp),
        fontSize = 21.sp, fontWeight = FontWeight.ExtraBold
    )
}

@Composable
fun EmptyState(title: String, body: String) {
    Column(
        Modifier.fillMaxSize().padding(40.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(body, color = Mist, textAlign = TextAlign.Center)
    }
}

@Composable
fun MenuRow(icon: Int, label: String, tint: Color = Foam, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(painterResource(icon), null, tint = tint)
        Spacer(Modifier.width(20.dp))
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun NameDialog(onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.new_playlist)) },
        text = {
            OutlinedTextField(name, { name = it.take(60) }, label = { Text(tr(R.string.name)) }, singleLine = true)
        },
        confirmButton = {
            TextButton(onClick = { onDone(name.trim()) }, enabled = name.isNotBlank()) { Text(tr(R.string.create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.cancel)) } }
    )
}

@Composable
fun TrackMenu(vm: MareaViewModel, target: MenuTarget, onClose: () -> Unit) {
    val data by Store.data.collectAsStateWithLifecycle()
    val track = target.track
    var choosing by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }

    if (naming) {
        NameDialog(onDismiss = onClose) { name ->
            vm.keep(listOf(track))
            Store.createPlaylist(name, listOf(track.id))
            vm.say(R.string.added_to, name)
            onClose()
        }
        return
    }

    ModalBottomSheet(onDismissRequest = onClose, containerColor = Deep, contentColor = Foam) {
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text(
                    if (choosing) tr(R.string.add_playlist) else track.title,
                    Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (choosing) {
                item { MenuRow(R.drawable.ic_add, tr(R.string.new_playlist), Amber) { naming = true } }
                items(data.playlists, key = { it.id }) { p ->
                    MenuRow(R.drawable.ic_library, p.name) {
                        val already = track.id in p.trackIds
                        vm.keep(listOf(track))
                        Store.addToPlaylist(p.id, track.id)
                        vm.say(if (already) R.string.already_in else R.string.added_to, p.name)
                        onClose()
                    }
                }
            } else {
                item {
                    val favorite = track.id in data.favorites
                    MenuRow(R.drawable.ic_next, tr(R.string.play_next)) { vm.playNext(track); onClose() }
                    MenuRow(R.drawable.ic_queue, tr(R.string.add_queue)) { vm.addToQueue(track); onClose() }
                    MenuRow(
                        if (favorite) R.drawable.ic_heart else R.drawable.ic_heart_outline,
                        if (favorite) tr(R.string.fav_remove) else tr(R.string.fav_add),
                        if (favorite) Amber else Foam
                    ) {
                        vm.keep(listOf(track))
                        Store.toggleFavorite(track.id)
                        onClose()
                    }
                    MenuRow(R.drawable.ic_add, tr(R.string.add_playlist)) { choosing = true }
                    if (target.playlistId != null) {
                        MenuRow(R.drawable.ic_trash, tr(R.string.drop_playlist)) {
                            Store.removeFromPlaylist(target.playlistId, track.id)
                            onClose()
                        }
                    }
                    MenuRow(R.drawable.ic_wave, tr(R.string.go_artist)) {
                        vm.detail = Detail.Artist(track.artist, track.remoteArtistId)
                        vm.playerOpen = false
                        onClose()
                    }
                    if (track.link != null) {
                        MenuRow(R.drawable.ic_library, tr(R.string.open_audius)) {
                            vm.openWeb("https://audius.co" + track.link)
                            onClose()
                        }
                    }
                }
            }
        }
    }
}
