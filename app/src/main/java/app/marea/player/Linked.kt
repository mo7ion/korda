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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat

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

    fun preferred(context: Context): LinkedApp? {
        val saved = prefs(context).getString("linkedApp", null)
        return installed(context).find { it.pkg == saved }
    }

    fun prefer(context: Context, app: LinkedApp) = prefs(context).edit().putString("linkedApp", app.pkg).apply()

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
            artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
            art = art(m),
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

    /** True se il brano è stato chiesto senza uscire da Korda, false se si è aperta l'altra app. */
    fun play(context: Context, app: LinkedApp, song: StoreSong): Boolean {
        val query = song.title + " " + song.artist
        val extras = Bundle().apply {
            putString(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio")
            putString(MediaStore.EXTRA_MEDIA_TITLE, song.title)
            putString(MediaStore.EXTRA_MEDIA_ARTIST, song.artist)
        }
        val open = controllers.find { it.packageName == app.pkg }
        val actions = open?.playbackState?.actions ?: 0L
        if (open != null && actions and PlaybackState.ACTION_PLAY_FROM_SEARCH != 0L) {
            open.transportControls.playFromSearch(query, extras)
            return true
        }
        val ask = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .setPackage(app.pkg).putExtras(extras).putExtra(SearchManager.QUERY, query)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(ask) }.isFailure) {
            val words = Uri.encode(query)
            val url = when (app.name) {
                "Spotify" -> "https://open.spotify.com/search/$words"
                "YouTube Music" -> "https://music.youtube.com/search?q=$words"
                else -> song.link
            }
            val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(Intent(view).setPackage(app.pkg)) }.isFailure) {
                runCatching { context.startActivity(view) }
            }
        }
        return false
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
