# GearLink v0.5.1 auto-reconnect, screen on and minor fixes Design

**Status:** Done (since 2026-12-25 17:32 WIB)

## Intent

The user mounts the phone in a bike phone holder and uses GearLink as a glanceable dashboard. Today that breaks easily:
- the screen times out;
- GearLink disconnects whenever it leaves the screen without a trip (`Main.onStop`);
- any Bluetooth drop stops the session and ends an active trip ("Disconnected · GATT n");
- nothing connects on its own.

v0.5.1 keeps the screen on, connects and reconnects to the bike by itself, keeps a recording trip alive across short drops, and fixes the 10 open Minor findings plus the missing "Last connected" line.

## Goals

1. **Screen on:** the screen stays on whenever GearLink is open on screen (user decision: "Always while GearLink is open").
2. **Auto-connect on open:** when GearLink opens and the Bluetooth permission is granted, it connects to the most recent remembered bike that Android still lists as paired. If there is none, it does nothing.
3. **Auto-reconnect** (user decision: quick retries, then wait for the bike):
   - **Which drops:** any drop that GearLink did not cause, while GearLink is open or a trip is recording. That covers GATT disconnects, connection timeouts and telemetry going silent.
   - **Quick retries:** three direct connection attempts, starting about 2 s, 4 s and 8 s after the drop. Each attempt is a normal connect to the same bike.
   - **Then wait:** after those three fail, it opens one Android background connection (`connectGatt(..., autoConnect = true, TRANSPORT_LE)`). Android reconnects when the bike powers back on, without scanning.
   - **Each success:** rediscovers services and re-enables notifications exactly as a manual connect does.
4. **Trip continuity** (user decision: keep the same trip and mark the gap):
   - During a drop, the recording trip stays open.
   - The trip records events `bt_lost` and `bt_restored`, and keeps the existing `signal_gap` behaviour.
   - Rows resume in the same trip after reconnecting.
   - If the bike stays unreachable for 5 minutes on the elapsed clock, the trip ends with the reason "Disconnected" and reconnecting continues without a trip.
5. **Status:** during reconnecting, the status chip reads "Reconnecting…" in gold, with the word, on Ride and Devices. The Ride stale banner is not shown while reconnecting.
6. **Manual control:**
   - Tapping Disconnect stops auto-reconnect until the user taps Connect or the app process restarts. Leaving and returning to GearLink in the same process does not re-enable it.
   - Forgetting the bike also stops reconnecting to it.
   - The disconnect confirmation while recording (v0.5) stays.
7. **Last connected:**
   - Each remembered bike stores the wall-clock time of its last successful subscription.
   - The Devices card shows "Last connected today HH:MM", "Last connected yesterday HH:MM", or "Last connected d MMM HH:MM", in the phone's locale and 24 h format per system setting.
   - Bikes saved before v0.5.1 show no line until they next connect.
8. **Resolve all open Minor findings** (listed under Resolves).

## Non-goals and anti-goals

- **Unchanged:** no scanning, no new permissions (exactly the same seven), no new libraries, no engine-control or ECU writes, no internet.
- **Riding:** no new touch actions meant for riding. The dashboard stays glance-only, and the safety wording (start trips while parked) stays.
- **Background:** no reconnecting when GearLink is closed and no trip is recording. Leaving the screen without a trip still disconnects, as today, so reconnecting stops too.
- **Screen:** no screen-brightness changes, no wake locks beyond the window keep-screen-on flag, and no keeping the screen on when GearLink is not visible.
- **Bluetooth:** no change to what GearLink writes over Bluetooth (only the notification enable).

## Constraints

- Build on `main` at `7b9578c` (v0.5). Version becomes 0.5.1, code 6. Keep:
  - Java and native Android Views
  - min SDK 31, target SDK 35
  - package `local.gearlink`
  - the same signing key
  - Palette colours and Components only, with no raw colours outside `Palette.java`
  - 48 dp touch targets, status words alongside colour, tabular figures
- Opus and Sonnet workers only. No Astra, SoL or Lucif, including as fallbacks.
- Synthetic test data only.
- Existing checks stay green, and the final gate remains `bash build.sh && bash test-icon.sh && bash emu-gate.sh`.

