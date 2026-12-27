# GearLink v0.7: Redesign, Throttle Calibration and Derived Metrics Design

**Status:** Done (since 2026-12-28 01:47 WIB)

## Intent

Three parts in one release (v0.7), merged at the user's request:

1. **Throttle calibration.** A full twist on the user's bike reads about 86.4 % (TPS 4.10 V) with the current fixed formula `b[8]*125/256`, so Throttle never reaches 100 %. The user wants a Calibrate action on the Devices screen that records the bike's own closed and full positions, engine off and engine running, so Throttle reads 0–100 % on that bike.
0. **UI redesign.** The user says the current UI feels clunky without knowing why. Emulator screenshots of v0.6.1 show: repeated disclaimers and helper sentences on every tab; the Ride screen's main button cut off behind the navigation bar; Start trip living on the Trips tab; disabled buttons that still look enabled; four tabs laid out four different ways; a cramped Devices card (`gearlink-v03-bap`); and a disconnected state that is a screen of dashes with no next step.
2. **Derived metrics.** New readings computed from existing telemetry, such as km/L and L/100 km, so the rider gets useful numbers the ECU does not send directly. The user asked for a creative set.

This supersedes the v0.5 spec decision "fuel flow shows L/h with no km/L estimate", because the user now explicitly asks for it.

## Goals

- Redesign to the chosen mix of the two mockup directions (below).

- Guided three-step throttle calibration per bike, with Reset.
- A set of derived readings available as dashboard tiles, plus trip totals in trip review.
- Fix finding `gearlink-v03-bap` so the Devices card can hold the new button.

## Non-goals

- Calibrating any other reading (speed, temperatures, trims). The user knows of no other wrong values.
- Decoding unmapped records (`FF60`–`FF7F`, zero bytes of record `0x1`).
- Cost or fuel-price features (user removed them).
- Recomputing old trips: recorded CSVs keep their stored text.

## Anti-goals

- No full-throttle step with the engine running (free-revving to the limiter harms the engine).
- No derived value pretending to be measured: every derived reading is labelled an estimate where it rests on an assumption, and shows `—` when its inputs are stale or missing.
- No change to gauge ranges.

## Constraints

- Pure-Java logic stays testable in `*Check.java` files run by `build.sh`; no new libraries.
- Storage is private and outside backup, like dashboard config and bike login.
- Freshness: a reading is stale after 2,000 ms (`Meter.FRESH_MS`); a derived reading is stale when any input is.
- Raw bytes and `TPS` volts are always recorded unchanged; only the `Throttle` text changes with calibration.

## Delivery process (user decisions)

- One release, not split, at the user's request after being told the review risk.
- Workers use sol, opus or sonnet models; no lucif models.
- Build order: a foundation lane first (palette, three-tab shell, shared components, settings storage for redline, Auto trips and calibration), then parallel lanes with separate files.
- **Mid-run review (user request, in addition to the final review):** when the foundation lane and roughly half of the parallel lanes are merged, an opus reviewer does a full review of everything built so far against this spec. Its Critical and Important findings are fixed before the remaining lanes start.
- **Review rounds:** each review point (mid-run and final) has at most 2 rounds: the review, then one re-review of the fixes. Findings still open after round 2 stop the run as Blocked (or, if Minor only, are filed as follow-up findings).
- **Fixes by fresh agents:** findings from any review are fixed by newly started worker agents given the finding, the spec and the affected files, not by the workers that wrote the code and not by the reviewer. Fix agents use only opus or sol models (no sonnet).

## Approaches considered (throttle)

1. **Guided wizard on Devices (chosen by the user).** Three steps with live TPS and a 2-second steady-hold before saving.
2. Two buttons "Set closed" / "Set full": simpler, but easy to save at the wrong moment, no idle check.
3. Auto-learn min/max while riding: no button, but needs a full twist first and one glitch can corrupt the top.

## UI redesign: Night shift

The user compared the earlier two-direction mockup with a free redesign by the Astra worker and chose **Night shift as shown**. Reference: `docs/superpowers/specs/assets/v07-night-shift/mock.html` (clickable, with a Demo panel for states), `notes.md` and screenshots in the same folder. Build to that mockup; where it and this text disagree, this text wins.

