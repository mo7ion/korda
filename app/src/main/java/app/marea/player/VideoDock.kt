package app.marea.player

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

data class VideoSong(val list: List<StoreSong>, val index: Int) {
    val song: StoreSong get() = list[index]
}

enum class VideoStatus { LOADING, READY, MISSING, KEY_REFUSED, OFFLINE }

fun StoreSong.asPlaying() = Playing("web$title$artist", title, artist, title.hashCode().toLong(), artworkUrl)

/** Identifica Korda presso YouTube, che chiede l'ID dell'app come indirizzo di provenienza. */
private const val ORIGIN = "https://app.marea.player"

private const val PAGE = """<!DOCTYPE html><html><head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#p{position:absolute;inset:0;width:100%;height:100%}</style>
</head><body><div id="p"></div><script>
var ids=[],n=0,player=null,ready=false;
function start(){ if(n<ids.length) player.loadVideoById(ids[n]); else Korda.failed(); }
function load(list){ ids=list; n=0; if(ready) start(); }
function act(name,value){ if(ready) player[name](value,true); }
function onYouTubeIframeAPIReady(){
  player=new YT.Player('p',{width:'100%',height:'100%',
    playerVars:{autoplay:1,playsinline:1,controls:0,fs:0,rel:0,origin:'https://app.marea.player',widget_referrer:'https://app.marea.player'},
    events:{
      onReady:function(){ ready=true; if(ids.length) start(); },
      onStateChange:function(e){ Korda.state(e.data); },
      onError:function(){ n++; start(); }
    }});
}
setInterval(function(){ if(ready&&player.getCurrentTime) Korda.time(Math.round(player.getCurrentTime()*1000)||0,Math.round(player.getDuration()*1000)||0); },400);
</script><script src="https://www.youtube.com/iframe_api" onerror="Korda.failed()"></script></body></html>"""

/** Riceve dalla pagina solo stato e tempi. */
private class PlayerBridge(private val vm: MareaViewModel) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun state(value: Int) {
        main.post { vm.onVideoState(value) }
    }

    @JavascriptInterface
    fun time(position: Int, duration: Int) {
        main.post { vm.onVideoTime(position.toLong(), duration.toLong()) }
    }

    @JavascriptInterface
    fun failed() {
        main.post { vm.onVideoFailed() }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun newVideoPage(context: Context, vm: MareaViewModel): WebView = WebView(context).apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    setBackgroundColor(android.graphics.Color.BLACK)
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.mediaPlaybackRequiresUserGesture = false // il tocco c'è già stato, sul brano
    addJavascriptInterface(PlayerBridge(vm), "Korda")
    webViewClient = object : WebViewClient() {
        // I collegamenti del player restano attivi e si aprono fuori.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            if (request.url.scheme == "https" && request.hasGesture()) vm.openWeb(request.url.toString())
            return true
        }
    }
}

/**
 * Player dei brani famosi. Il video è quello ufficiale incorporato di YouTube, sempre visibile e mai coperto;
 * tutto il resto, dai colori ai testi ai comandi, è di Korda. Ridotto, resta sopra la barra in basso.
 */
