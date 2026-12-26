package app.marea.player

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/** Siti musicali che Korda può mostrare al suo interno, così come sono. */
enum class WebSite(val label: String, private val search: String, private val hosts: List<String>) {
    YOUTUBE("YouTube", "https://m.youtube.com/results?search_query=", listOf("youtube.com", "consent.google.com")),
    SOUNDCLOUD("SoundCloud", "https://soundcloud.com/search/sounds?q=", listOf("soundcloud.com"));

    fun address(song: StoreSong): String = search + Uri.encode(cleanTitle(song.title) + " " + song.artist)

    fun owns(uri: Uri): Boolean {
        val host = uri.host ?: return false
        return uri.scheme == "https" && hosts.any { host == it || host.endsWith(".$it") }
    }
}

data class WebSong(val song: StoreSong, val site: WebSite)

@SuppressLint("SetJavaScriptEnabled")
private fun newPage(context: Context, onOutside: (Uri) -> Unit): WebView = WebView(context).apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    setBackgroundColor(0xFF130F17.toInt())
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            if (!request.isForMainFrame || WebSite.entries.any { it.owns(uri) }) return false
            // I link "apri nell'app" si ignorano: si resta in Korda. Gli altri siti vanno nel browser.
            if (uri.scheme == "https" && request.hasGesture()) onOutside(uri)
            return true
        }
    }
}

/** Il sito resta visibile sopra la barra in basso: intero, oppure ridotto mentre si usa il resto di Korda. */
@Composable
fun WebDock(vm: MareaViewModel, web: WebSong) {
    val context = LocalContext.current
    val screen = LocalConfiguration.current.screenHeightDp.dp
    val height by animateDpAsState(if (vm.webLarge) screen * 0.72f else 300.dp.coerceAtMost(screen * 0.5f), spring(dampingRatio = 0.85f), label = "web")
    val page = remember { newPage(context) { vm.openWeb(it.toString()) } }

    DisposableEffect(page) {
        onDispose {
            page.stopLoading()
            page.destroy()
        }
    }
    LaunchedEffect(web) { page.loadUrl(web.site.address(web.song)) }
    // Fuori da Korda la pagina si ferma, come prevede YouTube senza abbonamento.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { page.onPause() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { page.onResume() }
    BackHandler(enabled = vm.webLarge) { if (page.canGoBack()) page.goBack() else vm.webLarge = false }

    Column(
        Modifier.fillMaxWidth().height(height).padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)).background(Deep)
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(web.song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(web.song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = Mist)
            }
            IconButton(onClick = { vm.webLarge = !vm.webLarge }) {
                Icon(
                    painterResource(R.drawable.ic_down), if (vm.webLarge) tr(R.string.web_shrink) else tr(R.string.web_expand),
                    Modifier.size(26.dp).rotate(if (vm.webLarge) 0f else 180f)
                )
            }
            IconAction(R.drawable.ic_close, tr(R.string.web_close), size = 22) { vm.web = null }
        }
        if (vm.webLarge) Row(
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            WebSite.entries.forEach { site -> GlassPill(site.label, web.site == site) { vm.openInKorda(web.song, site) } }
            Text(tr(R.string.web_tip), Modifier.padding(start = 4.dp), color = Mist, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 2)
        }
        AndroidView(factory = { page }, modifier = Modifier.fillMaxWidth().weight(1f))
    }
}
