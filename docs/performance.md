# Performance

## Starting playback

- `PlaybackService.stream` emits sources as providers answer. The player starts on the first one in the preferred
  language and accepts another language after 5 seconds.
- Every source is checked first with `HlsProxy.playable`: playlist, then the status of the first segment. Fast
  providers are often dead (403 on segments), and ffmpeg skips failing segments without reporting an error, so an
  unchecked source would show a spinner forever. A check that takes over 5 seconds counts as playable.
- A stream that has not started after 12 seconds is dropped if another source is left.
- Resolution is shared per episode, so the prewarm from the detail page carries over into the player.
- Desktop hands mpv a master playlist with a single variant (`singleVariant`), because ffmpeg opens every variant
  before the first frame. Changing quality reloads with another variant.
- The proxy fetches the next two segments ahead of the player.

## Rendering

- Desktop frames are rendered at most at the video's own size and scaled up while drawing.
- Playback position, download progress and pointer movement must not recompose the whole player or shell. Read them
  through `derivedStateOf` or a mapped, distinct flow.

## Builds

- Android ships `assembleRelease`: Compose is several times slower in debug builds. It is signed with the debug key so
  installed copies still update in place. R8 shrinks and optimises but does not rename (`app/proguard-rules.pro`).
- `ci/cds.sh` adds a class data archive (`lib/app/anime.jsa`) to the desktop bundle, which shortens JVM startup. It
  runs the app under `xvfb-run` to record the classes. Without the archive the app still runs, only slower to start.
