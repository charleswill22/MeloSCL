# Melo on big screens: the plan

Status: Phases 0 to 3 and 5 are done. Phase 4's two-pane pages were built, tried and dropped.
Test device: Xiaomi Pad 7. That's 777 dp wide in portrait and 1164 x 777 dp in landscape (sw777).

## 1. Where we are

**Working today (Phase 0, uncommitted):**
- Home shelves and pills, the Library grid and the track-shelf pages add columns instead of stretching.
- Detail covers are capped at 60% of the screen height, centred, with a blurred fill at the sides.
- The Play row is capped at 600 dp and Settings at 720 dp.

**Structural gaps:**
1. **Size is decided by orientation, not by space.** `isLandscape` in `MeloMain.kt` drives the layout. A Pad in portrait (777 dp wide) is treated like a phone. A phone in landscape is treated like a big screen.
2. **26 reads of `LocalConfiguration.screenWidthDp/HeightDp/orientation`.** These are wrong in split-screen, freeform windows and desktop windowing. They describe the screen, not the window, and they're stale during a resize.
3. **The activity is recreated on every rotation** (no `configChanges`). A rotation costs a full rebuild, a flash, and lost transient state: scroll positions inside the sheet, an open menu, the player-sheet drag.
4. **The player is always a full-screen sheet.** On a 1164 dp landscape tablet, half the screen is empty. Or the art is huge and the queue is hidden.
5. **Two places hold layout tokens:** `sharedUi/components/Layout.kt` and `app/ui/theme/MeloLayout.kt`. Some sharedUi tokens, such as `FLOATING_BAR_MAX_WIDTH`, aren't used at all.
6. **Motion has no tokens.** Durations and easings are inline numbers, and only `LocalReducedMotion` is shared.

Android 16 (targetSdk 36) ignores orientation and resizability locks on large screens (sw >= 600). Melo has to look right at every size and shape, not just "tablet landscape".

## 2. Principles

1. **Lay out from the space you're given, never from the device.** Use window size classes at the root and the composable's own constraints below it. Never ask "is this a tablet?" or "is this landscape?".
2. **One app, three shapes.** Compact, Medium and Expanded share every screen. They differ only in how the app is put together, not in separate screen copies.
3. **More, not bigger.** Wide space gets more columns, more panes and more context. Cover art, type and hit targets keep their phone size.
4. **Readable width.** Text-heavy content stays inside a measure: settings 720 dp, lyrics 640 dp, play row 600 dp, floating bars 440 dp. The leftover width becomes margin or a second pane.
5. **Every change of shape animates.** Rotating, resizing, docking and undocking the player, and opening a pane all animate. Nothing pops.
6. **Pure maths in sharedUi with unit tests. Composables stay thin.**
7. **Keep every feature.** Tablet layouts move features (the queue beside the player, Settings in two panes); they never drop one.

## 3. The size model (sharedUi)

New file `sharedUi/.../adaptive/WindowLayout.kt`:

```kotlin
enum class WidthClass { Compact, Medium, Expanded }   // <600, 600-840, >=840 dp
enum class HeightClass { Compact, Medium, Expanded }  // <480, 480-900, >=900 dp

@Immutable
data class WindowLayout(
    val width: Dp, val height: Dp,
    val widthClass: WidthClass, val heightClass: HeightClass,
    val hinge: HingeSpan?,           // vertical separating fold, if any
    val posture: Posture,            // Flat, Tabletop, Book
) {
    val isShortAndWide get() = heightClass == HeightClass.Compact   // phone landscape
}

val LocalWindowLayout = staticCompositionLocalOf<WindowLayout> { error("no WindowLayout") }

fun windowLayoutOf(width: Dp, height: Dp, hinge: HingeSpan? = null, posture: Posture = Posture.Flat): WindowLayout
```

