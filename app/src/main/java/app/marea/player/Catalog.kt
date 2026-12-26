package app.marea.player

import android.net.Uri
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

sealed interface Load {
    data object Loading : Load
    data object Failed : Load
    data class Ready(val tracks: List<Track>) : Load
}

data class PlaylistCard(val id: String, val name: String, val author: String, val picture: String?, val count: Int)

data class ArtistCard(val id: String, val name: String, val picture: String?)

/** Brano di un catalogo commerciale: Korda non lo suona, lo apre in un'altra app. */
data class StoreSong(val title: String, val artist: String, val artworkUrl: String?, val link: String)

/** Catalogo online: API pubblica di Audius. Le funzioni bloccano, vanno chiamate fuori dal thread principale. */
object Catalog {
    private const val HOST = "https://api.audius.co/v1"
    private const val APP = "app_name=Korda"
    private val safeId = Regex("[A-Za-z0-9]{1,32}")

    val genres = listOf(
        "Pop", "Hip-Hop/Rap", "Electronic", "Rock", "R&B/Soul", "House", "Techno", "Lo-Fi",
        "Latin", "Ambient", "Jazz", "Metal", "Reggae", "Classical"
    )

    const val PAGE = 40

    /** Le basi "type beat" vanno in fondo, a meno che non si cerchino proprio quelle. */
    fun search(query: String, offset: Int = 0): List<Track> {
        val found = fetch("/tracks/search?query=${enc(query)}&limit=$PAGE&offset=$offset")
        return if ("beat" in query.lowercase()) found else found.sortedBy { "type beat" in it.title.lowercase() }
    }

    fun artists(query: String): List<ArtistCard> {
        val data = getJson("$HOST/users/search?query=${enc(query)}&limit=12&$APP").optJSONArray("data") ?: return emptyList()
        return List(data.length()) { data.optJSONObject(it) }.mapNotNull { u ->
            val id = u?.optString("id").orEmpty()
            if (u == null || !safeId.matches(id) || u.optInt("track_count", 1) == 0) null
            else ArtistCard(id, u.optString("name").trim(), u.optJSONObject("profile_picture")?.optString("480x480").https())
        }.distinctBy { it.id }
    }

    fun playlists(query: String): List<PlaylistCard> {
        val data = getJson("$HOST/playlists/search?query=${enc(query)}&limit=20&$APP").optJSONArray("data") ?: return emptyList()
        return List(data.length()) { data.optJSONObject(it) }.mapNotNull { p ->
            val id = p?.optString("id").orEmpty()
            if (p == null || !safeId.matches(id)) null
            else PlaylistCard(
                id, p.optString("playlist_name").trim(), p.optJSONObject("user")?.optString("name").orEmpty().trim(),
                p.optJSONObject("artwork")?.optString("480x480").https(), p.optInt("track_count")
            )
        }.distinctBy { it.id }
    }

    fun ofPlaylist(id: String): List<Track> =
        if (safeId.matches(id)) fetch("/playlists/$id/tracks?limit=100") else emptyList()

    /** Ricerca ufficiale di Apple: solo titolo, copertina e collegamento allo store. */
    fun famous(query: String, country: String): List<StoreSong> {
        val store = if (Regex("[A-Za-z]{2}").matches(country)) country else "US"
        val data = getJson("https://itunes.apple.com/search?term=${enc(query)}&media=music&entity=song&limit=20&country=$store")
            .optJSONArray("results") ?: return emptyList()
        return List(data.length()) { data.optJSONObject(it) }.mapNotNull { o ->
            val link = o?.optString("trackViewUrl").https()
            if (o == null || link == null) null
            else StoreSong(o.optString("trackName"), o.optString("artistName"), o.optString("artworkUrl100").https().large(), link)
        }.distinctBy { normalize(it.title) + "|" + normalize(it.artist) }
    }

    private fun String?.https(): String? = this?.takeIf { it.startsWith("https://") }

    fun trending(genre: String?): List<Track> = ranking(genre, "week").ifEmpty { ranking(genre, "month") }

