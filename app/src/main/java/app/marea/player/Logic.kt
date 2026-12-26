package app.marea.player

import java.text.Normalizer
import kotlin.random.Random

/** Logica pura, senza dipendenze da Android. */
data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val durationMs: Long,
    val trackNumber: Int,
    val addedAt: Long,
    // Solo per i brani online.
    val remoteId: String? = null,
    val remoteArtistId: String? = null,
    val artworkUrl: String? = null,
    val link: String? = null
)

/** Numero stabile e negativo per un brano online: quelli del telefono sono sempre positivi. */
fun onlineId(remoteId: String): Long {
    var h = -3750763034362895579L
    remoteId.forEach { h = (h xor it.code.toLong()) * 1099511628211L }
    return -(h ushr 2) - 2
}

data class Playlist(val id: Long, val name: String, val trackIds: List<Long>)

/** [byMoment] conta gli ascolti per ciascun [Moment], nello stesso ordine. */
data class PlayStat(val count: Int, val lastPlayed: Long, val byMoment: List<Int>)

data class LyricLine(val timeMs: Long?, val text: String)

enum class Moment {
    MORNING, AFTERNOON, EVENING, NIGHT;

    companion object {
        fun of(hour: Int): Moment = when (hour) {
            in 5..11 -> MORNING
            in 12..17 -> AFTERNOON
            in 18..22 -> EVENING
            else -> NIGHT
        }
    }
}

private val marks = Regex("\\p{Mn}+")

fun normalize(text: String): String =
    marks.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "").replace('’', '\'').lowercase().trim()

/** Ogni parola cercata deve comparire in titolo, artista o album; prima i titoli che iniziano così. */
fun searchTracks(tracks: List<Track>, query: String): List<Track> {
    val q = normalize(query)
    if (q.isEmpty()) return emptyList()
    val words = q.split(Regex("\\s+"))
    return tracks.mapNotNull { t ->
        val title = normalize(t.title)
        val all = title + " " + normalize(t.artist) + " " + normalize(t.album)
        if (words.all { it in all }) {
            val rank = when {
                title.startsWith(q) -> 0
                q in title -> 1
                else -> 2
            }
            rank to t
        } else null
    }.sortedBy { it.first }.map { it.second }
}

/** I brani più ascoltati in questo momento della giornata, completati con altri a caso. */
fun tideMix(
    tracks: List<Track>,
    stats: Map<Long, PlayStat>,
    moment: Moment,
    size: Int = 40,
    random: Random = Random.Default
): List<Track> {
    fun plays(t: Track) = stats[t.id]?.byMoment?.getOrNull(moment.ordinal) ?: 0
    val known = tracks.filter { plays(it) > 0 }.sortedByDescending { plays(it) }.take(size / 2)
    val chosen = known.map { it.id }.toSet()
    val fresh = tracks.filter { it.id !in chosen }.shuffled(random).take(size - known.size)
    return (known + fresh).shuffled(random)
}

private val stamp = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
private val tag = Regex("^\\[[a-zA-Z#]+:.*]$")
private val offsetTag = Regex("^\\[offset:\\s*([+-]?\\d+)\\s*]$", RegexOption.IGNORE_CASE)

/** Legge un file .lrc; se non ci sono tempi restituisce il testo semplice. */
fun parseLyrics(source: String): List<LyricLine> {
    val timed = mutableListOf<LyricLine>()
    val plain = mutableListOf<LyricLine>()
    var offset = 0L
    source.removePrefix("\uFEFF").lineSequence().map { it.trim() }.forEach { line ->
        val shift = offsetTag.find(line)
        val stamps = stamp.findAll(line).toList()
        when {
            shift != null -> offset = shift.groupValues[1].toLongOrNull() ?: 0L
            stamps.isNotEmpty() -> {
                val text = stamp.replace(line, "").trim()
                stamps.forEach { m ->
                    val (min, sec, frac) = m.destructured
                    val ms = if (frac.isEmpty()) 0L else frac.padEnd(3, '0').toLong()
                    timed += LyricLine(min.toLong() * 60_000 + sec.toLong() * 1000 + ms, text)
                }
            }
            tag.matches(line) -> Unit
            else -> plain += LyricLine(null, line)
        }
    }
    if (timed.isEmpty()) return plain.dropWhile { it.text.isEmpty() }.dropLastWhile { it.text.isEmpty() }
    return timed.map { it.copy(timeMs = ((it.timeMs ?: 0L) - offset).coerceAtLeast(0L)) }
        .sortedBy { it.timeMs }
}

