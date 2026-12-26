# UI

One Compose UI in `ui/src` is compiled into both the Android and the desktop app.

## Layout

- `App.kt` owns navigation: four sections (Home, Search, Downloads, Settings), the series detail on top of a
  section, and the player on top of everything.
- `LocalWide` is true from 760 dp. Wide windows get a navigation rail, poster and episode grids, a filter side
  panel and two-pane settings. Narrow ones get a bottom bar, list rows, a full-screen filter sheet and one settings
  page at a time.
- `gutter()` gives the side padding and caps content width on very large windows.

## Design rules

- `Theme.kt` is the only place for colors, shapes and type. The palette is black, white and neutral greys. `Danger`
  is reserved for errors, exclusions and destructive actions. The fox mask logo is the one other use of color.
- White fill means primary action or current selection. Secondary actions use the raised grey.
- Buttons, chips, menus, dialogs, empty states and progress live in `Components.kt`; icons in `Icons.kt`. Icon
  buttons take a label, which screen readers use.
- `pressable` handles click, long press and the focus ring. The ring appears only after Tab is used, not on mouse
  clicks. On a TV it is always on; see [tv.md](tv.md).
- Settings go through `Preferences`, which updates the UI and the platform store together.

## Playback

Click or tap the video to show playback controls. Use the play/pause button to change playback state.
Double-tap either side of the video to seek.

The CC menu selects a subtitle language or a specific track. The player reads both HLS subtitle tracks
and standalone subtitle files. Standalone ASS subtitles render as plain text with their original cue timing.

## Font

Inter (SIL Open Font License, `ui/Inter-LICENSE.txt`) ships in `ui/res/font`. Android reads it as a resource, desktop
from the classpath.
