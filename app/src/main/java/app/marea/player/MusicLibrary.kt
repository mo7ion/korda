package app.marea.player

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import java.io.File

fun trackUri(id: Long): Uri =
    ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)

fun coverUri(albumId: Long): Uri =
    ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), albumId)

/** Indirizzo da cui suonare un brano: file del telefono oppure streaming. */
fun playUri(id: Long): Uri? =
    if (id > 0) trackUri(id) else Store.data.value.online[id]?.remoteId?.let { Catalog.streamUri(it) }

fun Track.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(id.toString())
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setArtworkUri(if (remoteId == null) coverUri(albumId) else artworkUrl?.let { Uri.parse(it) })
            .build()
    )
    .build()

object MusicLibrary {
    /** Legge i brani presenti sul telefono. Da chiamare fuori dal thread principale. */
    fun load(context: Context): List<Track> {
        val media = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.DATE_ADDED
        )
        val where = MediaStore.Audio.Media.IS_MUSIC + " != 0"
        val order = MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC"
        val result = mutableListOf<Track>()
        context.contentResolver.query(media, columns, where, null, order)?.use { c ->
            while (c.moveToNext()) {
                result += Track(
                    id = c.getLong(0),
                    title = c.getString(1).known(context.getString(R.string.no_title)),
                    artist = c.getString(2).known(context.getString(R.string.no_artist)),
                    album = c.getString(3).known(context.getString(R.string.no_album)),
                    albumId = c.getLong(4),
                    durationMs = c.getLong(5),
                    trackNumber = c.getInt(6),
                    addedAt = c.getLong(7)
                )
            }
        }
        return result
    }

    private fun String?.known(fallback: String): String =
        if (this.isNullOrBlank() || this == MediaStore.UNKNOWN_STRING) fallback else this

    private fun lyricsFile(context: Context, id: Long): File =
        File(File(context.filesDir, "lyrics").apply { mkdirs() }, "$id.lrc")

    fun readLyrics(context: Context, id: Long): List<LyricLine> {
        val f = lyricsFile(context, id)
        return if (f.exists()) runCatching { parseLyrics(f.readText()) }.getOrDefault(emptyList()) else emptyList()
    }

    /** Copia nell'app il file scelto. Restituisce false se è troppo grande, binario o illeggibile. */
    fun importLyrics(context: Context, id: Long, source: Uri): Boolean = runCatching {
        val max = 512 * 1024
        val bytes = context.contentResolver.openInputStream(source)?.use { input ->
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            while (buffer.size() <= max) {
                val n = input.read(chunk)
                if (n < 0) break
                buffer.write(chunk, 0, n)
            }
            buffer.toByteArray()
        } ?: return false
        if (bytes.size > max || bytes.any { it == 0.toByte() }) return false
        val text = String(bytes, Charsets.UTF_8)
        if (parseLyrics(text).isEmpty()) return false
        lyricsFile(context, id).writeText(text)
        true
    }.getOrDefault(false)
}