fun activeLine(lines: List<LyricLine>, positionMs: Long): Int =
    lines.indexOfLast { it.timeMs != null && it.timeMs <= positionMs }

fun formatTime(ms: Long): String {
    val s = ms.coerceAtLeast(0L) / 1000
    val h = s / 3600
    val m = s % 3600 / 60
    val sec = (s % 60).toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$sec" else "$m:$sec"
}

private val extras = Regex(
    "\\s*[(\\[](feat|ft|with|prod|official|lyric|audio|video|visuali[sz]er|explicit|clean|remaster)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE
)
private val editions = Regex(
    "\\s+-\\s+([0-9]{4} )?(remaster|live|radio edit|single version|album version|bonus|mono|stereo|feat|from ).*$", RegexOption.IGNORE_CASE
)

fun cleanTitle(title: String): String =
    title.replace(extras, "").replace(editions, "").trim().ifEmpty { title.trim() }

/** Alcune app aggiungono altro dopo l'artista ("Nome • Consigliato"). */
fun cleanArtist(artist: String): String = artist.substringBefore(" • ").trim()

/** Possibili coppie artista e titolo: chi carica un brano spesso scrive "Artista - Titolo". */
fun songNames(title: String, artist: String): List<Pair<String, String>> {
    val name = cleanTitle(title)
    val who = cleanArtist(artist)
    val first = who.split(", ", " & ", " feat. ", " ft. ").first().trim()
    val inside = name.split(" - ", limit = 2).map { it.trim() }
    val split = if (inside.size == 2 && inside.all { it.isNotEmpty() }) listOf(inside[0] to inside[1]) else emptyList()
    return (split + listOf(who to name, first to name)).filter { it.first.isNotEmpty() && it.second.isNotEmpty() }.distinct()
}

fun sameSong(title: String, artist: String, wantedTitle: String, wantedArtist: String): Boolean {
    val a = normalize(artist)
    val b = normalize(wantedArtist)
    return normalize(cleanTitle(title)) == normalize(wantedTitle) && a.isNotEmpty() && (a in b || b in a)
}

private val notSongs = Regex(
    "\\b(mix|mixtape|megamix|dj set|live set|podcast|showcase|episode|radio show|type beat|sample pack|preview|snippet)\\b|\\bvol\\.? ?[0-9]",
    RegexOption.IGNORE_CASE
)

/** Fuori dalle classifiche set, podcast, anteprime e basi. "Original Mix" e simili sono brani veri. */
fun isSong(title: String, durationMs: Long): Boolean {
    val plain = title.replace(Regex("(original|extended|club|radio) mix", RegexOption.IGNORE_CASE), "")
    return durationMs in 90_000..420_000 && !notSongs.containsMatchIn(plain)
}

/** Un brano per genere a turno, così nessuno stile occupa tutta la classifica. */
fun <T> interleave(lists: List<List<T>>): List<T> =
    (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }

private val versions = listOf(
    "cover", "karaoke", "reaction", "sped up", "slowed", "reverb", "nightcore", "8d", "instrumental", "tutorial",
    "remix", "live", "mashup", "1 hour", "loop", "bass boosted", "type beat", "lyrics"
)

/** Quanto un video corrisponde al brano: più basso è meglio, null se è un'altra cosa. */
fun videoRank(videoTitle: String, channel: String, title: String, artist: String): Int? {
    val found = normalize(videoTitle.replace("&#39;", "'").replace("&quot;", "\"").replace("&amp;", "&"))
    val wanted = normalize(cleanTitle(title))
    val who = normalize(songNames(title, artist).lastOrNull()?.first ?: return null)
    if (wanted !in found) return null
    val by = normalize(channel)
    val official = who.replace(" ", "") in by.replace(" ", "")
    if (!official && who !in found) return null
    val full = normalize("$title $artist")
    val altered = versions.any { Regex("\\b" + Regex.escape(it) + "\\b").let { r -> r.containsMatchIn(found) && !r.containsMatchIn(full) } }
    // I canali "Topic" contengono l'audio dell'album: anche i testi a tempo coincidono.
    val rank = (if (official) (if (by.endsWith("- topic")) 0 else 1) else 5) + if (altered) 10 else 0
    return rank.takeIf { it < 15 }
}

/** Porta [item] in cima togliendo il doppione, senza superare [limit]. */
fun <T> List<T>.toTop(item: T, limit: Int, same: (T, T) -> Boolean): List<T> =
    (listOf(item) + filterNot { same(it, item) }).take(limit)
