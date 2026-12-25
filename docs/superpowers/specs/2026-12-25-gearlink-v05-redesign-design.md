# GearLink v0.5 — Full app redesign

**Status:** Done (since 2026-12-25 16:19 WIB)

## Purpose

You asked for the whole app to be redesigned using the ui-ux-pro-max guidance: futuristic, but still simple. Today each tab is a long column of plain labels and buttons. The Capture tab mixes trip recording, the live buffer, Bike Info and raw readings, so the main task, recording a trip, is buried. The goal is a calmer, consistent interface that is easier to read at a glance while parked, without changing what GearLink records, exports or claims.

## Baseline and approach

Build on `main` at v0.4 (`7fcd7fe`). Keep Java, native Android Views, Android 12+ (min SDK 31), target SDK 35, package `local.gearlink`, the same signing key and on-device storage. Version becomes 0.5, code 5.

Three approaches were considered:

1. **Restyle only.** Same three tabs and layout, new colours and components. This is the cheapest option, but it leaves Capture overloaded.
2. **Rebuild in Jetpack Compose.** Modern tooling, but it adds Gradle and a large dependency set to a build that is currently `aapt2` plus `d8` with no libraries, and it rewrites working UI code.
3. **Redesign in the existing native Views (chosen).** Introduce a small set of shared components, a new four-tab layout and redrawn screens, with no new dependencies. It keeps the build, the service and the tests.

The clickable prototype `gearlink-app-redesign-c2e8.html`, shown in chat, is the visual reference. It is copied into the worktree for builders.

## Your decisions

- Redesign every screen, not just the dashboard.
- Use four tabs: **Ride, Trips, Data, Devices**. These replace Dashboard, Capture and Devices.
- Ship all four dashboard styles (A Halo, B Horizon, C Focus, D Twin) and let you choose between them in the app.
- Show more sensors on the dashboard, such as throttle level and fuel rate, not only RPM, speed and battery.
- Build this run with Opus and Sonnet workers only: no Astra, SoL or Lucif, including as fallbacks.
- Make the dashboard customizable: you choose the style, what the main gauge (the halo, for example) shows, and the other readings.

## Design system

- Keep the mint-on-black identity: background `#0B1117`, surfaces `#121C25` and `#1A2631`, lines `#22313D`, mint `#64F5CF`, text `#F4F8FA`, muted text `#ADC1CF`. Gold `#FFD889` means warning. Coral `#FFABA4` means recording, destructive action or delete. Define these once as named constants and stop using raw colours inside screens.
- Shared components: card (18 dp corners, 1 dp line border), optional HUD corner accent on the main card of each screen, list rows of at least 60 dp, primary, outline, neutral and destructive buttons, status chip, switch, collapsible section, confirmation bottom sheet and toast.
- Typography: system Roboto. Live and trip numbers use tabular figures (`fontFeatureSettings "tnum"`) so they don't jitter. Body text is at least 14 sp and captions at least 12 sp.
- Icons: simple line icons as vector drawables or Canvas drawing. No emoji and no icon fonts.
- Accessibility follows ui-ux-pro-max priorities 1–2. Every touch target is at least 48 dp with 8 dp spacing. Text contrast is at least 4.5:1. Status always has a word as well as a colour. Icon-only controls get a content description. Charts and gauges have text equivalents, and custom views expose their values to TalkBack.
- Motion: only meaningful transitions of 150–300 ms. Live values update without easing lag above 250 ms. No startup dial sweep. When Android's "Remove animations" setting is on (`ANIMATOR_DURATION_SCALE` = 0), there is no motion and no blinking recording dot.
- Futuristic touches are limited to subtle glow on mint gauge fills, HUD corners and segmented bars. No scanlines, ticker text, blur, 3D or ambient animation, because ui-ux-pro-max rates the full HUD style high-risk for accessibility.

## Screens