## Approaches considered

1. **Quick retries, then Android background connect.** Chosen by the user. Recovers fast from a glitch and stays light on battery after ignition off.
2. **Android background connect only.** Simplest, but slow after short glitches.
3. **Timer retries with backoff to 30 s.** Most control, but more battery use and more GATT 133 errors.

## Design decisions

These are the builder's or my calls unless marked as the user's.

- **Screen on:** `getWindow().addFlags(FLAG_KEEP_SCREEN_ON)` in `Main.onCreate`. No setting, per the user's "Always".
- **Where reconnect logic lives:** in pure `Session` code driven by the elapsed clock and `tick()`, so it is testable with the fake transport:
  - `Transport.connect(key, background)` gains the background flag.
  - A new `Session` state distinguishes *reconnecting* from *disconnected*: linked, not subscribed, and reconnecting is true.
- **Quick-retry attempts:** each uses the existing `CONNECT_MS` timeout (20 s). A silent subscribed link (`SILENT_MS`, no packets) counts as a drop.
- **The background attempt:** it has no timeout and stays open until success, a manual Disconnect, Forget, the trip limit with GearLink closed, or the service stopping.
- **Trip during a drop:**
  - The trip is not sealed when the link drops while reconnecting.
  - `endTrip` happens only on a manual Stop or Disconnect, after the 5-minute limit, on a storage failure, or when the service is destroyed.
  - The foreground notification text reads "Reconnecting to the bike…" during a drop.
- **Without a trip:** reconnecting runs while the activity is visible. Since the screen stays on, that covers the mounted use. Once the activity stops (the user leaves GearLink), the existing disconnect on `onStop` applies and cancels reconnecting.
- **Auto-connect target:** the most recent bike from `Recent.keys()` that is paired. Auto-connect is skipped when:
  - the Bluetooth permission is missing, which shows the existing recovery banner instead;
  - a link already exists;
  - the user disconnected manually in this process.
- **Last connected storage:** the remembered-devices file gains an optional timestamp per key. Files from v0.5, with keys only, still load.
- **Events:** `bt_lost` is written when a recording trip loses its link, and `bt_restored` when it resubscribes. The trip review event list shows them as:
  - "Bluetooth lost"
  - "Bluetooth restored after M:SS"