@Composable
fun VideoDock(vm: MareaViewModel, video: VideoSong, colors: ArtColors, full: Dp) {
    val context = LocalContext.current
    val screen = LocalConfiguration.current
    val wide = screen.screenWidthDp > screen.screenHeightDp
    val open = vm.videoLarge || wide
    val playing = video.song.asPlaying()
    val info = rememberSongInfo(vm, playing, null, vm.videoDuration, awaitDuration = true)
    val page = remember { newVideoPage(context, vm) }
    var loaded by remember { mutableStateOf(false) }
    var editKey by remember { mutableStateOf(false) }

    DisposableEffect(page) {
        onDispose {
            page.removeJavascriptInterface("Korda")
            page.stopLoading()
            page.destroy()
        }
    }
    LaunchedEffect(vm.videoIds) {
        if (vm.videoIds.isEmpty()) return@LaunchedEffect
        val list = vm.videoIds.joinToString(",", "[", "]") { "\"$it\"" }
        if (loaded) page.evaluateJavascript("load($list)", null)
        else {
            loaded = true
            page.loadDataWithBaseURL("$ORIGIN/", PAGE.replace("var ids=[]", "var ids=$list"), "text/html", "utf-8", null)
        }
    }
    LaunchedEffect(page) { vm.videoCommands.collect { page.evaluateJavascript(it, null) } }
    // YouTube non permette l'ascolto in sottofondo: fuori da Korda il video va in pausa.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { page.evaluateJavascript("act('pauseVideo')") { page.onPause() } }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { page.onResume() }
    BackHandler(enabled = open) { if (wide) vm.closeVideo() else vm.videoLarge = false }

    // Alla comparsa parte ridotto e si apre.
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val grow by animateFloatAsState(if (shown && open) 1f else 0f, spring(dampingRatio = 0.9f, stiffness = 260f), label = "video")
    val videoHeight = (screen.screenWidthDp * 9 / 16).coerceAtLeast(200).dp
    val small = videoHeight + 64.dp

    val picture: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
            if (vm.videoStatus == VideoStatus.READY) {
                AndroidView(
                    factory = {
                        (page.parent as? ViewGroup)?.removeView(page)
                        page
                    },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                VideoNotice(vm, video.song) { editKey = true }
            }
        }
    }

    Box(Modifier.fillMaxWidth().height(if (wide) full else lerp(small, full, grow)).background(colors.base).clipToBounds()) {
        if (grow > 0f || wide) FlowingBackground(colors, Modifier.fillMaxSize())
        if (wide) {
            Row(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1.1f)) {
                    VideoHeader(vm, wide)
                    picture(Modifier.fillMaxWidth().weight(1f).heightIn(min = 200.dp))
                }
                VideoDetails(vm, video, playing, info, colors, Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                AnimatedVisibility(open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    Box(Modifier.statusBarsPadding().padding(horizontal = 16.dp)) { VideoHeader(vm, wide) }
                }
                picture(Modifier.fillMaxWidth().height(videoHeight))
                if (open) {
                    VideoDetails(
                        vm, video, playing, info, colors,
                        Modifier.fillMaxWidth().weight(1f).navigationBarsPadding().padding(horizontal = 20.dp)
                    )
                } else {
                    VideoSmallBar(vm, video, colors)
                }
            }
        }
    }
    if (editKey) KeyDialog(vm) { editKey = false }
}

@Composable
private fun VideoHeader(vm: MareaViewModel, wide: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!wide) GlassButton(R.drawable.ic_down, tr(R.string.web_shrink), 44.dp, 26.dp) { vm.videoLarge = false }
        Text(
            tr(R.string.played_by, "YouTube"),
            Modifier.weight(1f).clickable(enabled = vm.videoIds.isNotEmpty()) {
                vm.videoIds.firstOrNull()?.let { vm.openWeb("https://www.youtube.com/watch?v=$it") }
            }.padding(vertical = 10.dp),
            color = Foam.copy(alpha = 0.7f), fontSize = 13.sp, textAlign = TextAlign.Center
        )
        GlassButton(R.drawable.ic_close, tr(R.string.web_close), 44.dp, 20.dp) { vm.closeVideo() }
    }
}

@Composable
private fun VideoDetails(
    vm: MareaViewModel, video: VideoSong, playing: Playing, info: InfoState, colors: ArtColors, modifier: Modifier
) {
    val lyrics = vm.lyricsOn && info.lines.isNotEmpty()
    Column(modifier) {
        TitleRow(playing, colors, info.credits, {
            GlassButton(
                R.drawable.ic_lyrics, tr(R.string.lyrics), 46.dp, 20.dp,
                if (lyrics) colors.accent else Foam.copy(alpha = 0.7f), if (lyrics) 0.26f else 0.08f
            ) {
                if (info.lines.isEmpty() && !info.loading) vm.say(R.string.lyrics_none)
                vm.showLyrics(!lyrics)
            }
        })
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            if (lyrics) LyricsPanel(info, vm.videoPosition, colors, { vm.seekVideo(it) }, null)
            else Cover(playing.seed, playing.title, Modifier.fillMaxHeight(0.86f).aspectRatio(1f), corner = 16, art = playing.art)
        }
        SeekBar(playing.key, vm.videoPosition.longValue, vm.videoDuration, colors) { vm.seekVideo(it) }
        Box(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 14.dp), contentAlignment = Alignment.Center) {
            MainControls(vm.videoPlaying, { vm.previousVideo() }, { vm.toggleVideo() }, { vm.nextVideo() })
        }
    }
}