- **Palette:** charcoal background with lime accent replaces mint, as in the mockup; gold for warnings and coral for danger and Stop, always paired with text. `Palette.java` and `PaletteCheck` are updated to the mockup's values.
- **Three tabs: Ride, Trips, Bike** with one shared header style, grouped rows and one navigation bar. Data and Devices merge into Bike. No decorative corner brackets.
- **Ride:** a top row with a bike chip (Bluetooth name, opens Manage connection) and a state dot (`Live`, `Recording`, `Offline`, `Reconnecting`). Speed leads: a large white number inside a segmented RPM dial 0–8 ×1000 with RPM under it; dial segments at and above the **redline** are coral. The redline is a user setting (a visual caution only, not a verified Yamaha figure): default 6,000 rpm, because the user's bike reaches about 5,800 rpm at full throttle; adjustable in Edit dashboard from 3,000 to 8,000 rpm in 250 rpm steps, saved privately with the dashboard config. The dial scale stays 0–8 ×1000. Below, "Live readings" with `Edit` and 4 pinned tiles, each with label, icon, value, unit and a short sparkline of the last 60 s; the remaining chosen readings scroll below the pinned tiles. Default pinned: Throttle, Economy est., Battery, Temp channel. A fixed bar above the navigation holds `Start trip` and a `GPS on/off` toggle; while recording it becomes coral `Stop trip mm:ss:ss`. The readings scroll separately and never go under the bar, including at the largest font size.
- **Edit dashboard:** a screen to pick and order readings (pinned first four, then the rest). The experimental-readings notice appears only here.
- **Offline / no permission / Bluetooth off / not paired:** the dial is replaced by the scooter illustration, a one-line state and one primary next step (`Connect`, `Allow nearby devices`, `Turn on Bluetooth`, `Pair in Android`) plus `Manage bike`.
- **Trips:** a "Past 7 days" card with total distance and a bar per day (today highlighted), a Ride records row (trophy) opening the records screen, then Recent trips with date, time, duration, km/L and distance. Trip review: summary card (distance, duration, average km/L), a chart with a reading selector and draggable cursor, then the trip summary list. Export with its privacy warning shown only when exporting.
- **Bike:** a device card with name, connection state, scooter illustration and `Manage connection` (its own screen with Connect/Disconnect, login code, Pair in Android, and Forget kept apart with confirmation). Then **Health** rows (Battery with live volts, Engine) and **Tools** rows (Throttle calibration with `Calibrated`/`Standard`, Live data — buffer, exports and raw records, Bike info). Battery and Engine open detail screens as in the mockup.
- **Disabled controls** are grey; selected controls carry a text or icon cue, not colour alone.
- **Kept:** accessibility labels with label, value and unit; 48 dp minimum touch targets (emulator gate 126 px at 420 dpi); a reduce-motion setting is honoured (system Remove animations); screen-on and reconnect behaviour; every existing feature stays reachable. Plain Android Views; the dial and sparklines are custom-drawn Views.

## Automatic trips

Requested by the user: **one trip is one connection**, from when GearLink connects to the bike until the bike disconnects.

