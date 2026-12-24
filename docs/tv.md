# TV

`Deps.tv` is true on Android TV and Fire TV. `LocalTv` exposes it to the UI, and `Focus.kt` holds the remote handling.

## Focus

- Exactly one item is highlighted: the one the remote is on. The current section or settings page is only marked by
  brighter text while focus is elsewhere.
- The sidebar and the content are separate zones (`focusZone`). Only Left leaves the content, only Right leaves the
  sidebar. Up and Down never cross over.
- `Shell` moves focus into the content whenever the screen changes or the focused item disappears. Without that,
  Compose falls back to the first item in the window, which is the sidebar.
- `remembersFocus(key)` marks items to return to. Each screen has its own `FocusMemory`, and its scroll position is
  kept by a `SaveableStateHolder`, so closing the player or a series returns to the same card.
- Buttons nested in a card are unreachable with a remote. Holding OK (or the menu key) opens `OptionsDialog` instead.
- Text fields open the keyboard on OK, not on focus.
- Series pages put episodes before characters and leave out links that open a browser.

## Player

Hidden controls: OK pauses, Left and Right skip, Up and Down show the controls. Visible controls: arrows move, Left and
Right skip on the seek bar, Back hides them. Repeated skips add up and are sent as one seek.

## Disney+ button

While Disney+ is not installed, the button opens its page in the Amazon Appstore. Fire OS handles the key before
accessibility key filters, so an app never sees it. `RemoteButtonService` is an accessibility service that only gets
events from the Appstore. When the page title is "Disney+", it closes the page and opens the app. Opening that page any
other way does the same. Fire OS has no menu for it, so it is turned on
over adb after the app has run once:

```
adb shell settings put secure enabled_accessibility_services dev.anime.app/dev.anime.app.RemoteButtonService
adb shell settings put secure accessibility_enabled 1
```

On a fresh install, reboot the stick or install the APK again before running these. Fire OS does not notice the service
until then. The first command replaces the list of enabled services; include existing ones separated by `:`.

## Old Android versions

Fire OS 7 and 8 are Android 9 and 11, but `core` is compiled against a full JDK. Core library desugaring supplies newer
Java calls such as `URLEncoder.encode(String, Charset)`, which Android only has since 13.
