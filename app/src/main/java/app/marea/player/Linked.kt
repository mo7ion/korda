package app.marea.player

import android.app.SearchManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.delay

/**
 * Android concede i comandi musicali delle altre app solo a chi ha l'accesso alle notifiche.
 * Questo servizio è vuoto: Korda non legge né conserva alcuna notifica.
 */
class MediaAccessService : NotificationListenerService()

data class LinkedApp(val pkg: String, val name: String)

data class LinkedTrack(
    val app: LinkedApp,
    val title: String,
    val artist: String,
    val art: Any?,
    val isPlaying: Boolean,
    val durationMs: Long
)

/** Riproduzione affidata a un'altra app, comandata dal player di Korda. */
object Linked {
    val apps = listOf(
        LinkedApp("com.spotify.music", "Spotify"),
        LinkedApp("com.google.android.apps.youtube.music", "YouTube Music"),
        LinkedApp("com.apple.android.music", "Apple Music")
    )

    var now by mutableStateOf<LinkedTrack?>(null)
        private set

    private val handler = Handler(Looper.getMainLooper())
    private var manager: MediaSessionManager? = null
    private var controllers: List<MediaController> = emptyList()
    private var current: MediaController? = null

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = update()
        override fun onMetadataChanged(metadata: MediaMetadata?) = update()
    }
    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { use(it.orEmpty()) }

    fun installed(context: Context): List<LinkedApp> =
        apps.filter { context.packageManager.getLaunchIntentForPackage(it.pkg) != null }

    fun hasAccess(context: Context): Boolean =
        context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

    private fun prefs(context: Context) = context.getSharedPreferences("korda", Context.MODE_PRIVATE)

    /** Null: i brani famosi si ascoltano dentro Korda, che è la scelta iniziale. */
    fun preferred(context: Context): LinkedApp? {
        val saved = prefs(context).getString("famousWith", null)
        return installed(context).find { it.pkg == saved }
    }

    fun prefer(context: Context, app: LinkedApp) = prefs(context).edit().putString("famousWith", app.pkg).apply()

    fun preferredSite(context: Context): WebSite =
        WebSite.entries.find { it.name == prefs(context).getString("famousWith", null) } ?: WebSite.YOUTUBE

    fun prefer(context: Context, site: WebSite) = prefs(context).edit().putString("famousWith", site.name).apply()

    fun pause() {
        controllers.filter { it.playing() }.forEach { it.transportControls.pause() }
    }

    /** Si può chiamare più volte: si collega appena il permesso c'è. */
    fun connect(context: Context) {
        if (!hasAccess(context)) {
            use(emptyList())
            manager = null
            return
        }
        val component = ComponentName(context, MediaAccessService::class.java)
        runCatching {
            val m = context.getSystemService(MediaSessionManager::class.java)
            if (manager == null) {
                m.addOnActiveSessionsChangedListener(sessions, component, handler)
                manager = m
            }
            use(m.getActiveSessions(component))
        }
    }

    private fun use(list: List<MediaController>) {
        controllers.forEach { it.unregisterCallback(callback) }
        controllers = list.filter { c -> apps.any { it.pkg == c.packageName } }
        controllers.forEach { it.registerCallback(callback, handler) }
        update()
    }

    private fun MediaController.playing(): Boolean {
        val s = playbackState?.state
        return s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING
    }

    private fun update() {
        val c = controllers.find { it.playing() }
            ?: controllers.find { it.packageName == current?.packageName }
            ?: controllers.firstOrNull()
        current = c
        val m = c?.metadata
        val app = apps.find { it.pkg == c?.packageName }
        val title = m?.getString(MediaMetadata.METADATA_KEY_TITLE)
        now = if (c == null || m == null || app == null || title.isNullOrBlank()) null else LinkedTrack(
            app = app,
            title = title,
            artist = cleanArtist(m.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()),
            // La copertina può arrivare dopo il titolo: nel frattempo resta quella che c'era.
            art = art(m) ?: now?.takeIf { it.app == app && it.title == title }?.art,
            isPlaying = c.playing(),
            durationMs = m.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
        )
    }

    private fun art(m: MediaMetadata): Any? {
        val bitmap: Bitmap? = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
        return bitmap ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)?.takeIf { it.startsWith("https://") }
    }

    fun position(): Long {
        val s = current?.playbackState ?: return 0L
        val moved = if (s.state == PlaybackState.STATE_PLAYING) {
            ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong()
        } else 0L
        return (s.position + moved).coerceAtLeast(0L)
    }

    fun toggle() {
        val c = current ?: return
        if (c.playing()) c.transportControls.pause() else c.transportControls.play()
    }

    fun next() { current?.transportControls?.skipToNext() }
    fun previous() { current?.transportControls?.skipToPrevious() }
    fun seek(ms: Long) { current?.transportControls?.seekTo(ms) }

    private fun session(app: LinkedApp) = controllers.find { it.packageName == app.pkg }

    private fun MediaController.title() = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()

    private fun request(song: StoreSong) = Bundle().apply {
        putString(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio")
        putString(MediaStore.EXTRA_MEDIA_TITLE, song.title)
        putString(MediaStore.EXTRA_MEDIA_ARTIST, song.artist)
    }

    private suspend fun waitFor(limitMs: Long, ready: () -> Boolean): Boolean {
        val end = SystemClock.elapsedRealtime() + limitMs
        while (SystemClock.elapsedRealtime() < end) {
            if (ready()) return true
            delay(200)
        }
        return ready()
    }

    /** Come il tasto play delle cuffie: avvia l'altra app in sottofondo, senza mostrarla. */
    private fun wake(context: Context, app: LinkedApp) {
        val button = Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(app.pkg)
        val receiver = context.packageManager.queryBroadcastReceivers(button, 0).firstOrNull()?.activityInfo ?: return
        button.component = ComponentName(receiver.packageName, receiver.name)
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val event = Intent(button).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(action, KeyEvent.KEYCODE_MEDIA_PLAY))
            runCatching { context.sendOrderedBroadcast(event, null) }
        }
    }

    /** App che in questa sessione hanno ignorato le richieste: inutile far aspettare ancora. */
    private val refused = mutableSetOf<String>()

    /** Chiede il brano restando in Korda. False se l'altra app non risponde o ignora la richiesta. */
    suspend fun play(context: Context, app: LinkedApp, song: StoreSong): Boolean {
        if (app.pkg in refused) return false
        connect(context)
        val woken = session(app) == null
        if (woken) {
            wake(context, app)
            waitFor(3_500) { session(app) != null }
        }
        val c = session(app)
        if (c == null) {
            refused += app.pkg
            return false
        }
        val before = c.title()
        val wanted = normalize(song.title.substringBefore(" (").substringBefore(" ["))
        c.transportControls.playFromSearch(song.title + " " + song.artist, request(song))
        // Alcune app gratuite scelgono un brano simile: vale anche quello, purché sia cambiato.
        val started = waitFor(2_500) {
            val now = session(app)
            now != null && now.playing() && (wanted in normalize(now.title()) || now.title() != before)
        }
        if (!started) {
            refused += app.pkg
            if (woken) c.transportControls.pause()
        }
        return started
    }

    /** Solo su richiesta: apre l'altra app sul brano e dopo poco prova a riportare avanti Korda. */
    fun openAndReturn(context: Context, app: LinkedApp, song: StoreSong) {
        refused -= app.pkg // appena aperta potrebbe accettare le richieste successive
        val query = song.title + " " + song.artist
        val ask = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .setPackage(app.pkg).putExtras(request(song)).putExtra(SearchManager.QUERY, query)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(ask) }.isFailure) openApp(context, app)
        handler.postDelayed({
            val back = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            runCatching { context.startActivity(back) }
        }, 3_000)
    }

    fun openApp(context: Context, app: LinkedApp) {
        context.packageManager.getLaunchIntentForPackage(app.pkg)?.let { runCatching { context.startActivity(it) } }
    }

    fun openAccessSettings(context: Context) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openAppInfo(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}