- **Navigation:** a bottom bar with four icon-and-label tabs and a clear selected state. Trip review opens over the Trips tab with a Back control, and the Android Back gesture also returns to the list. The selected tab survives activity recreation.
- **Ride:** a device bar showing the bike name and a status chip (Live, No data · 2 s, Connecting…, Disconnected) that opens Devices. While recording, a coral "Recording trip" bar with elapsed time opens Trips. Below that are the selected dashboard style and a stale-data banner. The primary action is Connect or Disconnect. Disconnecting while recording asks first, then ends the trip. A pencil "Customize" button opens customize mode on the dashboard itself (see Customize mode).
- **Readings grid:** below the main gauge in every style, a two-column grid of reading tiles. You choose up to 8 tiles in customize mode, in your order, from all live decoded readings: Throttle, Fuel flow, Load, Intake air, Temp channel, Injection, Ignition, TPS, Intake pressure, Ambient pressure, O₂, Idle control, O₂ correction, Short trim, Long trim, Fuel status, Mode, FI count, FI code and Odometer. My proposed default is 6 tiles: Throttle (with a small level bar), Fuel flow, Load, Intake air, Injection and Ignition. Every tile uses the decoder's existing names and units, so "Temp channel" is not relabelled as engine temperature. Throttle uses the original scale, and fuel flow shows L/h with no km/L estimate. Freshness and `—` rules match the main gauge. The selection is saved privately, outside backup, with the dashboard style.
- **Experimental marking:** no EXP pills or tags anywhere. Instead, one plain muted line on Ride under the readings grid, and one at the top of Data, says that readings other than RPM are decoded experimentally and may be inaccurate. The trip review throttle toggle reads "Ultima estimate (experimental)" as plain text.
- **Customize mode:** editing happens in place, so you change what you see. A mint bar at the top reads "Customize dashboard" with Reset and Done. Below it, four picture thumbnails (Halo, Horizon, Focus, Twin) switch the style immediately. The real dashboard follows with a dashed outline and a label chip on each editable part ("Main · Engine RPM ▾", "Second · Speed ▾", or "Ring 1" and "Ring 2" in Twin, side by side). Tapping a part opens a picker sheet listing the choices with their current live values and a check on the current one. Tiles are outlined with a 44 dp × remove button, and tapping a tile opens the same picker with Move earlier, Move later and Remove tile. A dashed "+ Add reading" tile appears while there are fewer than 8. Readings already in the grid show as "already shown" and can't be picked twice. Every change applies at once and is saved, Reset restores defaults after a toast, and Done (or leaving the tab) exits. Customize mode hides Connect and Disconnect but never interrupts Bluetooth, recording or the live buffer. Outlined parts are buttons with labels such as "Change main gauge, now Engine RPM" for TalkBack.
- **Dashboard customization:** the main gauge is the halo ring in A, the segmented bar in B, the line in C and the first ring in D, each with its large number. The second reading is the side number in B, the second ring in D, and a card under the gauge in A and C. Both slots choose from readings with a known display range: Engine RPM 0–8,000, Speed 0–120 km/h, Throttle 0–100 %, Load 0–100 %, Battery 11–15 V, Fuel flow 0–3 L/h, Intake pressure 0–110 kPa, Injection 0–10 ms, Ignition 0–50 ° and TPS 0–5 V. These ranges only set how full the gauge looks: values outside them still show as numbers, with the fill clamped, and no range is a warning, limit or redline. The same reading may appear in a slot and in the grid. Defaults: style B Horizon, main Engine RPM, second Speed and the 6-tile grid. Style, slots and grid are saved together privately, outside backup.
- **Dashboard styles:** all four show the main gauge, the second reading and the readings grid. There are no red zones. Freshness rules are unchanged: values older than 2 s, missing values or a disconnected bike show `—`, while a fresh zero still shows 0.
- **Trips:** one main card. When idle it shows 00:00, the Phone GPS switch (locked during recording) and Start trip, which is disabled with a reason until the bike is connected. While recording it shows a Recording chip, a large timer, rows saved, the GPS state, a note that recording continues with the screen locked, and a coral Stop recording button. The notification-denied note stays. Saved trips appear below, newest first, each showing duration, rows, GPS and Complete, Incomplete or Interrupted.
- **Trip review:** three tiles at the top for time, ECU distance and average speed including stops, followed by rows, GPS and completeness. One card holds the four synced charts (RPM, speed with the GPS overlay, throttle and battery), a cursor slider with values at the cursor, gap breaks, and an Original scale / Ultima estimate toggle. The list of v0.4 events moves the cursor when tapped and keeps the "no diagnosis" wording. Startup and latest Bike Info and raw records sit in collapsible sections. Export ECU CSV, Trip ZIP and Delete trip each open a warning sheet with the existing privacy wording.
- **Data:** live experimental readings as a list, the 10,000-row live buffer with progress, packets and dropped counts, and Export live CSV behind a sheet. Bike Info, including the unmasked VIN with a privacy warning, and received records are collapsible.
- **Devices:** the current or most recent bike as a card with its status chip, Disconnect or Reconnect, and Forget. Below it are other remembered devices and other Android-paired devices, each with Connect. Forget confirms in a sheet. The text "Forget removes the shortcut, not Android pairing" stays.
- **Recovery and permission states:** Bluetooth permission, adapter off, not paired and notification or location denial use the gold banner component with one clear action, replacing plain text.
- **Splash:** keep the mint G mark and set the splash animation duration so the needle sweep shows on Android 12 and 12L.

## Non-goals and anti-goals