- **Measuring:** the size is measured once in `MainActivity` with `BoxWithConstraints` around `MeloMain` and provided as `LocalWindowLayout`. Don't use `Configuration`: it describes the screen, not the window, and lags during a resize.
- **Hinge and posture:** these come from `androidx.window:window` (`WindowInfoTracker`) in a `rememberWindowFeatures()` helper. That's the only new dependency. `material3-adaptive` isn't needed; our own model is about 80 lines and fully testable.
- **Moving into sharedUi:**
  - `columns()` and `shelfPageWidth()` (now in `MeloLayout`).
  - Width tokens: `ReadingMaxWidth`, `SettingsPageMaxWidth`, `PlayRowMaxWidth`, `FloatingBarMaxWidth`, `ArtMaxScreenShare`.
  - `Modifier.readableWidth(max)`: centre the content and cap its width. This replaces the `fillMaxWidth().wrapContentWidth().widthIn().fillMaxWidth()` chains.
  - `AdaptiveGrid`: the chunk-into-rows pattern now copied in Home, HomeShelves and LibraryLanding.
  - `PaneScaffold(primary, secondary, split)`: two panes with a hairline divider, animated split and hinge avoidance. It's used by the docked player, two-pane Settings and Library list-detail.
- **`MeloLayout` in the app becomes aliases to the sharedUi tokens**, so there's one source of truth.
- **Migration:** all 26 `Configuration` reads move to `LocalWindowLayout`, or better, to local `BoxWithConstraints`. `isLandscape` becomes `window.isShortAndWide` for the phone-landscape nav split.

**Unit tests** (the first `sharedUi/src/test`):
- class boundaries
- `columns`
- `shelfPageWidth`
- split widths, including clamps and the hinge
- pane widths at 600, 777, 840, 1164, 1280 and 1920 dp

## 4. What each shape looks like

| Shape | Examples | Navigation | Player | Pages |
|---|---|---|---|---|
| **Compact** | phone portrait | floating bottom bar (today) | sheet + mini player (today) | today |
| **Compact height** | phone landscape | split nav beside the mini player (today) | sheet with the two-pane full player (today) | today |
| **Medium** | Pad portrait, split-screen half, open foldable | bottom bar and mini player capped at 440 dp and centred | sheet; the full player shows art and controls with the **queue peeking below** when height >= 900 | readable widths, adaptive grids |
| **Expanded** | Pad landscape, desktop window | bottom bar centred under the **pages lane** | **docked pane** on the right | pages lane on the left |

### Expanded: the docked player

```
+------------------------------+---------------------+
|  pages lane                  |  player pane        |
|  (Home / Search / Library)   |  art, title, seek,  |
|                              |  controls           |
|                              |  ---------------    |
|                              |  queue / lyrics     |
|        [ tab bar ]           |  (tabbed)           |
+------------------------------+---------------------+
```

**Pane size**
- Width: 40% of the window, clamped to 360-520 dp. The pages lane is never narrower than 440 dp. Below that, fall back to Medium.
- A 1 dp hairline divider (10% alpha) separates the panes.
- The status-bar band continues the pane's backdrop.

**What's in the pane**
- The same `FullPlayerContent` as the sheet, given a new `PlayerPresentation.Docked`. It gets no drag-to-collapse, no mini-player morph and no sheet scrim.
- The art is sized from the pane's constraints.
- The backdrop and mesh are clipped to the pane.

**Queue and lyrics**
- They live **inside the pane**, as a tabbed lower half, or a full-pane overlay when the pane is short.
- They're no longer full-screen sheets, so the pages stay usable while the queue is open.

**Other pane states**
- **Nothing playing:** a quiet placeholder with the app mark and a "Pick something to play" hint. It shows after a 1.5 s grace, so a quick skip or a slow load doesn't flash it.
- **Full screen:** a button in the pane header grows the pane over the lane, giving a full immersive player with lyrics beside the art. Back or the button returns to split. The choice is remembered.
- **No mini player in split.** The tab bar sits centred under the lane only.

**Setting:** Settings > Appearance > "Tablet layout: Split / Classic", default Split. It's shown only when the smallest width is at least 600 dp. Classic keeps today's sheet. New strings go in all six languages.

**Hinge:** on a book-posture foldable the split snaps to the hinge, and nothing is drawn across it. In **tabletop posture** the art goes above the fold and the controls below.

