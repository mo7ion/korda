package app.marea.player

import android.content.Context
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/** Google ha rifiutato la chiave oppure il limite giornaliero è finito. */
class KeyRefused : IOException()

/**
 * Trova il video di un brano. Con la chiave dell'utente usa la ricerca ufficiale di YouTube,
 * altrimenti i collegamenti pubblicati da Wikidata e MusicBrainz.
 */
object Videos {
    private const val MONTH = 30L * 24 * 60 * 60 * 1000
    private val validId = Regex("[A-Za-z0-9_-]{11}")

    private fun settings(context: Context) = context.getSharedPreferences("korda", Context.MODE_PRIVATE)
    private fun cache(context: Context) = context.getSharedPreferences("videos", Context.MODE_PRIVATE)
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun key(context: Context): String = settings(context).getString("youtubeKey", null).orEmpty()

    fun saveKey(context: Context, key: String) {
        settings(context).edit().putString("youtubeKey", key.trim()).apply()
    }

    /** Identificativi dal più adatto al meno adatto; lista vuota se non si trova nulla. */
    suspend fun find(context: Context, song: StoreSong): List<String> {
        val name = normalize(song.title) + "|" + normalize(song.artist)
        cache(context).getString(name, null)?.split("|")?.let { (time, ids) ->
            if (System.currentTimeMillis() - (time.toLongOrNull() ?: 0L) < MONTH) return ids.split(",")
        }
        val key = key(context)
        var refused = false
        var offline: IOException? = null
        val sources = listOf<suspend () -> List<String>>(
            { if (key.isEmpty()) emptyList() else search(key, song) },
            { wikidata(song) },
            { SongInfo.videoIds(song.title, song.artist) }
        )
        for (source in sources) {
            try {
                val ids = source().filter { validId.matches(it) }.distinct().take(4)
                if (ids.isNotEmpty()) {
                    cache(context).edit().putString(name, "${System.currentTimeMillis()}|${ids.joinToString(",")}").apply()
                    return ids
                }
            } catch (e: KeyRefused) {
                refused = true
            } catch (e: IOException) {
                offline = e
            }
        }
        if (refused) throw KeyRefused()
        offline?.let { throw it }
        return emptyList()
    }

    fun forget(context: Context, song: StoreSong) {
        cache(context).edit().remove(normalize(song.title) + "|" + normalize(song.artist)).apply()
    }

    /** La chiave viaggia in un'intestazione, così non finisce negli indirizzi. */
    private fun google(path: String, key: String): JSONObject {
        val connection = URL("https://www.googleapis.com/youtube/v3/$path").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("X-Goog-Api-Key", key)
            return when (val code = connection.responseCode) {
                200 -> JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                400, 401, 403, 429 -> throw KeyRefused()
                else -> throw IOException("HTTP $code")
            }
        } finally {
            connection.disconnect()
        }
    }

    fun works(key: String): Boolean = google("i18nRegions?part=id", key.trim()).has("items")

    private fun search(key: String, song: StoreSong): List<String> {
        val words = enc(song.artist + " " + cleanTitle(song.title))
        val items = google(
            "search?part=snippet&type=video&videoCategoryId=10&videoEmbeddable=true&maxResults=10&q=$words", key
        ).optJSONArray("items").objects()
        return items.mapNotNull { item ->
            val snippet = item.optJSONObject("snippet") ?: return@mapNotNull null
            val rank = videoRank(snippet.optString("title"), snippet.optString("channelTitle"), song.title, song.artist)
            if (rank == null) null else rank to item.optJSONObject("id")?.optString("videoId").orEmpty()
        }.sortedBy { it.first }.map { it.second }
    }

    private fun wikidata(song: StoreSong): List<String> {
        val api = "https://www.wikidata.org/w/api.php?format=json&action="
        val who = songNames(song.title, song.artist).lastOrNull()?.first ?: return emptyList()
        val words = enc("${cleanTitle(song.title)} $who haswbstatement:P1651")
        val hits = Catalog.getText(api + "query&list=search&srlimit=8&srsearch=$words", SongInfo.AGENT) ?: return emptyList()
        val ids = JSONObject(hits).optJSONObject("query")?.optJSONArray("search").objects().map { it.optString("title") }
        if (ids.isEmpty()) return emptyList()
        val list = enc(ids.joinToString("|"))
        val text = Catalog.getText(
            api + "wbgetentities&props=${enc("claims|labels|descriptions")}&languages=en&ids=$list", SongInfo.AGENT
        ) ?: return emptyList()
        val entities = JSONObject(text).optJSONObject("entities") ?: return emptyList()
        return ids.mapNotNull { entities.optJSONObject(it) }.filter { e ->
            fun english(field: String) = e.optJSONObject(field)?.optJSONObject("en")?.optString("value").orEmpty()
            normalize(cleanTitle(english("labels"))) == normalize(cleanTitle(song.title)) &&
                normalize(who) in normalize(english("descriptions"))
        }.flatMap { e ->
            e.optJSONObject("claims")?.optJSONArray("P1651").objects().mapNotNull {
                it.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optString("value")
            }
        }
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else List(length()) { optJSONObject(it) }.filterNotNull()
}
