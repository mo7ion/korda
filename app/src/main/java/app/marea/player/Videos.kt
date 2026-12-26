package app.marea.player

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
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

    /** Chiave inserita dall'utente. */
    fun key(context: Context): String = settings(context).getString("youtubeKey", null).orEmpty()

    /** Chiave da usare: quella dell'utente, altrimenti quella predefinita dell'APK ufficiale. */
    fun activeKey(context: Context): String = key(context).ifEmpty { BuildConfig.YOUTUBE_KEY }

    /** Impronta della firma: permette a Google di accettare la chiave predefinita solo da Korda. */
    @Suppress("DEPRECATION")
    private fun fingerprint(context: Context): String = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        val signature = info.signatures?.firstOrNull() ?: return@runCatching ""
        MessageDigest.getInstance("SHA-1").digest(signature.toByteArray()).joinToString("") { "%02X".format(it) }
    }.getOrDefault("")

    fun saveKey(context: Context, key: String) {
        settings(context).edit().putString("youtubeKey", key.trim()).apply()
    }

    /** [ids] dal più adatto al meno adatto; [trouble] elenca le fonti che non hanno risposto. */
    data class Result(val ids: List<String>, val trouble: String = "")

    fun online(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return network.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Una fonte in errore non ferma le altre. */
    suspend fun find(context: Context, song: StoreSong): Result {
        val name = normalize(song.title) + "|" + normalize(song.artist)
        val saved = cache(context).getString(name, null)?.split("|")
        if (saved != null && saved.size == 2 && System.currentTimeMillis() - (saved[0].toLongOrNull() ?: 0L) < MONTH) {
            return Result(saved[1].split(","))
        }
        val key = activeKey(context)
        val sources = buildList<Pair<String, suspend () -> List<String>>> {
            if (key.isNotEmpty()) add("YouTube" to { search(context, key, song) })
            add("Wikidata" to { wikidata(song) })
            add("MusicBrainz" to { SongInfo.videoIds(song.title, song.artist) })
        }
        var refused = false
        val trouble = mutableListOf<String>()
        for ((label, source) in sources) {
            try {
                val ids = source().filter { validId.matches(it) }.distinct().take(4)
                if (ids.isNotEmpty()) {
                    cache(context).edit().putString(name, "${System.currentTimeMillis()}|${ids.joinToString(",")}").apply()
                    return Result(ids)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: KeyRefused) {
                refused = true
            } catch (e: Exception) {
                trouble += label + ": " + (e.message?.takeIf { it.startsWith("HTTP") } ?: e.javaClass.simpleName)
            }
        }
        if (refused) throw KeyRefused()
        return Result(emptyList(), trouble.joinToString(" · "))
    }

    fun forget(context: Context, song: StoreSong) {
        cache(context).edit().remove(normalize(song.title) + "|" + normalize(song.artist)).apply()
    }

    /** La chiave viaggia in un'intestazione, così non finisce negli indirizzi. */
    private fun google(context: Context, path: String, key: String): JSONObject {
        val connection = URL("https://www.googleapis.com/youtube/v3/$path").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("X-Goog-Api-Key", key)
            connection.setRequestProperty("X-Android-Package", context.packageName)
            connection.setRequestProperty("X-Android-Cert", fingerprint(context))
            return when (val code = connection.responseCode) {
                200 -> JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                400, 401, 403, 429 -> throw KeyRefused()
                else -> throw IOException("HTTP $code")
            }
        } finally {
            connection.disconnect()
        }
    }

    fun works(context: Context, key: String): Boolean = google(context, "i18nRegions?part=id", key.trim()).has("items")

    private fun search(context: Context, key: String, song: StoreSong): List<String> {
        val words = enc(song.artist + " " + cleanTitle(song.title))
        val items = google(
            context, "search?part=snippet&type=video&videoCategoryId=10&videoEmbeddable=true&maxResults=10&q=$words", key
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