- **Setting:** `Auto trips` on the Trips tab (a switch in trip settings), **on by default**. With it off, trips are manual only, as today.
- **Auto-start:** when GearLink connects to the bike (after login, when telemetry first arrives) and no trip is recording, a trip starts. The GPS choice from the Start bar applies.
- **Auto-stop:** when the bike disconnects (ignition off or out of range), the existing reconnect rule applies: if it reconnects within 5 minutes the same trip continues with `bt_lost` / `bt_restored` events, otherwise the trip ends with the disconnect reason. So a short fuel stop with the ignition off stays one trip (my call, reusing today's rule). Tapping `Disconnect` ends the trip immediately.
- **Manual control:** `Stop trip` ends an auto trip early; the next one starts on the next connection, not while still connected. `Start trip` still works when Auto trips is off or after a manual stop.
- **Parked connections:** an auto trip that moved less than 0.5 km is discarded when it ends (my call), so turning the key on to check something leaves no trip. Manual trips are always kept.
- **Visible:** the Ride state dot shows `Recording · Auto`; the trip list marks auto trips; trip events `auto_start` and `auto_stop` with the reason are written.
- **Limit:** GearLink connects when it is opened (v0.5.1 behaviour) and then reconnects on its own while running. Auto trips therefore start once the app is open and connected; it does not wake up and connect in the background by itself.

## Throttle calibration

- **Entry:** the Throttle calibration row in Bike → Tools. The wizard is a full screen as in the mockup: `Step n of 3` with a 3-segment bar, the instruction, live TPS volts, a progress bar, a `Ready · Hold steady` button and Cancel. Disabled with a short reason when no fresh telemetry arrives.
- **Step 1 — key on, engine off, throttle closed.** Requires RPM 0. Saves the closed TPS volts.
- **Step 2 — key on, engine off, full twist and hold.** Requires RPM 0. Saves the full TPS volts.
- **Step 3 — engine running at idle, throttle closed.** Requires RPM > 0. Saves the idle-closed TPS volts. Skippable; if skipped, the step-1 value is used for engine-running too.
- **Steady-hold:** after the user taps `Ready · Hold steady`, the step saves automatically once TPS stays within ±0.03 V for 2 seconds of fresh samples; the screen shows live TPS volts and a progress indicator. Cancel at any step discards everything.
- **Validation:** full must exceed closed by at least 1.0 V, else the step fails with "Twist further and try again". Values outside 0.2–4.9 V are rejected as a sensor fault.
- **Result:** `Throttle % = clamp((TPS − closed) / (full − closed) × 100, 0, 100)`, where `closed` is the idle value when RPM > 0 and the step-1 value when RPM = 0. Shown with one decimal as today.
- **Per bike:** keyed by the bike's Bluetooth address, like the login. Forgetting a bike deletes its calibration.
- **Reset:** a `Reset calibration` action with confirmation returns to the standard formula.
- **Card status:** "Throttle: calibrated" or "Throttle: standard".

## Derived metrics

All computed in a new pure-Java class from fresh `Speed`, `Fuel flow`, `RPM`, `Throttle`, `Battery` and `Odometer`. Live ones become dashboard tiles; trip ones appear in trip review. Fuel figures rest on the decoder's `Fuel flow` (raw × 0.036 L/h), whose accuracy is not verified against a fill-up, so fuel-based readings are labelled "est." in tiles.

Live tiles (added to `DashConfig.TILES`; the default pinned four become Throttle, Economy est., Battery and Temp channel, chosen by the user from the mockup, replacing the v0.5 defaults):

| Tile | Unit | Formula / rule |
|---|---|---|
| Economy | km/L | Speed ÷ Fuel flow; `—` below 5 km/h or below 0.05 L/h |
| Consumption | L/100 km | Fuel flow ÷ Speed × 100; same thresholds |
| Trip economy | km/L | trip distance ÷ trip fuel used |
| Fuel used | L | integral of Fuel flow over fresh samples this trip, 2 decimals |
| CO₂ | g/km | Consumption × 23.1 (2.31 kg CO₂ per litre of petrol) |
| Ratio | km/h per 1,000 rpm | Speed ÷ RPM × 1000, a gear indicator; `—` below 5 km/h |
| Charging | text | `Charging` when RPM > 0 and Battery ≥ 13.5 V, `Not charging` when RPM > 0 and below, `—` with engine off |
| Idle time | % | share of trip time with RPM > 0 and Speed 0 |
| Acceleration | km/h/s | change in Speed over the last 1 s of fresh samples, 1 decimal; negative when braking |
| Altitude change | m | relative to trip start: 44330 × (1 − (Ambient pressure ÷ start pressure)^0.1903); labelled "est.", `—` with no trip |
| Warm-up | text | from Temp channel: `Cold` below 40 °C, `Warming` 40–59 °C, `Warm` at 60 °C and above |
| Smoothness | score 0–100 | 100 − mean absolute Throttle change per second over the last 10 s, clamped at 0; higher is smoother |
| Breathing | % | Intake pressure ÷ Ambient pressure × 100; `—` with engine off |

Trip review adds a summary block: fuel used, average km/L, average L/100 km, CO₂ total (kg), idle time, maximum Throttle, best 0–60 km/h time, maximum and minimum altitude change, time to `Warm` (or `—` if the trip started warm), share of time in hard throttle opens (Throttle rising faster than 50 %/s), and coasting share (share of distance travelled with Fuel flow 0 and Speed > 5 km/h).

### Battery

Your recordings (about 10 samples per second) show resting 12.5–12.7 V, a cranking dip to 10.0–10.5 V and 14.1–14.5 V while running, so these are measurable:

- **Resting voltage:** Battery volts with key on, RPM 0 and no engine start yet in this connection, once steady within ±0.05 V for 3 s. Recorded once per connection; shown in trip review and Bike Info.
- **Cranking dip:** lowest Battery volts from 2 s before RPM leaves 0 until 3 s after RPM first exceeds 0. Recorded per engine start; trip review shows each start's dip, flagged `Weak battery` below 9.6 V.
- **Charging voltage:** average Battery volts over fresh samples with RPM ≥ 3,000, per trip; `—` if never reached.
- **Regulator warning:** a non-blocking banner on Ride, no sound, when Battery stays above 15.0 V for 10 s (`Charging voltage high`), or below 13.0 V with RPM ≥ 3,000 for 10 s (`Battery not charging`). It clears after 10 s back in range and is written as a trip event.
- **Battery trend:** a list in Bike Info, newest first, of date, resting voltage and lowest cranking dip per trip, kept for the last 50 trips per bike, stored privately outside backup. Forgetting the bike deletes it.

These thresholds (9.6, 13.0, 15.0 V) are general 12 V lead-acid/AGM rules of thumb, my call, not Yamaha figures.

### Engine health

- **FI code alert:** a non-blocking banner on Ride, no sound, when FI code changes from `0000` to non-zero or FI count increases; written as a trip event with the raw code. No code-meaning table, because no verified list exists. It clears when FI code returns to `0000`.
- **Fuel trim health:** per trip, the average Long trim over fresh samples with Temp channel ≥ 60 °C and Fuel status 2 (closed loop). Trip review shows it; Bike Info lists it per trip (same 50-trip history as Battery trend) and flags values beyond ±10 % as `Check fuel mixture`. Uses the v0.6.1 trim centre.
- **Idle stability:** per trip, the standard deviation of RPM over fresh samples with Speed 0, Throttle below 2 %, RPM > 0 and Temp channel ≥ 60 °C, needing at least 30 s of such samples, else `—`. Trip review and the 50-trip history.
- **Heat soak:** trip review shows peak Intake air, time with Intake air above 50 °C, and average Intake air while stopped (Speed 0, RPM > 0) versus moving.

- **Ride records:** personal bests across all stored trips of the current bike, shown at the top of the Trips tab: top speed, longest trip (distance), best trip km/L (trips of at least 5 km only), highest RPM and best 0–60 km/h time. Each record opens its trip. Computed from stored trips, so deleting a trip updates the records.

Research-only, hidden from the tile picker by default and shown in Bike Info: **O₂ sensor activity**, the number of crossings of 0.45 V per minute over fresh closed-loop samples (Fuel status 2), averaged per trip. At about 10 samples per second the count undercounts fast switching, so it is only comparable between trips on the same phone.

Research-only, hidden from the tile picker by default and shown in Bike Info: **Fuel-flow check**, the ratio of a fuel estimate from Injection and RPM (Injection ms × RPM ÷ 2 injections per cycle, as relative units) to decoded Fuel flow, averaged over the trip. It only helps judge whether the Fuel flow decoder is plausible; it is not a calibrated value.

- **Trip-scoped values** reset when a trip starts and show `—` with no trip running. Gaps longer than 2 s (stale data, reconnects) are not integrated.
- **Best 0–60 km/h:** time from the last fresh sample at 0 km/h to the first at ≥ 60 km/h with no stale gap in between; `—` if never reached.
- Temp channel is not confirmed as engine temperature, so Warm-up thresholds are my call and the tile says "Temp channel" in its accessibility label.
- Trip review for old trips computes the summary from their stored `Speed`, `Fuel flow` and `RPM` text, so it works without recomputation of stored rows.

## Left to the builder

Translating the mockup's spacing, type and icons into Android Views and drawables, file layout and class names, the wizard's exact UI built from `Components`, storage file format, and test structure.

## Success criteria

1. With a calibration of closed 0.64 V and full 4.10 V, TPS 4.10 V shows `Throttle: 100.0 %`, 0.64 V shows `0.0 %`, 2.37 V shows `50.0 %`.
2. A step does not save before `Ready · Hold steady` is tapped, nor until TPS is steady ±0.03 V for 2 s; Cancel leaves the previous calibration untouched.
3. Step 2 with full − closed < 1.0 V fails with the retry message; volts outside 0.2–4.9 V are rejected.
4. Engine running uses the idle closed value; engine off uses step 1; skipping step 3 uses step 1 for both.
5. Reset and Forget remove the calibration; Throttle returns to the standard formula.
6. Recorded rows keep raw hex and TPS volts unchanged.
7. Speed 40 km/h with Fuel flow 1.00 L/h shows `Economy: 40.0 km/L` and `Consumption: 2.5 L/100 km`; Speed 3 km/h shows `—`.
8. Fuel used integrates only fresh samples: a 10 s gap adds nothing.
9. Charging shows `—` with RPM 0.
9a. Speed rising 0→20 km/h over 1 s shows `Acceleration: 20.0 km/h/s`.
9b. Ambient pressure dropping from 101.3 to 100.1 kPa during a trip shows an Altitude change of about +100 m.
9c. Temp channel 39/40/60 °C shows Cold/Warming/Warm.
9d. Intake pressure 50.6 kPa with Ambient 101.2 kPa shows `Breathing: 50.0 %`.
9e. A recorded 0→60 km/h run of 8.0 s shows best 0–60 of 8.0 s in trip review; a stale gap in the run discards it.
9g. Resting voltage records once per connection after 3 s steady and not after the engine has run.
9h. A start sequence dipping to 9.4 V shows that dip flagged `Weak battery`; 10.2 V is not flagged.
9i. Battery 15.2 V for 10 s shows `Charging voltage high`; 12.8 V at 4,000 rpm for 10 s shows `Battery not charging`; each logs a trip event and clears after 10 s in range.
9j. Battery trend keeps the newest 50 trips and is deleted by Forget.
9k. FI code changing 0000→0123 shows a banner and logs a trip event with `0123`; FI count rising does the same.
9l. Long trim samples of −2 % warm in closed loop average to −2.0 %; samples while cold or open loop are excluded; +11 % is flagged.
9m. Idle stability shows `—` with under 30 s of warm idle, and the RPM standard deviation otherwise.
9n. Heat soak shows peak Intake air and time above 50 °C.
9o. O₂ activity counts 0.45 V crossings per minute in closed loop only and is absent from the tile picker.
9p. Ride records show the maximum Speed and RPM over stored trips, ignore trips under 5 km for best km/L, and change when the record trip is deleted.
9f. Fuel-flow check is absent from the tile picker and present in Bike Info.
10. All new tiles appear in customize mode; defaults are unchanged.
11. The Bike tab device card shows Connect/Disconnect, Forget and Calibrate without clipping at 1080×2400 (fixes `gearlink-v03-bap`).
12a. The app has exactly three tabs, Ride, Trips and Bike; every v0.6.1 action (connect, disconnect, forget, login, pair, permission recovery, start/stop trip, GPS choice, export, Bike Info, Received records, trip review and delete) is reachable.
12b. On Ride at 1080×2400, the Start/Stop trip bar is fully visible without scrolling at default and largest font size, and readings never scroll under it.
12c. Edit dashboard picks and orders readings; the first four are pinned with 60 s sparklines; the choice survives restart.
12h. With default settings, dial segments from 6,000 rpm are coral; setting the redline to 7,250 moves the coral start to 7,250 and survives restart; values outside 3,000–8,000 or off the 250 step are rejected or snapped.
12i. With Auto trips on, the first telemetry after connecting starts a trip; with it off, nothing starts.
12j. Disconnect then reconnect within 5 min continues the same trip with bt events; after more than 5 min the trip ends with the disconnect reason; tapping Disconnect ends it at once.
12k. An auto trip under 0.5 km is discarded at its end; a manual trip of any length is kept.
12l. After a manual Stop, no new auto trip starts until the next connection; the setting survives restart.
12d. Disabled controls are grey; offline Ride shows the illustration with one next-step button instead of the dial.
12e. The experimental notice appears only in Edit dashboard; the export privacy warning only when exporting.
12f. Trips shows the past-7-days card with per-day distance bars and the records row.
12g. `emu-gate.sh` is updated for three tabs and passes: launch, tabs, recreation, Back, touch targets ≥ 126 px, labels, no crash; before/after emulator screenshots per tab, side by side with the mockup, are attached to the review.
12. `build.sh` passes with new checks for calibration math, steady-hold, validation and every derived formula.

## Edge cases

- Login fails or no telemetry arrives: no trip starts.
- App force-stopped during an auto trip: it appears as Interrupted, as today, and is kept if it moved 0.5 km or more.
- Calibrating while parked: the auto trip keeps recording and is discarded by the 0.5 km rule.
- A saved v0.6 dashboard config has no redline: it loads with 6,000 rpm.
- A saved v0.6 dashboard config loads into the new layout: its tiles keep their order (first four pinned); style, main and second are ignored; unknown keys are dropped.
- Largest font size: tile values shrink to fit rather than clip; the dial number shrinks before wrapping.
- TalkBack: the dial reads speed and RPM; sparklines are decorative and not announced.
- Fewer than 7 days of trips: missing days show an empty bar; no trips shows `0 km`.

- Telemetry goes stale mid-step: progress resets; the step waits.
- Bike disconnects during the wizard: the wizard closes without saving.
- Engine started during steps 1–2, or stopped during step 3: progress resets with a prompt.
- TPS above the saved full or below closed: clamped to 100 % / 0 %.
- Corrupt calibration file: treated as uncalibrated.
- Speed > 0 with Fuel flow 0 (engine braking): Economy shows `—`, not infinity.
- Trip with zero distance: Trip economy and coasting share show `—`.
- Ambient pressure missing at trip start: Altitude change shows `—` for the whole trip.
- Fuel flow 0 for the whole trip: Fuel-flow check shows `—`.
- FI code present already at connect: the banner shows once at connect.
- No closed-loop warm samples in a trip: Fuel trim health and O₂ activity show `—`.
- Battery reads 0.00 V (seen in recordings at some engine transitions): ignored by every battery metric, and never triggers a warning.
- Stale data during a start window: that start's cranking dip is not recorded.
- Engine started before GearLink connected: no resting voltage for that connection.

## Resolves

- gearlink-v03-bap (no issue URL recorded) — Devices card buttons are MATCH_PARENT, so the first one fills the row and Forget is pushed out.

## Status History

- 2026-12-27 23:18 WIB: Draft
- 2026-12-27 23:18 WIB: Waiting approval
- 2026-12-27 23:21 WIB: Revised: dropped Trip cost, Cost per km and fuel price
- 2026-12-27 23:21 WIB: Waiting approval
- 2026-12-27 23:22 WIB: Revised: added acceleration, altitude, warm-up, smoothness, coasting, breathing and research fuel-flow check
- 2026-12-27 23:22 WIB: Waiting approval
- 2026-12-27 23:23 WIB: Revised: added battery metrics (resting, cranking dip, charging voltage, regulator warning, trend)
- 2026-12-27 23:23 WIB: Waiting approval
- 2026-12-27 23:24 WIB: Revised: added FI code alert, fuel trim health, idle stability, O₂ activity, heat soak
- 2026-12-27 23:24 WIB: Waiting approval
- 2026-12-27 23:24 WIB: Revised: added ride records
- 2026-12-27 23:24 WIB: Waiting approval
- 2026-12-27 23:28 WIB: Revised: merged UI redesign (B Ride + A Bike, three tabs)
- 2026-12-27 23:28 WIB: Waiting approval
- 2026-12-27 23:39 WIB: Revised: redesign replaced with Astra's Night shift mockup as shown
- 2026-12-27 23:39 WIB: Waiting approval
- 2026-12-27 23:39 WIB: Revised: RPM redline is a user setting, default 6,000 rpm
- 2026-12-27 23:39 WIB: Waiting approval
- 2026-12-27 23:40 WIB: Revised: added automatic trips
- 2026-12-27 23:40 WIB: Waiting approval
- 2026-12-27 23:40 WIB: Revised: auto trip = one connection, start on connect, end on disconnect
- 2026-12-27 23:40 WIB: Waiting approval
- 2026-12-27 23:42 WIB: Revised: kept as one release; added delivery process with a mid-run full review
- 2026-12-27 23:42 WIB: Waiting approval
- 2026-12-27 23:43 WIB: Revised: max 2 rounds per review point; fixes by fresh agents
- 2026-12-27 23:43 WIB: Waiting approval
- 2026-12-27 23:44 WIB: Revised: fix agents opus or sol only
- 2026-12-27 23:44 WIB: Waiting approval
- 2026-12-27 23:45 WIB: Approved
- 2026-12-28 01:47 WIB: Done
