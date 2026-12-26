package app.marea.player

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.Calendar
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Un ascolto: di un brano di Korda ([trackId]) oppure di un brano famoso ([famous]). */
data class Played(val at: Long, val trackId: Long? = null, val famous: StoreSong? = null) {
    val key: String get() = trackId?.toString() ?: ("web" + famous?.title + "|" + famous?.artist)
}

data class UserData(
    val favorites: List<Long> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val stats: Map<Long, PlayStat> = emptyMap(),
    val queue: List<Long> = emptyList(),
    val queueIndex: Int = 0,
    val queuePosition: Long = 0L,
    /** Schede dei brani online ascoltati o salvati. */
    val online: Map<Long, Track> = emptyMap(),
    /** Dal più recente. */
    val history: List<Played> = emptyList(),
    val searches: List<String> = emptyList()
)

/** Preferiti, playlist e ascolti, salvati solo sul telefono. Da usare sul thread principale. */
object Store {
    private val state = MutableStateFlow(UserData())
    val data: StateFlow<UserData> = state
    private val writer = Executors.newSingleThreadExecutor()
    private var file: AtomicFile? = null

    fun init(context: Context) {
        if (file != null) return
        val f = AtomicFile(File(context.applicationContext.filesDir, "marea.json"))
        file = f
        state.value = runCatching { decode(String(f.readFully(), Charsets.UTF_8)) }.getOrDefault(UserData())
            .let { d ->
                val used = (d.favorites + d.playlists.flatMap { it.trackIds } + d.stats.keys + d.queue + d.history.mapNotNull { it.trackId }).toSet()
                d.copy(online = d.online.filterKeys { it in used })
            }
    }

    private fun update(change: (UserData) -> UserData) {
        val next = change(state.value)
        state.value = next
        val target = file ?: return
        writer.execute {
            runCatching {
                val out = target.startWrite()
                try {
                    out.write(encode(next).toByteArray(Charsets.UTF_8))
                    target.finishWrite(out)
                } catch (e: Exception) {
                    target.failWrite(out)
                }
            }
        }
    }

    /** Da chiamare prima di ascoltare o salvare brani online. */
    fun remember(tracks: List<Track>) {
        val fresh = tracks.filter { it.remoteId != null && state.value.online[it.id] != it }
        if (fresh.isNotEmpty()) update { d -> d.copy(online = d.online + fresh.associateBy { it.id }) }
    }

    fun toggleFavorite(id: Long) = update { d ->
        d.copy(favorites = if (id in d.favorites) d.favorites - id else listOf(id) + d.favorites)
    }

    fun createPlaylist(name: String, tracks: List<Long> = emptyList()) = update { d ->
        d.copy(playlists = listOf(Playlist(System.currentTimeMillis(), name, tracks)) + d.playlists)
    }

    fun deletePlaylist(id: Long) = update { d ->
        d.copy(playlists = d.playlists.filter { it.id != id })
    }

    fun addToPlaylist(playlistId: Long, trackId: Long) = editPlaylist(playlistId) {
        if (trackId in it.trackIds) it else it.copy(trackIds = it.trackIds + trackId)
    }

    fun removeFromPlaylist(playlistId: Long, trackId: Long) = editPlaylist(playlistId) {
        it.copy(trackIds = it.trackIds - trackId)
    }

    private fun editPlaylist(id: Long, change: (Playlist) -> Playlist) = update { d ->
        d.copy(playlists = d.playlists.map { if (it.id == id) change(it) else it })
    }