@Composable
private fun VideoSmallBar(vm: MareaViewModel, video: VideoSong, colors: ArtColors) {
    Row(
        Modifier.fillMaxWidth().height(64.dp).clickable(onClickLabel = tr(R.string.open_player)) { vm.videoLarge = true }
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(video.song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
            Text(
                video.song.artist + " · YouTube", maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = colors.accent.copy(alpha = 0.85f), fontSize = 13.sp
            )
        }
        IconAction(
            if (vm.videoPlaying) R.drawable.ic_pause else R.drawable.ic_play,
            if (vm.videoPlaying) tr(R.string.pause) else tr(R.string.play), size = 28
        ) { vm.toggleVideo() }
        if (video.index < video.list.lastIndex) IconAction(R.drawable.ic_next, tr(R.string.next_song)) { vm.nextVideo() }
        IconAction(R.drawable.ic_close, tr(R.string.web_close), Foam.copy(alpha = 0.7f), 20) { vm.closeVideo() }
    }
}

/** Al posto del video mentre lo si cerca, o quando non si può riprodurre. */
@Composable
private fun VideoNotice(vm: MareaViewModel, song: StoreSong, onKey: () -> Unit) {
    val context = LocalContext.current
    if (vm.videoStatus == VideoStatus.LOADING) {
        CircularProgressIndicator(color = Foam)
        return
    }
    val noKey = Videos.activeKey(context).isEmpty()
    Column(Modifier.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            tr(
                when (vm.videoStatus) {
                    VideoStatus.OFFLINE -> R.string.no_net_body
                    VideoStatus.KEY_REFUSED -> R.string.key_refused
                    else -> if (noKey) R.string.key_needed else R.string.video_missing
                }
            ),
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(10.dp))
        if (vm.videoStatus == VideoStatus.OFFLINE) {
            GlassPill(tr(R.string.retry), true) { vm.retryVideo() }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.videoStatus == VideoStatus.KEY_REFUSED || noKey) {
                    GlassPill(tr(R.string.key_title), true, onKey)
                }
                GlassPill(tr(R.string.retry), false) { vm.retryVideo() }
            }
            TextButton(onClick = { vm.openInKorda(song, WebSite.YOUTUBE) }) {
                Text(tr(R.string.search_site, "YouTube"), color = Foam.copy(alpha = 0.7f), fontSize = 13.sp)
            }
            if (vm.videoTrouble.isNotEmpty()) Text(
                vm.videoTrouble, color = Foam.copy(alpha = 0.45f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Chiave personale e facoltativa: la inserisce l'utente e serve solo alla ricerca ufficiale di YouTube. */
@Composable
fun KeyDialog(vm: MareaViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    var key by remember { mutableStateOf(Videos.key(context)) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr(R.string.key_title)) },
        text = {
            Column {
                Text(tr(R.string.key_body), fontSize = 14.sp, lineHeight = 20.sp)
                TextButton(onClick = {
                    vm.openWeb("https://console.cloud.google.com/apis/library/youtube.googleapis.com")
                }) { Text(tr(R.string.key_open)) }
                OutlinedTextField(
                    key, { key = it.trim() }, label = { Text(tr(R.string.key_title)) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), shape = RoundedCornerShape(12.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.saveKey(key)
                onClose()
            }) { Text(tr(R.string.key_save)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(tr(R.string.cancel)) } }
    )
}
