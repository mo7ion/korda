package app.marea.player

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

data class QueueItem(val index: Int, val trackId: Long)

data class PlayerUi(
    val trackId: Long? = null,
    val isPlaying: Boolean = false,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val upNext: List<QueueItem> = emptyList(),
    /** Posizione a musica ferma: fa aggiornare la barra anche se la sposti in pausa. */
    val pausedAt: Long = 0L
)

enum class SearchFilter { ALL, SONGS, ARTISTS, PLAYLISTS }

enum class Tab { NOW, SEARCH, COLLECTION }

sealed interface Detail {
    data class Album(val id: Long) : Detail
    data class Artist(val name: String, val remoteId: String? = null) : Detail
    data class OfPlaylist(val id: Long) : Detail
    data class OnlinePlaylist(val id: String, val name: String) : Detail
}

class MareaViewModel(app: Application) : AndroidViewModel(app) {
    /** Brani del telefono; null finché la prima lettura non è finita. */
    var tracks by mutableStateOf<List<Track>?>(null)
        private set
    var byId by mutableStateOf<Map<Long, Track>>(emptyMap())
        private set
    var player by mutableStateOf(PlayerUi())
        private set
    var message by mutableStateOf<String?>(null)
    var lyricsVersion by mutableStateOf(0)
        private set

    var tab by mutableStateOf(Tab.NOW)
    var detail by mutableStateOf<Detail?>(null)
    var infoOpen by mutableStateOf(false)
    var playerOpen by mutableStateOf(false)
    var trending by mutableStateOf<Load>(Load.Loading)
        private set
    var hits by mutableStateOf<List<StoreSong>>(emptyList())
        private set
    var allTime by mutableStateOf<List<Track>>(emptyList())
        private set
    var genre by mutableStateOf<String?>(null)
    var shelf by mutableStateOf(0)
    var filter by mutableStateOf(SearchFilter.ALL)
    var query by mutableStateOf("")

    private var controller: MediaController? = null
    private val controllerFuture: ListenableFuture<MediaController>

