package app.marea.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import java.io.IOException
import java.net.URLEncoder
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

data class Credits(val writers: List<String> = emptyList(), val producers: List<String> = emptyList()) {
    val isEmpty get() = writers.isEmpty() && producers.isEmpty()
}

data class InfoState(
    val loading: Boolean = true,
    val lines: List<LyricLine> = emptyList(),
    val online: Boolean = false,
    val credits: Credits = Credits()
)

/** Testi da LRCLIB e autori da MusicBrainz. Restano solo in memoria: Korda non ne salva copie. */
object SongInfo {
    const val AGENT = "Korda/3.8 (https://github.com/mo7ion/korda)"
    private val lyricsCache = LinkedHashMap<String, List<LyricLine>>()
    private val creditsCache = LinkedHashMap<String, Credits>()
    private val oneAtATime = Mutex()
    private var lastRequest = 0L

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun <T> LinkedHashMap<String, T>.keep(key: String, value: T): T = synchronized(this) {
        put(key, value)
        if (size > 60) remove(keys.first())
        value
    }

    /** Lista vuota se il testo non esiste; errore se manca la rete. */
    fun lyrics(title: String, artist: String, durationMs: Long): List<LyricLine> {
        val key = "$title|$artist"
        synchronized(lyricsCache) { lyricsCache[key] }?.let { return it }
        for ((who, what) in songNames(title, artist)) {
            val base = "https://lrclib.net/api/"
            val names = "track_name=${enc(what)}&artist_name=${enc(who)}"
            val seconds = durationMs / 1000
            val exact = Catalog.getText(base + "get?$names" + if (seconds > 0) "&duration=$seconds" else "", AGENT)
            val found = exact?.let { read(JSONObject(it), durationMs) }.orEmpty().ifEmpty {
                val list = Catalog.getText(base + "search?$names", AGENT)?.let { JSONArray(it) } ?: JSONArray()
                List(list.length()) { list.getJSONObject(it) }
                    .filter { sameSong(it.optString("trackName"), it.optString("artistName"), what, who) }
                    .sortedBy { if (seconds > 0) abs(it.optDouble("duration", 0.0) - seconds) else 0.0 }
                    .firstNotNullOfOrNull { o -> read(o, durationMs).ifEmpty { null } }.orEmpty()
            }
            if (found.isNotEmpty()) return lyricsCache.keep(key, found)
        }
        return lyricsCache.keep(key, emptyList())
    }

    private fun JSONObject.text(name: String) = if (isNull(name)) "" else optString(name)

    /** I tempi valgono solo se la durata coincide: altrimenti si mostra il testo fermo. */
    private fun read(o: JSONObject, durationMs: Long): List<LyricLine> {
        val synced = parseLyrics(o.text("syncedLyrics"))
        val fits = durationMs <= 0 || abs(o.optDouble("duration", 0.0) * 1000 - durationMs) <= 4_000
        if (synced.any { it.timeMs != null } && fits) return synced
        return parseLyrics(o.text("plainLyrics")).ifEmpty { synced.map { it.copy(timeMs = null) } }
    }

    private val answers = LinkedHashMap<String, String>()

