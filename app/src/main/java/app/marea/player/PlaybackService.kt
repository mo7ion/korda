package app.marea.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Timer di spegnimento: vive nel servizio, quindi funziona anche ad app chiusa. */
object SleepTimer {
    private val handler = Handler(Looper.getMainLooper())
    private val state = MutableStateFlow<Int?>(null)
    val minutes: StateFlow<Int?> = state
    internal var onEnd: (() -> Unit)? = null

    fun start(min: Int) {
        cancel()
        state.value = min
        handler.postDelayed({
            state.value = null
            onEnd?.invoke()
        }, min * 60_000L)
    }

    fun cancel() {
        handler.removeCallbacksAndMessages(null)
        state.value = null
    }
}

fun PlaybackException.isNetwork(): Boolean =
    errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
        errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT

class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var lastCounted: String? = null
    private var errorsInARow = 0

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(attributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) errorsInARow = 0
                count(player)
                saveQueue(player)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                count(player)
                saveQueue(player)
            }

            // Un file danneggiato non deve fermare la musica: si passa al successivo.
            override fun onPlayerError(error: PlaybackException) {
                // Senza rete saltare non serve: si riprende dallo stesso punto premendo play.
                if (error.isNetwork()) return
                errorsInARow++
                if (errorsInARow <= 5 && player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                }
            }
        })
        SleepTimer.onEnd = { player.pause() }

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(SessionCallback())
            .build()
    }

    private fun count(player: Player) {
        val id = player.currentMediaItem?.mediaId ?: return
        if (player.isPlaying && id != lastCounted) {
            lastCounted = id
            id.toLongOrNull()?.let { Store.recordPlay(it) }
        }
    }

    private fun saveQueue(player: Player) {
        if (player.mediaItemCount == 0) return
        val ids = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId.toLongOrNull() ?: -1L }
        Store.saveQueue(ids, player.currentMediaItemIndex, player.currentPosition)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        SleepTimer.cancel()
        SleepTimer.onEnd = null
        session?.let {
            saveQueue(it.player)
            it.player.release()
            it.release()
        }
        session = null
        super.onDestroy()
    }

    private class SessionCallback : MediaSession.Callback {
        /** Accetta solo brani del telefono o già scelti nel catalogo online. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val items: MutableList<MediaItem> = mediaItems.mapNotNull { item ->
                val id = item.mediaId.toLongOrNull() ?: return@mapNotNull null
                val uri = playUri(id) ?: return@mapNotNull null
                item.buildUpon().setUri(uri).build()
            }.toMutableList()
            return Futures.immediateFuture(items)
        }
    }
}
