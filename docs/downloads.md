# Downloads

Episodes are saved as local HLS so the normal player plays them offline.

## Storage

- Linux: `$XDG_DATA_HOME/anime/downloads` (default `~/.local/share/anime/downloads`).
- Android: `noBackupFilesDir/downloads`, excluded from system backup.
- One directory per episode (`<anilist id>-<season>-<episode>`) with `item.json`, playlists, segments, keys
  and subtitles. "Clear cached data" never touches it.

## Behaviour

- One episode downloads at a time, with 2-6 parallel segment requests. Segments go through the player's segment
  cache, so watching and saving the same stream fetches each segment once.
- One video variant (highest at or below the quality limit), one audio rendition and all subtitle renditions are
  kept. Streams without embedded subtitles also save the online fallback when it is enabled.
- A finished download replaces streaming for that episode, including its language choice. Delete it to stream again.
- Interrupted downloads resume. Saved segments are reused only if source, quality, segment count and keys match.
- Key files are named `.ts` because ffmpeg (and so mpv) refuses `.key` in local playlists.
- Source URLs expire, so nothing but the local files is needed or kept for playback.

## Settings

Quality limit, parallel connections, auto-download of the next 1-3 episodes, delete after watching, and on Android
unmetered networks only. Settings live in `downloads/settings.json`.

## Android

A `dataSync` foreground service holds wake and Wi-Fi locks while the queue has work. It stops while paused or
waiting for an unmetered network, and the queue resumes the next time the app is opened. Android 15 and later
limit how long such a service may run per day.