    init {
        Store.init(app)
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(app, token).buildAsync()
        controllerFuture.addListener({
            val c = runCatching { controllerFuture.get() }.getOrNull()
            if (c != null) {
                controller = c
                c.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) = sync()
                    override fun onPlayerError(error: PlaybackException) {
                        say(if (error.isNetwork()) R.string.no_net_body else R.string.bad_file)
                    }
                })
                restoreQueue()
                sync()
            }
        }, ContextCompat.getMainExecutor(app))
        loadTrending()
    }

    suspend fun fetch(block: () -> List<Track>): Load = withContext(Dispatchers.IO) {
        runCatching { block() }.fold({ Load.Ready(it) }, { Load.Failed })
    }

    /** Come [fetch], ma se qualcosa va storto la sezione semplicemente non compare. */
    suspend fun <T> optional(block: () -> List<T>): List<T> = withContext(Dispatchers.IO) {
        runCatching { block() }.getOrDefault(emptyList())
    }

    fun loadTrending() {
        trending = Load.Loading
        viewModelScope.launch { trending = fetch { Catalog.picks() } }
        viewModelScope.launch { hits = optional { Catalog.hits(chartCountry()) } }
        viewModelScope.launch { allTime = optional { Catalog.allTime() } }
    }

    private fun chartCountry(): String {
        val locale = getApplication<Application>().resources.configuration.locales[0]
        return locale.country.ifEmpty { mapOf("it" to "IT", "es" to "ES", "fr" to "FR", "de" to "DE", "pt" to "BR")[locale.language] ?: "US" }
    }

    suspend fun onlineLyrics(title: String, artist: String, durationMs: Long): List<LyricLine> =
        optional { SongInfo.lyrics(title, artist, durationMs) }

    suspend fun credits(title: String, artist: String): Credits = withContext(Dispatchers.IO) {
        try {
            SongInfo.credits(title, artist)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Credits()
        }
    }

    private val settings = app.getSharedPreferences("korda", Application.MODE_PRIVATE)

    /** Se mostrare il testo quando c'è: la scelta vale anche per i brani successivi. */
    var lyricsOn by mutableStateOf(settings.getBoolean("lyricsOn", true))
        private set

    fun showLyrics(on: Boolean) {
        lyricsOn = on
        settings.edit().putBoolean("lyricsOn", on).apply()
    }

    /** Conserva la scheda dei brani online, per ritrovarli in coda, preferiti e playlist. */
    fun keep(list: List<Track>) {
        Store.remember(list)
        rebuild()
    }

    private fun rebuild() {
        byId = Store.data.value.online + tracks.orEmpty().associateBy { it.id }
    }

    /** Il brano dell'altra app, quando è quello l'ultimo ascoltato. */
    val linked: LinkedTrack?
        get() = Linked.now?.takeIf { !player.isPlaying && (it.isPlaying || linkedLast) }
    private var linkedJob: Job? = null
    private var startingSong: StoreSong? = null

    /** App che sta avviando un brano. */
    var starting by mutableStateOf<String?>(null)
        private set

    /** Richiesta rimasta senza risposta: sarà l'utente a decidere se aprire l'altra app. */
    var unanswered by mutableStateOf<Pair<LinkedApp, StoreSong>?>(null)
    private var linkedLast by mutableStateOf(false)

    /** Restituisce false se bisogna prima scegliere l'app o collegare i comandi. */
    fun playFamous(song: StoreSong): Boolean {
        val app = getApplication<Application>()
        val target = Linked.preferred(app)
        if (target == null) {
            openInKorda(song, Linked.preferredSite(app))
            return true
        }
        if (!Linked.hasAccess(app)) return false
        startFamous(target, song)
        return true
    }

    var web by mutableStateOf<WebSong?>(null)
    var webLarge by mutableStateOf(true)

    /** Apre il brano nel sito scelto, dentro Korda, e ferma il resto. */
    fun openInKorda(song: StoreSong, site: WebSite) {
        controller?.pause()
        Linked.pause()
        Linked.prefer(getApplication<Application>(), site)
        web = WebSong(song, site)
        webLarge = true
        playerOpen = false
    }

    fun startFamous(target: LinkedApp, song: StoreSong) {
        // Toccare di nuovo lo stesso brano non deve far ripartire l'attesa.
        if (linkedJob?.isActive == true && startingSong == song) return
        startingSong = song
        controller?.pause()
        linkedLast = true
        web = null
        linkedJob?.cancel()
        linkedJob = viewModelScope.launch {
            starting = target.name + ": " + song.title
            val ok = try {
                Linked.play(getApplication<Application>(), target, song)
            } finally {
                starting = null
            }
            if (!ok) unanswered = target to song
        }
    }

    fun openWeb(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { getApplication<Application>().startActivity(intent) }
    }

    fun say(id: Int, vararg args: Any) {
        message = Lang.wrap(getApplication<Application>()).getString(id, *args)
    }

    fun refresh(allowed: Boolean) {
        Linked.connect(getApplication<Application>())
        if (trending is Load.Failed) loadTrending()
        viewModelScope.launch {
            val list = if (!allowed) emptyList() else withContext(Dispatchers.IO) {
                runCatching { MusicLibrary.load(Lang.wrap(getApplication<Application>())) }.getOrDefault(emptyList())
            }
            tracks = list
            rebuild()
            restoreQueue()
        }
    }

    /** Alla riapertura ritrovi la coda dove l'avevi lasciata, in pausa. */
    private fun restoreQueue() {
        val c = controller ?: return
        if (tracks == null || c.mediaItemCount > 0) return
        val saved = Store.data.value
        val current = saved.queue.getOrNull(saved.queueIndex)
        val list = saved.queue.mapNotNull { byId[it] }
        if (list.isEmpty()) return
        val index = list.indexOfFirst { it.id == current }
        val position = if (index >= 0) saved.queuePosition else 0L
        c.setMediaItems(list.map { it.toMediaItem() }, index.coerceAtLeast(0), position)
        c.prepare()
    }

    private fun sync() {
        val c = controller ?: return
        val timeline = c.currentTimeline
        val next = mutableListOf<QueueItem>()
        if (!timeline.isEmpty) {
            var i = c.currentMediaItemIndex
            while (next.size < 200) {
                i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, c.shuffleModeEnabled)
                if (i == C.INDEX_UNSET) break
                next += QueueItem(i, c.getMediaItemAt(i).mediaId.toLongOrNull() ?: -1L)
            }
        }
        if (c.isPlaying) linkedLast = false
        val id = c.currentMediaItem?.mediaId?.toLongOrNull()
        player = PlayerUi(
            trackId = id,
            isPlaying = c.isPlaying,
            durationMs = if (c.duration > 0) c.duration else id?.let { byId[it]?.durationMs } ?: 0L,
            shuffle = c.shuffleModeEnabled,
            repeatMode = c.repeatMode,
            upNext = next,
            pausedAt = if (c.isPlaying) 0L else c.currentPosition
        )
    }

    fun position(): Long = controller?.currentPosition ?: 0L

    fun play(list: List<Track>, index: Int) {
        val c = controller ?: return
        if (list.isEmpty()) return
        keep(list)
        c.setMediaItems(list.map { it.toMediaItem() }, index, 0L)
        c.prepare()
        c.play()
    }

    fun playAll(list: List<Track>, shuffle: Boolean) {
        val c = controller ?: return
        if (list.isEmpty()) return
        c.shuffleModeEnabled = shuffle
        play(list, if (shuffle) Random.nextInt(list.size) else 0)
    }

    fun playNext(track: Track) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return play(listOf(track), 0)
        keep(listOf(track))
        c.addMediaItem(c.currentMediaItemIndex + 1, track.toMediaItem())
        say(if (c.shuffleModeEnabled) R.string.queued else R.string.queued_next)
    }

    fun addToQueue(track: Track) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return play(listOf(track), 0)
        keep(listOf(track))
        c.addMediaItem(track.toMediaItem())
        say(R.string.queued)
    }

    fun toggle() {
        val c = controller ?: return
        if (c.isPlaying) {
            c.pause()
            return
        }
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
        c.play()
    }

    fun next() { controller?.seekToNext() }
    fun previous() { controller?.seekToPrevious() }
    fun seek(ms: Long) { controller?.seekTo(ms) }
    fun jumpTo(index: Int) {
        val c = controller ?: return
        c.seekToDefaultPosition(index)
        c.play()
    }
    fun removeFromQueue(index: Int) { controller?.removeMediaItem(index) }
    fun toggleShuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    suspend fun lyrics(id: Long): List<LyricLine> = withContext(Dispatchers.IO) {
        MusicLibrary.readLyrics(getApplication<Application>(), id)
    }

    fun importLyrics(id: Long, uri: Uri) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                MusicLibrary.importLyrics(getApplication<Application>(), id, uri)
            }
            if (ok) lyricsVersion++ else say(R.string.bad_lyrics)
        }
    }

    override fun onCleared() {
        MediaController.releaseFuture(controllerFuture)
        controller = null
    }
}