    /** MusicBrainz accetta al massimo una richiesta al secondo e, se affollato, chiede di riprovare. */
    private suspend fun ask(path: String): JSONObject = oneAtATime.withLock {
        synchronized(answers) { answers[path] }?.let { return@withLock JSONObject(it) }
        var attempt = 0
        while (true) {
            delay((1_100 - (System.currentTimeMillis() - lastRequest)).coerceIn(0, 1_100))
            lastRequest = System.currentTimeMillis()
            try {
                val text = Catalog.getText("https://musicbrainz.org/ws/2/$path&fmt=json", AGENT) ?: "{}"
                return@withLock JSONObject(answers.keep(path, text))
            } catch (e: IOException) {
                attempt++
                if (attempt >= 4) throw e
                delay(attempt * 1_500L)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        JSONObject()
    }

    suspend fun credits(title: String, artist: String): Credits {
        val key = "$title|$artist"
        synchronized(creditsCache) { creditsCache[key] }?.let { return it }
        for ((who, what) in songNames(title, artist)) {
            fun quote(s: String) = "\"" + s.replace("\\", " ").replace("\"", " ") + "\""
            val query = enc("recording:${quote(what)} AND artist:${quote(who)}")
            val recordings = ask("recording?query=$query&limit=8").optJSONArray("recordings").objects()
                .filter { it.optInt("score") >= 80 && normalize(what) in normalize(it.optString("title")) }
            for (r in recordings.take(3)) {
                val relations = ask("recording/${r.getString("id")}?inc=work-rels+work-level-rels+artist-rels+url-rels")
                    .optJSONArray("relations").objects()
                val works = relations.mapNotNull { it.optJSONObject("work") }.flatMap { it.optJSONArray("relations").objects() }
                val credits = Credits(
                    names(works, setOf("writer", "composer", "lyricist")), names(relations, setOf("producer"))
                )
                if (credits.writers.isNotEmpty()) return creditsCache.keep(key, credits)
            }
        }
        return creditsCache.keep(key, Credits())
    }

    /** Video indicati da MusicBrainz per il brano. */
    suspend fun videoIds(title: String, artist: String): List<String> {
        val (who, what) = songNames(title, artist).lastOrNull() ?: return emptyList()
        fun quote(s: String) = "\"" + s.replace("\\", " ").replace("\"", " ") + "\""
        val recordings = ask("recording?query=${enc("recording:${quote(what)} AND artist:${quote(who)}")}&limit=8")
            .optJSONArray("recordings").objects()
            .filter { it.optInt("score") >= 90 && normalize(cleanTitle(it.optString("title"))) == normalize(what) }
        for (r in recordings.take(3)) {
            val ids = ask("recording/${r.getString("id")}?inc=work-rels+work-level-rels+artist-rels+url-rels").optJSONArray("relations").objects()
                .mapNotNull { it.optJSONObject("url")?.optString("resource") }
                .filter { "youtube.com/" in it || "youtu.be/" in it }
                .mapNotNull { videoLink.find(it)?.groupValues?.get(1) }
            if (ids.isNotEmpty()) return ids
        }
        return emptyList()
    }

    private val videoLink = Regex("(?:[?&]v=|youtu\\.be/)([A-Za-z0-9_-]{11})")

    private fun names(relations: List<JSONObject>, types: Set<String>) = relations
        .filter { it.optString("type") in types }
        .mapNotNull { it.optJSONObject("artist")?.optString("name")?.takeIf(String::isNotBlank) }.distinct()

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else List(length()) { optJSONObject(it) }.filterNotNull()

}

/** Testo e autori del brano in riproduzione; un file .lrc scelto dall'utente ha la precedenza. */
@Composable
fun rememberSongInfo(
    vm: MareaViewModel, playing: Playing, trackId: Long?, durationMs: Long, awaitDuration: Boolean = false
): InfoState {
    val duration by rememberUpdatedState(durationMs)
    val unknown = tr(R.string.no_artist)
    val state by produceState(InfoState(), playing.key, vm.lyricsVersion) {
        value = InfoState()
        val own = if (trackId != null) vm.lyrics(trackId) else emptyList()
        if (own.isNotEmpty()) value = InfoState(loading = false, lines = own)
        if (playing.artist.isBlank() || playing.artist == unknown) {
            value = value.copy(loading = false)
            return@produceState
        }
        delay(500) // chi salta da un brano all'altro non genera richieste inutili
        launch {
            val credits = vm.credits(playing.title, playing.artist)
            value = value.copy(credits = credits)
        }
        // La durata di un video si conosce solo quando parte, e serve per capire se il testo va a tempo.
        if (awaitDuration) withTimeoutOrNull(20_000) { snapshotFlow { duration }.first { it > 0 } }
        if (own.isEmpty()) {
            val lines = vm.onlineLyrics(playing.title, playing.artist, duration)
            value = value.copy(loading = false, lines = lines, online = lines.isNotEmpty())
        }
    }
    return state
}