    fun recordPlay(id: Long) = update { d ->
        val moment = Moment.of(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)).ordinal
        val old = d.stats[id] ?: PlayStat(0, 0L, List(Moment.entries.size) { 0 })
        val byMoment = old.byMoment.mapIndexed { i, n -> if (i == moment) n + 1 else n }
        val now = System.currentTimeMillis()
        d.copy(
            stats = d.stats + (id to PlayStat(old.count + 1, now, byMoment)),
            history = d.history.add(Played(now, trackId = id))
        )
    }

    fun recordFamous(song: StoreSong) = update { d ->
        d.copy(history = d.history.add(Played(System.currentTimeMillis(), famous = song)))
    }

    private fun List<Played>.add(item: Played) = toTop(item, 300) { a, b -> a.key == b.key }

    /** Cancella anche i conteggi da cui nascono i mix. Preferiti e playlist restano. */
    fun clearHistory() = update { it.copy(history = emptyList(), stats = emptyMap()) }

    fun saveSearch(text: String) {
        val term = text.trim().take(80)
        if (term.isNotEmpty()) update { d ->
            d.copy(searches = d.searches.toTop(term, 12) { a, b -> normalize(a) == normalize(b) })
        }
    }

    fun removeSearch(text: String) = update { it.copy(searches = it.searches - text) }

    fun saveQueue(ids: List<Long>, index: Int, position: Long) = update {
        it.copy(queue = ids, queueIndex = index, queuePosition = position)
    }

    private fun encode(d: UserData): String {
        val playlists = JSONArray()
        d.playlists.forEach {
            playlists.put(JSONObject().put("id", it.id).put("name", it.name).put("tracks", JSONArray(it.trackIds)))
        }
        val stats = JSONArray()
        d.stats.forEach { (id, s) ->
            stats.put(
                JSONObject().put("id", id).put("count", s.count).put("last", s.lastPlayed)
                    .put("moments", JSONArray(s.byMoment))
            )
        }
        val online = JSONArray()
        d.online.values.forEach {
            online.put(
                JSONObject().put("remote", it.remoteId).put("title", it.title).put("artist", it.artist)
                    .put("artistId", it.remoteArtistId).put("ms", it.durationMs)
                    .put("art", it.artworkUrl).put("link", it.link)
            )
        }
        val history = JSONArray()
        d.history.forEach { h ->
            val entry = JSONObject().put("at", h.at)
            if (h.trackId != null) entry.put("id", h.trackId)
            h.famous?.let {
                entry.put("title", it.title).put("artist", it.artist).put("art", it.artworkUrl).put("link", it.link)
            }
            history.put(entry)
        }
        return JSONObject()
            .put("history", history)
            .put("searches", JSONArray(d.searches))
            .put("online", online)
            .put("favorites", JSONArray(d.favorites))
            .put("playlists", playlists)
            .put("stats", stats)
            .put("queue", JSONArray(d.queue))
            .put("queueIndex", d.queueIndex)
            .put("queuePosition", d.queuePosition)
            .toString()
    }

    private fun decode(text: String): UserData {
        val o = JSONObject(text)
        return UserData(
            favorites = o.optJSONArray("favorites").longs(),
            playlists = o.optJSONArray("playlists").objects().map {
                Playlist(it.getLong("id"), it.getString("name"), it.optJSONArray("tracks").longs())
            },
            stats = o.optJSONArray("stats").objects().associate { s ->
                val saved = s.optJSONArray("moments").longs().map { it.toInt() }
                s.getLong("id") to PlayStat(
                    s.optInt("count"), s.optLong("last"),
                    List(Moment.entries.size) { saved.getOrElse(it) { 0 } }
                )
            },
            queue = o.optJSONArray("queue").longs(),
            queueIndex = o.optInt("queueIndex"),
            queuePosition = o.optLong("queuePosition"),
            online = o.optJSONArray("online").objects().map {
                val remote = it.getString("remote")
                Track(
                    onlineId(remote), it.optString("title"), it.optString("artist"), "", 0L, it.optLong("ms"), 0, 0L,
                    remote, it.text("artistId"), it.text("art"), it.text("link")
                )
            }.associateBy { it.id },
            history = if (o.has("history")) {
                o.optJSONArray("history").objects().map { h ->
                    if (h.has("id")) Played(h.optLong("at"), trackId = h.getLong("id"))
                    else Played(
                        h.optLong("at"),
                        famous = StoreSong(h.optString("title"), h.optString("artist"), h.text("art"), h.optString("link"))
                    )
                }
            } else {
                // Prima versione con la cronologia: si parte dagli ascolti già registrati.
                o.optJSONArray("stats").objects().map { Played(it.optLong("last"), trackId = it.getLong("id")) }
                    .sortedByDescending { it.at }.take(300)
            },
            searches = o.optJSONArray("searches").let { a -> if (a == null) emptyList() else List(a.length()) { a.getString(it) } }
        )
    }

    private fun JSONObject.text(key: String): String? = optString(key).ifEmpty { null }

    private fun JSONArray?.longs(): List<Long> =
        if (this == null) emptyList() else List(length()) { getLong(it) }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else List(length()) { getJSONObject(it) }
}
