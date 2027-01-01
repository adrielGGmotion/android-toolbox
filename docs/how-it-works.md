# How it works

## The way out

**Volume Up, Up, Down, Up** turns everything off. The app shows it before the first switch, with a round of practice.

- With Shizuku a small script listens outside the app (`assets/keys.sh`), so it works over any app and when this one is stuck. It runs only while something is on, and sleeps until a volume button is pressed.
- If the app doesn't answer in 5 seconds, the script stops it, puts the old settings back alone and opens the app again with the outlet off.
- Without Shizuku it works inside the app, and while a filter or overlay is on as long as the volume isn't at its end.
- It can't help when the whole phone is frozen, or after a restart until Shizuku starts.

## Going back

- Every changed setting is remembered with its old value. See **Settings**, "What I changed".
- The switch on the outlet turns all tools off and puts all of it back, but leaves them plugged in. Press it again and the same tools come back.
- Tap a plug to turn off that tool alone. It hangs there until you tap it again. Pull it down to remove it, or hold it to open the tool.
- **Unplug everything** does the same and also empties the outlet. Hold the switch, or find it in Settings.
- Resolution, Display size and Shrink ask if you can still read the screen. With no answer in 12 seconds they go back alone, even if the app dies.
- Unplug everything before you uninstall the app. Android won't put changed settings back by itself.
- App remover deletes the data of an app. It can bring the app back, but empty.

## App lock

It puts a screen with Android's own lock prompt on top of the app. The locked app is never closed, and leaving without unlocking always goes home. The main switch, modes, rules and the way out can't turn it off, and pulling its plug asks for the lock first.

It stops curious people, not someone who knows Android: force stopping or removing this app ends it, and it needs Shizuku to run. The app can show for a blink, and notifications, recent apps and split screen aren't covered.

## Screen filters

Android lets the shell user act as "organizer" of a display area, and gives it the surface that holds the whole screen. Through Shizuku the app recolors that surface, so the status bar and the keyboard change too. When the process ends, Android makes a new surface and the screen is normal again. The code is in `ScreenEngine.kt`.

Filters change the real colors, in one of these ways, best first. **Filter check** in the app shows which ones a phone allows, and makes a report with nothing personal in it.

1. On a live copy of the screen (`IWindowManager.mirrorDisplay`). Android can leave the copy out of screenshots, so it goes first. If a phone gives no copy of the whole display, the copy is made from the area below (`SurfaceControl.mirrorSurface`).
2. On the surface that holds the whole screen (`DisplayAreaOrganizer`). It costs less, but it shows in screenshots. It goes first when "Keep filters out of screenshots" is off.
3. In the screen driver, only with root.

Pixel dots, textures, grid lines and the like are layers of their own, and stay out of screenshots too.

A fingerprint reader under the screen sees the finger by the light of the screen, so a filter can blind it. On the lock screen, and while an app asks for a finger, a second live copy without colors shows through a round window right there (`Finger.kt`). Android's log says when an app asks.

Without Shizuku, Red lamp, Extra dim, Color lens and Pixel dots use a normal overlay. Android limits how strong an overlay may be, so touches still pass.

## Where things are

| File | What it does |
| --- | --- |
| `Toolbox.kt` | The list of all tools, and the group and heading each one stands under |
| `MainActivity.kt`, `Nav.kt` | The main screen and its navigation bar |
| `HomePage.kt`, `ToolsPage.kt`, `SettingsPage.kt` | The three places in it |
| `ToolTile.kt` | One tool in a grid |
| `Plugs.kt` | What each switch does |
| `ScreenEngine.kt`, `ShellService.kt` | Run as the shell user, inside Shizuku |
| `Held.kt` | Filters and overlays that stay on |
| `Outlet.kt` | The main switch and single plugs: off, but still plugged in |
| `Finger.kt` | The clear spot over the fingerprint reader |
| `Care.kt` | Eye breaks and the neck check |
| `Ledger.kt` | Old values, for going back |
| `Rescue.kt`, `assets/keys.sh` | The way out on the volume buttons |
| `Shots.kt`, `Toolbar.kt` | The bar after a screenshot |
| `ShotEdit.kt` | Its editor: crop, pens and blur |
| `ShotScroll.kt`, `Stitch.kt`, `ScrollBar.kt` | Long screenshots: scrolling, joining, and leaving the scrollbar out |
| `Lock.kt` | App lock |
| `Record.kt` | The screen recorder, and how it cuts the bars away |
| `Acts.kt`, `Float.kt` | Volume tricks, the floating button and the sleep timer |
| `Countdown.kt` | The 12 second check |
| `Modes.kt`, `Tiles.kt` | Modes and quick settings tiles |
| `Rules.kt` | Tools that turn on by themselves |
| `Sheets.kt` | Textures, covers, grids and crosshairs |
| `Qr.kt` | Makes QR codes |
| `LabActivity.kt`, `LabMore.kt` | Full screen things, like the ruler and the night clock |
| `Cards.kt` | The connected cards and shapes that Settings is made of |
| `Me.kt` | The "Made by" card |
| `Kit.kt`, `Art.kt`, `Blocks.kt`, `Page.kt` | Colors, buttons, sliders, cards and drawings |
| `Pages*.kt` | One page for each tool |

The interface uses Android's own views, without Compose. That keeps the app at about 2 MB. The code is formatted with [ktfmt](https://github.com/facebook/ktfmt), in its `--kotlinlang-style`.

`tools/selftest` holds test screens. They turn every tool on and off and compare all settings before and after. Only `TEST=1 tools/build.sh` puts them in the app.