### Two-pane pages (when the *lane* is at least 840 dp)

The decision uses lane width, not window width. Pad landscape with a docked player leaves about 700 dp, so these show when the player is full-screen or Classic, or on 1280 dp+ windows.

- **Settings:** the category list (max 440 dp) on the left and the page (max 720 dp) on the right. The selected category is highlighted. Predictive back closes the right pane first.
- **Library:** collections on the left and the opened playlist, album or artist on the right (list-detail). Without room, it falls back to the current push navigation.

## 5. Motion

All motion goes through new **sharedUi `MeloMotion` tokens**. Each token honours `LocalReducedMotion`, which turns movement into short crossfades.

| Token | Value | Used for |
|---|---|---|
| `Emphasized` | 380 ms, cubic (0.2, 0, 0, 1) | pane grow/shrink, docking |
| `EmphasizedDecelerate` | 280 ms | things arriving |
| `Exit` | 90 ms linear | fade-through out |
| `Standard` | 250 ms | small state changes |
| `PaneSpring` | spring(dampingRatio 0.9, stiffness 380) | split width following a resize |
| `PageSlide` | 340 ms | lane navigation |

**Transitions to build:**

1. **Rotation and resizing without a rebuild.**
   - The manifest gets `configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden|density"`.
   - The split fraction and pane width animate with `PaneSpring`, and the lane content reflows.
   - Grids that change column count use `Modifier.animateBounds` in a `LookaheadScope` (Compose 1.10), so cells glide to new places instead of jumping.
2. **Sheet to docked (crossing 840 dp).** Each class change is a crossfade with a slight scale (0.98 to 1). The player keeps its song, position and queue scroll, because the state is hoisted above both presentations.
3. **Pane full-screen grow.**
   - The player is laid out at its target size up front and revealed by an animated clip edge (380 ms Emphasized). Animating its layout size would reflow every frame.
   - The lane scales to 0.97 and dims 25% underneath. The header content fades out in 90 ms, then in over 280 ms.
4. **First song in the pane.** A `SharedTransitionLayout` at the root lets the tapped cover fly into the pane's art slot. The same scope later serves the mini player and detail covers on phones.
5. **Lane navigation.** The slide distance is a fraction of the *lane* width, not the window. Tabs fade through (90 ms out, then fade and grow in).
6. **Two-pane Settings and Library.** The right pane slides in from 8% with a fade. The list selection animates as a moving highlight.
7. **Predictive back everywhere.**
   - Full-screen pane: back shrinks it to split as you drag.
   - Two-pane: back closes the detail.
   - The existing sheet, queue and lyrics handlers keep working.
8. **Hover and focus.** On mouse or keyboard tablets, rows show a hover tint, cards lift 2 dp on hover, and focus rings follow keyboard navigation.

## 6. Big-screen extras (best practice)

**Keyboard shortcuts** (`onPreviewKeyEvent` at the root):

| Key | Action |
|---|---|
| Space | play / pause |
| Left / Right | seek 10 s |
| Ctrl+Left / Ctrl+Right | previous / next |
| Ctrl+F | search |
| L | lyrics |
| Q | queue |
| Esc | back |

**Other:**
- **Mouse:** right-click opens the same menus as a long-press (held menu).
- **Scroll wheel:** shelves scroll sideways with Shift+wheel.
- **Multi-window:** state survives being resized into a third of the screen. Below 440 dp of lane, the app falls back a class.
- **Images:** request sizes come from the actual drawn size, so wide grids don't fetch phone-sized art, and huge headers don't fetch 4K.
- **State:** everything that matters across shapes is in `rememberSaveable` or a ViewModel, never in shape-specific composables.

## 7. Testing

**Unit:** all sharedUi maths (classes, columns, splits, hinge), plus `TranslationsTest` for the new strings.

**Device matrix on the Pad.** `adb shell wm size` and `wm density` simulate other screens without extra hardware.