- **Start from not connected** (resolves #14): Start trip is enabled whenever a remembered paired bike exists, as in v0.4:
  - While not connected, Start arms the trip and starts it on subscription, and the connection starts if needed.
  - The README describes this.
- `emu-gate.sh` gains a check that the window has `FLAG_KEEP_SCREEN_ON`, through `adb shell dumpsys window` showing `KEEP_SCREEN_ON` for GearLink.

## Left to the builder

- Exact method names and the state-machine shape inside `Session`.
- How the trip review shows the gap duration.
- Test structure.

## Success criteria

1. **Screen on:** with GearLink on screen, the screen does not time out. `emu-gate.sh` asserts the keep-screen-on flag.
2. **Auto-connect:** SessionCheck shows that opening with a remembered paired bike issues exactly one connect, and that no connect happens with no remembered paired bike, with the permission missing, or after a manual Disconnect in this process.
3. **Quick retries:** SessionCheck shows that after a remote GATT disconnect, direct connect attempts happen at elapsed +2 s, +4 s and +8 s (±250 ms tick), then exactly one background connect. A success at any step stops further attempts and resubscribes.
4. **Trip continuity:** SessionCheck shows that a recording trip survives a drop and gets `bt_lost` then `bt_restored` events and new rows in the same trip. A drop longer than 5 minutes seals the trip as "Disconnected" at exactly 300,000 ms after the drop. The trip is not sealed at 299,999 ms.
5. **Manual control:** SessionCheck shows that manual Disconnect and Forget cancel every pending attempt, including the background link, and that Connect re-enables reconnecting.
6. **Status:** UiState tests cover "Reconnecting…", and the status text for all states stays correct.
7. **Last connected:** tests cover today, yesterday, an older date, a missing timestamp, and loading a v0.5 file with no timestamps.
8. **Each Resolves item** has its own test or packaging assertion, as listed.
9. **Final gate:** passes with version 6 / 0.5.1, the same seven permissions, the same certificate and no test classes in the dex.
10. **README:** documents auto-connect, auto-reconnect, screen on and the trip gap behaviour. Its device checklist adds:
    - ignition off and on with GearLink open;
    - walking out of range and back;
    - Disconnect stopping auto-reconnect.

## Edge cases

- **The bike forgotten or unpaired during reconnecting:** stop reconnecting and show the existing "no longer paired" message.
- **Bluetooth turned off on the phone:**
  - Attempts fail fast and do not loop faster than the schedule.
  - The background connect is reissued when Bluetooth is turned back on, while GearLink is open or a trip is recording.
- **Permission revoked mid-drop:** the `SecurityException` path stops reconnecting with the existing permission message.
- **GATT 133 on every quick retry:** fall through to the background connect, with no tight loop.
- **Stale callbacks:** callbacks from an old link after a new attempt starts are ignored, using the existing `Dashboard.current` guard.
- **Leaving the screen:** the activity stops while reconnecting with no trip, so reconnecting is cancelled and the link closed.
- **Pending trip limit when the app is reopened:** the 5-minute trip limit still fires, from the service tick.
- **Stop during reconnecting:** the trip seals with "Stopped by user" and reconnecting continues if GearLink is open.
- **Clock:** an elapsed-clock jump is not a concern. The wall clock is used only for "Last connected".

## Resolves

- gearlink-v03-dfa https://github.com/ChandraLiuswanto/GearLink/issues/5 — RecorderService.java:300 a GPS fix without horizontal accuracy becomes NaN. Test: such a fix writes an empty `accuracy_m` field.
- gearlink-v03-cui https://github.com/ChandraLiuswanto/GearLink/issues/6 — Session.java:286-289 Stop while arming leaves a sealed 0-row trip. Test: Stop during arming leaves no saved trip.
- gearlink-v03-dp2 https://github.com/ChandraLiuswanto/GearLink/issues/7 — Session.java:420-436 losing the GPS fix while the provider stays enabled writes no `gps_unavailable` event. Test: a fix older than `FIX_FRESH_MS` while recording writes `gps_unavailable` once, and a new fix writes `gps_available`.
- gearlink-v03-md1 https://github.com/ChandraLiuswanto/GearLink/issues/8 — test-icon.sh:40 the permission check filters out non-`android.permission` entries and ones with maxSdkVersion. Test: the check compares every `uses-permission` line verbatim against the expected seven.
- gearlink-v03-j9y https://github.com/ChandraLiuswanto/GearLink/issues/11 — SessionCheck.java:653 the grant/deny loop's `granted` flag never reaches the `PendingStart` API. Test: the loop passes the flag and asserts a start in both cases.
- gearlink-v03-l32 https://github.com/ChandraLiuswanto/GearLink/issues/12 — DevicesTab.java:44-49 no "Pair in Android" action for an unpaired current bike, and Forget is shown on the active bike. Test: Devices model or audit check that an unpaired current bike offers "Pair in Android" and the active connected bike offers no Forget.
- gearlink-v03-3sw https://github.com/ChandraLiuswanto/GearLink/issues/14 — Main.java:359 and README.md `canStart()` and README wording. Test: Start is enabled with a remembered paired bike while not connected, and the README says "Customize".
- gearlink-v03-bpf https://github.com/ChandraLiuswanto/GearLink/issues/13 — TripsTab.java:84 the notification-denied note is not the banner component. Test: audit check that TripsTab uses `ui.banner` for it.
- gearlink-v03-c56 https://github.com/ChandraLiuswanto/GearLink/issues/15 — RideTab.java:86 the bike-name binder call runs 4 times a second and `setText` runs every tick. Test: the bike name is cached per key and updated only on a session change. Value text is set only when it changes, shown by an audit or unit check.
- gearlink-v03-g79 https://github.com/ChandraLiuswanto/GearLink/issues/16 — RecorderService.java:150 the misplaced `beginTrip` Javadoc. Test: review only; the Javadoc sits above `beginTrip`.

## Status History

- 2026-12-25 16:56 WIB: Draft
- 2026-12-25 16:58 WIB: Waiting approval
- 2026-12-25 16:58 WIB: Approved
- 2026-12-25 17:32 WIB: Done