- No behaviour changes to Bluetooth, recording, storage, GPS, analysis, export formats, permissions or the manifest beyond version and resources.
- No new libraries, Compose, web views, downloaded fonts, light theme, tablet layout or landscape redesign.
- No live safety alerts, red zones, diagnosis wording, navigation or use while riding.
- No new sensor labels, and experimental readings are never presented as confirmed.

## Left to the builder

The exact component class split, whether the gauges are one custom `View` with a style enum or several classes, chart drawing details, icon drawing method and spacing values within the rules above.

## Success criteria

- All existing JVM checks still pass (349 in v0.4) and `bash build.sh && bash test-icon.sh` exits 0. The packaging check confirms version 5/0.5, the same seven permissions, the same signing certificate and no test classes in the APK.
- New JVM tests cover the pure UI logic: tab order and labels, mapping from saved dashboard-style values to styles (including unknown, empty and corrupt values defaulting to B), status chip text for each connection state, gauge fraction for every slot reading at its range minimum, maximum, below, above and `—`, segment count, the default and saved main and second slots (unknown, non-gaugeable or corrupt values fall back to defaults per slot), battery bar bounds (11–15 V, clamped), tabular time formatting, and the readings selection: default set, add and remove, order kept, an 8-tile limit, unknown or duplicate saved keys dropped, and a corrupt file falling back to the default. Tile values use the same freshness rule as the gauge, including at 1,999 ms and 2,000 ms.
- The dashboard style, slots and readings selection persist across app restart and activity recreation. Changing either never interrupts Bluetooth, recording or the live buffer.
- No dial sweep after the splash. The splash declares an animation duration.
- With "Remove animations" on, no view animates or blinks.
- Every interactive view is at least 48 dp tall with a text label or content description, which a test or build-time check over the component helpers confirms.
- The Reno15 checks are listed in the README and reported as unperformed unless done: each tab at 1080×2400 with default font size and at the largest font size, TalkBack labels on gauges and charts, dashboard customization while recording, and Back from trip review.

## Edge cases

- Switching tabs or styles while recording, disconnected, stale or mid-export.
- Rotation or activity recreation on every screen, including an open sheet or trip review.
- A reading the bike has not sent, or not sent within 2 s, shows `—` in its tile, never 0. A fresh zero, including the odometer's known zero readings, shows 0 as received. With no tiles selected, the Readings section is hidden outside customize mode and shows only "+ Add reading" inside it.
- Very large values (99,999 rows, a 10-hour trip, RPM above 8,000) and missing values, with no overlap or clipping at the largest font size.
- No remembered device, no saved trips, an interrupted or unreadable trip, and GPS-off trips (no GPS overlay).
- Notifications denied while recording, and a dashboard preference file that is missing or corrupt.

## Resolves

- gearlink-v03-p45 https://github.com/ChandraLiuswanto/GearLink/issues/2 — Main.java:560-571 On first resume, the dashboard dial also sweeps 0→8000→0 over 650 ms, after the splash. Test: no sweep path exists, and the first frame shows live or `—`.
- gearlink-v03-br5 https://github.com/ChandraLiuswanto/GearLink/issues/1 — res/values/themes.xml:5-8 The theme sets windowSplashScreenAnimatedIcon but not windowSplashScreenAnimationDuration. Test: the packaging check asserts the duration attribute.
- gearlink-v03-9ni https://github.com/ChandraLiuswanto/GearLink/issues/9 — Main.java:206 the "Start was interrupted" notice is set while paused but not shown until the next render. Test: a notice set while paused is shown when the screen resumes.
- gearlink-v03-ccu https://github.com/ChandraLiuswanto/GearLink/issues/10 — Main.java:206 a permission result after the 60 s window is cleared silently. Test: an expired pending Start shows a "Tap Start trip again" notice.

## Status History

- 2026-12-25 13:20 WIB: Draft
- 2026-12-25 13:20 WIB: Waiting approval
- 2026-12-25 13:21 WIB: Revised: add a configurable readings grid with more sensors on the dashboard
- 2026-12-25 13:21 WIB: Waiting approval
- 2026-12-25 13:25 WIB: Revised: replace EXP pills with one plain experimental note per screen
- 2026-12-25 13:25 WIB: Waiting approval
- 2026-12-25 14:12 WIB: Revised: customizable main gauge, second reading and style in one Customize dashboard sheet
- 2026-12-25 14:12 WIB: Waiting approval
- 2026-12-25 14:17 WIB: Revised: replace the customize sheet with in-place customize mode and live-value pickers
- 2026-12-25 14:17 WIB: Waiting approval
- 2026-12-25 15:34 WIB: Revised: Opus and Sonnet workers only, no Astra, SoL or Lucif
- 2026-12-25 15:34 WIB: Waiting approval
- 2026-12-25 15:35 WIB: Approved
- 2026-12-25 16:19 WIB: Done
