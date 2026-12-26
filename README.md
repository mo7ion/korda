# Korda

**A free, open source music player for Android.** Search and stream full songs from independent artists, build playlists, and play the music already on your phone. No ads, no account, no tracking.

## Features

- **Search and stream:** find songs by title or artist, or browse trending music by genre. Popular commercial songs also show up: play them inside Korda in the YouTube or SoundCloud website, or with your own Spotify, YouTube Music or Apple Music app. Streaming is powered by the public [Audius](https://audius.co) API.
- **Chord of the moment:** a mix that changes with the time of day and learns from what you play.
- **Your collection:** favorites, playlists and queue, for both online songs and files on your phone.
- **Full player:** background playback, lock screen controls, shuffle, repeat and sleep timer.
- **Lyrics and credits:** synced lyrics appear when available, with the songwriters. You can also import your own `.lrc` file.
- **Charts:** the most played songs in your country, plus trending and all-time favorites from Audius.
- **Seven languages:** English, Italian, Spanish, French, German, Portuguese and Russian.

## Install

1. Download `Korda.apk` from the **Releases** page.
2. Open it and allow installation from this source if Android asks.

Requires Android 8.0 or later. Streaming needs an internet connection.

## Build from source

You need JDK 17, Gradle 8.9 and the Android SDK (API 35).

```
gradle :app:assembleRelease
```

Without the project's private signing key, the APK is signed with your local debug key. It works normally, but it cannot update an official release: uninstall one before installing the other.

Built with Kotlin, Jetpack Compose, Media3 and Coil.

## Privacy

Favorites, playlists and listening history stay on your phone, and may be included in your Android backup if you have it enabled. Searches go to Audius and to the Apple iTunes Search API; the title and artist of the song shown in the player go to LRCLIB (lyrics) and MusicBrainz (credits); playback requests for online songs go to Audius. Opening a popular song loads the YouTube or SoundCloud website inside the app, with their own cookies, ads and policies.

Controlling another music app is optional and needs Android's notification access. Korda uses it only for media controls and does not read or store notifications. The limits of the other app, such as ads or skips, still apply.

## Music and credits

Music, artwork and lyrics belong to their respective owners and are not covered by this project's license. Many well-known songs are not available, because Korda only uses the Audius catalog and your own files.

Korda is an independent project, not affiliated with Audius, Apple, Spotify or YouTube.

The interface uses the [Manrope](https://github.com/googlefonts/manrope) font, under the SIL Open Font License.

## Contributing

Bug reports, translations and pull requests are welcome.

## License

The source code is released under the [MIT License](LICENSE).
