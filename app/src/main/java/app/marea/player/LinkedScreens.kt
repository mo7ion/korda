package app.marea.player

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

private fun LinkedTrack.seed() = title.hashCode().toLong()

@Composable
private fun linkedPosition(track: LinkedTrack): State<Long> = produceState(Linked.position(), track) {
    while (true) {
        value = Linked.position()
        delay(400)
    }
}

@Composable
fun LinkedMiniPlayer(vm: MareaViewModel, track: LinkedTrack) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(12.dp))
            .background(lerp(coverTint(track.seed()), Night, 0.62f))
            .clickable(onClickLabel = tr(R.string.open_player)) { vm.playerOpen = true }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Cover(track.seed(), track.title, Modifier.size(44.dp), art = track.art)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(
                track.artist + " · " + track.app.name, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = Mist, fontSize = 13.sp
            )
        }
        IconAction(
            if (track.isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
            if (track.isPlaying) tr(R.string.pause) else tr(R.string.play), size = 28
        ) { Linked.toggle() }
        IconAction(R.drawable.ic_next, tr(R.string.next_song)) { Linked.next() }
    }
}

@Composable
fun LinkedPlayerScreen(vm: MareaViewModel, track: LinkedTrack) {
    val context = LocalContext.current
    BackHandler { vm.playerOpen = false }
    Box(
        Modifier.fillMaxSize().background(lerp(coverTint(track.seed()), Night, 0.35f))
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        AsyncImage(
            model = track.art, contentDescription = null, contentScale = ContentScale.Crop,
            alpha = if (Build.VERSION.SDK_INT >= 31) 0.55f else 0.12f,
            modifier = Modifier.fillMaxSize().blur(70.dp)
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Night.copy(alpha = 0.35f), Night))))
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp)) {
            IconAction(R.drawable.ic_down, tr(R.string.close_player), size = 30) { vm.playerOpen = false }
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                Cover(
                    track.seed(), track.title,
                    Modifier.aspectRatio(1f).shadow(24.dp, RoundedCornerShape(12.dp)), corner = 12, art = track.art
                )
            }
            Text(track.title, Modifier.basicMarquee(), maxLines = 1, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Mist)
            val position by linkedPosition(track)
            SeekBar(track.title, position, track.durationMs) { Linked.seek(it) }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically
            ) {
                IconAction(R.drawable.ic_prev, tr(R.string.prev_song), size = 34) { Linked.previous() }
                FilledIconButton(onClick = { Linked.toggle() }, Modifier.size(72.dp), shape = CircleShape) {
                    Icon(
                        painterResource(if (track.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                        if (track.isPlaying) tr(R.string.pause) else tr(R.string.play), Modifier.size(36.dp)
                    )
                }
                IconAction(R.drawable.ic_next, tr(R.string.next_song), size = 34) { Linked.next() }
            }
            TextButton(onClick = { Linked.openApp(context, track.app) }, Modifier.align(Alignment.CenterHorizontally)) {
                Text(tr(R.string.playing_on, track.app.name), color = Mist, fontSize = 13.sp)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Scelta dell'app che suona i brani famosi e collegamento dei comandi. */
@Composable
fun FamousSheet(vm: MareaViewModel, song: StoreSong, onClose: () -> Unit) {
    val context = LocalContext.current
    val installed = remember { Linked.installed(context) }
    var access by remember { mutableStateOf(Linked.hasAccess(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { access = Linked.hasAccess(context) }
    ModalBottomSheet(onDismissRequest = onClose, containerColor = Deep, contentColor = Foam) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text(
                tr(R.string.listen_on, song.title), Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            if (installed.isNotEmpty() && !access) {
                Text(
                    tr(R.string.link_why), Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    color = Mist, fontSize = 13.sp, lineHeight = 19.sp
                )
                Button(
                    onClick = { Linked.openAccessSettings(context) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp).height(50.dp)
                ) { Text(tr(R.string.link_allow), fontWeight = FontWeight.Bold) }
                if (Build.VERSION.SDK_INT >= 33) TextButton(
                    onClick = { Linked.openAppInfo(context) }, modifier = Modifier.padding(horizontal = 12.dp)
                ) { Text(tr(R.string.link_blocked), fontSize = 13.sp) }
            }
            installed.forEach { app ->
                MenuRow(R.drawable.ic_play, app.name) {
                    Linked.prefer(context, app)
                    vm.startFamous(app, song)
                    onClose()
                }
            }
            MenuRow(R.drawable.ic_open, "YouTube") {
                vm.openWeb("https://www.youtube.com/results?search_query=" + android.net.Uri.encode(song.title + " " + song.artist))
                onClose()
            }
            if (installed.none { it.name == "Apple Music" }) MenuRow(R.drawable.ic_open, "Apple Music") {
                vm.openWeb(song.link)
                onClose()
            }
        }
    }
}