    private fun ranking(genre: String?, time: String): List<Track> =
        fetch("/tracks/trending?limit=100&time=$time" + if (genre == null) "" else "&genre=${enc(genre)}")
            .filter { isSong(it.title, it.durationMs) }

    /** Per la Home: i brani del mese nei generi più ascoltati. */
    fun picks(): List<Track> {
        val lists = listOf("Hip-Hop/Rap", "R&B/Soul", "Pop", "Electronic").map { g -> runCatching { ranking(g, "month") } }
        if (lists.all { it.isFailure }) throw IOException("catalogo non raggiungibile")
        return interleave(lists.map { it.getOrDefault(emptyList()).take(12) }).distinctBy { it.id }
    }

    fun allTime(): List<Track> = ranking(null, "allTime").take(20)

    /** Classifica ufficiale di Apple Music per Paese: titoli e copertine, senza audio. */
    fun hits(country: String): List<StoreSong> {
        fun load(c: String): List<StoreSong> {
            val feed = getJson("https://rss.marketingtools.apple.com/api/v2/${c.lowercase()}/music/most-played/50/songs.json")
            val list = feed.optJSONObject("feed")?.optJSONArray("results") ?: return emptyList()
            return List(list.length()) { list.optJSONObject(it) }.mapNotNull { o ->
                val link = o?.optString("url").https()
                if (o == null || link == null) null
                else StoreSong(o.optString("name"), o.optString("artistName"), o.optString("artworkUrl100").https().large(), link)
            }
        }
        val local = if (Regex("[A-Za-z]{2}").matches(country)) runCatching { load(country) }.getOrDefault(emptyList()) else emptyList()
        return local.ifEmpty { load("us") }
    }

    private fun String?.large(): String? = this?.replace("/100x100bb", "/400x400bb")

    fun byArtist(id: String): List<Track> =
        if (safeId.matches(id)) fetch("/users/$id/tracks?limit=50") else emptyList()

    fun streamUri(remoteId: String): Uri = Uri.parse("$HOST/tracks/$remoteId/stream?$APP")

    private fun enc(s: String) = URLEncoder.encode(s.trim(), "UTF-8")

    private fun fetch(path: String): List<Track> {
        val data = getJson("$HOST$path&$APP").optJSONArray("data") ?: return emptyList()
        return List(data.length()) { data.optJSONObject(it) }.mapNotNull { it?.toTrack() }.distinctBy { it.id }
    }

    private fun getJson(address: String): JSONObject = JSONObject(getText(address) ?: throw IOException("HTTP 404"))

    /** Null se la pagina non esiste (404); errore negli altri casi. */
    fun getText(address: String, agent: String? = null): String? {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/json")
            if (agent != null) connection.setRequestProperty("User-Agent", agent)
            return when (val code = connection.responseCode) {
                200 -> connection.inputStream.bufferedReader().use { it.readText() }
                404 -> null
                else -> throw IOException("HTTP $code")
            }
        } finally {
            connection.disconnect()
        }
    }

    /** Scarta i brani a pagamento, privati o rimossi. */
    private fun JSONObject.toTrack(): Track? {
        val remoteId = optString("id")
        val user = optJSONObject("user") ?: return null
        val playable = optBoolean("is_streamable", true) && !optBoolean("is_stream_gated") &&
            !optBoolean("is_delete") && !optBoolean("is_unlisted") &&
            (optJSONObject("access")?.optBoolean("stream", true) ?: true)
        if (!safeId.matches(remoteId) || !playable) return null
        val art = optJSONObject("artwork")?.optString("480x480").orEmpty()
        return Track(
            id = onlineId(remoteId),
            title = optString("title").trim(),
            artist = user.optString("name").trim(),
            album = "",
            albumId = 0L,
            durationMs = optLong("duration") * 1000,
            trackNumber = 0,
            addedAt = 0L,
            remoteId = remoteId,
            remoteArtistId = user.optString("id"),
            artworkUrl = art.takeIf { it.startsWith("https://") },
            link = optString("permalink").takeIf { it.startsWith("/") }
        )
    }
}