| Case | How |
|---|---|
| Pad portrait / landscape | rotate |
| Phone-shaped | `wm size 1080x2400`, `wm density 420` |
| Split-screen 50/50 and 1/3 | recents > split |
| Freeform resize | drag the window corner through 600 and 840 dp |
| Big type | font scale 1.3 |
| Reduced motion | animator scale 0 |
| Real phone | portrait + landscape, which must look unchanged |

Screenshots come from `.shots/pad.sh` at each step.

## 8. Phases

| Phase | What | User-visible |
|---|---|---|
| **0** (done) | adaptive grids, capped covers, play row and Settings caps | tablet pages look right |
| **1: Foundations** (done) | sharedUi `WindowLayout`, tokens, `readableWidth`, `AdaptiveGrid`, `MeloMotion`; migrate the config reads and `isLandscape`; `configChanges`; first sharedUi tests | smooth rotation, correct split-screen; otherwise nothing changes |
| **2: Medium polish** (done) | square cover on tall portrait; lyrics at reading width; foldables (fold reading, tabletop player, Fold inner screen); keyboard and right-click | Pad portrait and foldables feel designed |
| **3: Docked player** (done) | `PlayerPresentation.Docked`, `PaneScaffold`, queue and lyrics in the pane, Nothing-playing, full-screen grow, Split/Classic setting, predictive back | the tablet landmark feature |
| **4: Two-pane pages** (dropped) | Settings list-detail, Library list-detail, book posture across the hinge | uses 1280 dp+ and foldables |
| **5: Motion polish** (done) | side player arriving, pages sinking under the full-screen grow, predictive back on it | the side player feels physical |

Each phase builds and ships on its own, and phone layouts must stay identical after each one.

**What Phase 1 did, and what it left for later:**
- The window is measured once by `ProvideWindowLayout` in `MainActivity` and read with `currentWindowLayout`. Outside the provider it falls back to `Configuration`, so a screen shown elsewhere still lays out.
- Every screen-size and orientation read in the app's Compose code now reads the window. The home-screen widgets keep reading `Configuration`, because they are not Compose.
- The old orientation checks became `isWide` (the window is wider than tall), not `isShortAndWide`. That keeps Pad landscape exactly as it is today, while split-screen now gets the right answer. Moving Pad landscape onto its own layout is Phase 3's job.
- `hinge` and `posture` were in the model but stayed empty until Phase 2.
- `MeloMotion` tokens exist; the transitions that use them come in Phases 2 to 5.
- Below Android 13 the in-app language now overrides only the locale, so a rotation without a rebuild doesn't leave a stale orientation or size behind.
- Pulled forward from Phase 2: on a tablet on its side (`isBandedLandscape`), the full player is one band as tall as the cover, centred. The collapse, cast and more buttons move off the cover into the portrait top bar, and title, lyric strip, scrubber and controls stack together beside the cover. A phone on its side keeps its layout.

**What Phase 2 did, and what it dropped:**
- In portrait on a Medium or wider window the full player's cover stays square, capped in both directions, instead of being cropped to fill the height. Compact (phone) windows keep the full-bleed cover.
- The lyrics sheet in portrait keeps its lines and controls at `ReadingMaxWidth` (640 dp), centred.
- Foldables, pulled forward from Phase 4: `ProvideWindowLayout` reads the `FoldingFeature` from `androidx.window` into `hinge` and `posture`. Half open with the fold across the window (`isTabletop`), the full player puts the cover above the fold and the controls below it. The Fold's inner screen is Medium, so it gets the tablet portrait layouts.
- Keyboard: Space plays or pauses, Left and Right seek 10 s, Ctrl+Left and Ctrl+Right skip tracks. Compose takes hardware keys before `onKeyDown`, so the shortcuts are read in `MainActivity.dispatchKeyEvent`, and left alone while a text field is taking typing or nothing is loaded. Ctrl+F, Ctrl+L and Ctrl+Q are not done.
- Mouse: a right-click opens the same menu as a long-press (`Modifier.secondaryClick`, used by `longPressMenuClickable`). Hover relies on the existing ripple.
- Dropped: the queue peek under the tall player (no room once the cover is square), and capping the tab bar and mini player at 440 dp.
- Checked on the Pad in portrait, a simulated Fold inner screen (1812x2176 at 420 dpi) and a simulated phone (1080x2400 at 420 dpi, unchanged). Tabletop is checked on the Pad with a pretend fold: `adb shell am start -n in.melo/.MainActivity --ez in.melo.debug.FAKE_FOLD true` (false turns it off; a real fold always wins). That test found a crash: the cover carousel threw when the sheet was still low on screen and the cover got only a few pixels. The tabletop halves are now sized from the fold alone, and the carousel no longer throws when it is narrower than its smallest item.

