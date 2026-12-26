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

@Composable
private fun linkedPosition(track: LinkedTrack): State<Long> = produceState(Linked.position(), track) {
    while (true) {
        value = Linked.position()
        delay(400)
    }
}

@Composable
fun LinkedMiniPlayer(vm: MareaViewModel, track: LinkedTrack, colors: ArtColors) {
    MiniFrame(
        track.asPlaying(), track.artist + " · " + track.app.name, track.isPlaying, null, colors,
        { vm.playerOpen = true }, { Linked.toggle() }, { Linked.next() }
    )
}

@Composable
fun LinkedPlayerScreen(vm: MareaViewModel, track: LinkedTrack, colors: ArtColors) {
    val context = LocalContext.current
    val info = rememberSongInfo(vm, track.asPlaying(), null, track.durationMs)
    var asked by remember(track.title, track.artist) { mutableStateOf(false) }
    val panel = if (vm.lyricsOn && (info.lines.isNotEmpty() || asked)) Panel.LYRICS else Panel.NONE
    PlayerFrame(
        track.asPlaying(), track.isPlaying, colors, panel, info.credits, { vm.playerOpen = false },
        menu = { },
        actions = { },
        controls = {
            val position by linkedPosition(track)
            SeekBar(track.title, position, track.durationMs, colors) { Linked.seek(it) }
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                MainControls(track.isPlaying, { Linked.previous() }, { Linked.toggle() }, { Linked.next() })
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
            ) {
                PanelButton(R.drawable.ic_lyrics, tr(R.string.lyrics), panel == Panel.LYRICS, colors) {
                    val open = panel != Panel.LYRICS
                    asked = open
                    vm.showLyrics(open)
                }
                TextButton(onClick = { Linked.openApp(context, track.app) }) {
                    Text(tr(R.string.playing_on, track.app.name), color = Foam.copy(alpha = 0.7f), fontSize = 13.sp)
                }
            }
        }
    ) { LyricsPanel(info, linkedPosition(track), colors, { Linked.seek(it) }, null) }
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
            MenuRow(R.drawable.ic_play, tr(R.string.listen_in), Amber) {
                Linked.preferKorda(context)
                vm.playVideo(listOf(song), 0)
                onClose()
            }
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
            WebSite.entries.forEach { site ->
                MenuRow(R.drawable.ic_search, tr(R.string.search_site, site.label)) {
                    vm.openInKorda(song, site)
                    onClose()
                }
            }
            if (installed.none { it.name == "Apple Music" }) MenuRow(R.drawable.ic_open, "Apple Music") {
                vm.openWeb(song.link)
                onClose()
            }
        }
    }
}