**What Phase 3 did, and what it left for later:**
- On an expanded window that isn't short (`sidePaneWidth`: 40% of the window, 360 to 520 dp, pages keep at least 440 dp), `MeloMain` puts the pages and tab bar in a lane on the left and the player in a pane on the right. Each is measured on its own (`ProvidePaneLayout`), so the pane lays out as a phone-shaped player and the pages get the lane's column counts.
- The pane is the same `UnifiedPlayerSheetV2` with `docked = true`: its own open state pinned at 1 (`SheetMotionController.pinnedOpen`), no drag, no back, no tap to close, no mini player. The shared sheet stays closed while docked, so the pages are never blurred and turning back to portrait shows the mini player.
- The collapse button becomes full screen and back (`LocalDockedPlayer`). The grow is a clip edge sliding over a player laid out at full size; Back also returns to split. The choice is kept in `sidePlayerFullScreen`.
- Queue, song menu and lyrics open inside the pane, so the pages stay usable beside them.
- With nothing playing the pane shows the app mark and "Pick something to play" after 1.5 s.
- Settings > Navigation bar > "Player beside pages" (on by default), shown only on screens at least 600 dp at their smallest.
- Speed Dial: on any window wider than a phone and not short (Pad either way up, the lane beside the side player, a desktop window), a page takes whichever rows and columns give the biggest tiles that all fit (`dialGrid`), so 12 tiles beside the side player are 4 by 3 rather than a cut-off 3 by 4, and a big window fills the page instead of a short 6 by 2 strip. Phones keep their layout, either way up.
- Left for later: the queue and lyrics as a tabbed lower half of the pane, the crossfade when crossing into and out of docked, the cover flying into the pane, and predictive back on the full-screen pane.

**Phase 4: tried and dropped.** Two-pane Settings (list beside the open page) and Library (list beside the opened playlist, album or artist) were built and worked, but only showed where the pages are at least 840 dp wide: never on the Pad with the side player open. Where they did show, the Library beside an opened item beside the side player was three cramped columns. Both were removed; Settings and Library keep their push navigation everywhere. The extension of the Speed Dial fit to wide windows came out of that work and stays.

## 9. Risks

- **`UnifiedPlayerSheetV2` is large and tuned for phones.** The docked mode should *wrap* `FullPlayerContent` rather than add branches inside the sheet, so phone behaviour can't regress.
- **Blur cost on a 3200 x 2136 screen.** Cap the blur radius and size the render-effect layers to the pane, not the window.
- **Two players must never be live at once** during the class crossfade. Keep one `FullPlayerContent` instance that moves, or freeze the outgoing one.

**What Phase 5 did, and what it left out:**
- The side player arrives (a turn to landscape, a window made wider) with a fade and a 24 dp slide in from the right (`EmphasizedDecelerate`).
- The full-screen grow is one 0 to 1 value (`Emphasized`). The pane's clip edge follows it, and the pages under it sink to 97% and dim by 25%, both in the draw phase so nothing recomposes per frame. Phones never get the layer.
- Predictive back on the full-screen pane: the edge follows the swipe up to a fifth of the way back beside the pages; letting go finishes the shrink, and an undone swipe springs back. Below Android 14 Back still just shrinks it.
- Left out: the cover flying into the pane (the pane is always open, so there is no moment for it), `animateBounds` reflow of grids, the hover lift, and lane-width page slides (page slides already use fixed 24 and 48 dp distances, so they look the same in the lane).
- Checked on the Pad in landscape: grow, back swipe part way and released, rotation into docked without a restart.
