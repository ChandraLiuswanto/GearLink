# GearLink

Experimental Android 12+ telemetry viewer and trip recorder for the Yamaha Gear Ultima Hybrid. Pair in Android first, then choose the bike in GearLink. Once GearLink successfully subscribes to a bike’s notifications, it remembers that bike and connects to it automatically each time you open GearLink. GearLink does not scan and has no internet access. It never sends engine or ECU commands; its only Bluetooth writes are the notification enable, the bike login frame and a once a second clock heartbeat (date, time and phone battery) that keeps the bike streaming.

## Bike login

Newer Y-Connect units stream only after a login. Open Bike → Manage connection → Bike login → Add, then paste the 24-character text from the QR code on the Y-Connect module, a labelled code such as `CCUID:…;PASSKEY:…`, or just the 6-character passkey when the bike's Bluetooth name is `YCCU_…` or `YSCCU_…`; or tap **Scan QR code**. The login is stored only on this phone and sent only to that bike each time it connects; Forget deletes it. If the bike rejects it, GearLink disconnects and asks you to check Bike login. Close Motoron while using GearLink, because the bike may accept only one phone at a time.

Test while parked. RPM was observed on one bike; other readings are experimental and may not match your model.

## Screens

The bottom bar has three tabs.

- Ride shows the speed and RPM dial, pinned readings with sparklines and the offline next step. Values older than two seconds, missing values or a disconnected bike show `—`; a fresh zero shows 0.
- Trips shows the past 7 days, Ride records and saved trips for review; Trip settings holds Auto trips and the Phone GPS choice.
- Bike holds connection (Connect, Disconnect, Forget), login, Battery and Engine health, Throttle calibration, Bike Info, Received records, the live readings and CSV export.

Tap Edit dashboard on Ride (the Edit link above the live readings, or the Dashboard row when no bike is connected) to change the pinned readings and the redline (default 6000 rpm, 3000–8000 in steps of 250). Tap Done or Back to finish. The layout is saved privately on this phone and can be changed while a trip records.

## Connection

When you open GearLink it connects to the most recent remembered bike that is still paired. If the link drops, or the bike is off when you open GearLink, it retries about 2, 4 and 8 seconds later and then waits for the bike to appear, for example when you switch the ignition back on. Ride and Bike show “Reconnecting…” meanwhile. Tap Disconnect to stop connecting; GearLink then stays disconnected until you tap Connect or reopen it after Android closes it.

Without a recording trip, leaving GearLink disconnects and stops reconnecting, and GearLink never connects while closed. The screen stays on while GearLink is open and visible, without changing brightness; it can turn off normally once you leave GearLink.

## Recording a trip

With Auto trips on (the default), a trip starts by itself when GearLink connects to the bike. Otherwise, while parked and connected, choose Phone GPS on or off in the bar at the bottom of Ride and tap Start trip. The bar appears while the bike is connected, reconnecting or recording, so connect first from Ride or Bike. GearLink remembers the GPS choice on this phone; it is fixed while a trip records and applies to the next trip. GPS is off until you turn it on.

A recording service owns the Bluetooth connection. The trip attaches to the current connection and saves the current Bike Info snapshot with its original receipt times; earlier rows are not added to the trip. Every valid ECU record is saved, including unknown IDs, with no 10,000-row limit. Recording continues with the screen locked, while you use other apps and when RPM is zero.

Android shows a notification with Stop while a trip records. It contains no identifiers or coordinates. If notifications are denied, open GearLink and tap Stop recording in Trips.

If the bike connection drops or Bluetooth turns off during a trip, the trip keeps recording GPS (when on) while GearLink reconnects, and the notification says “Reconnecting to the bike…”. The trip records a `bt_lost` event when the link drops and a `bt_restored` event when it returns, and continues with the same bike. If the bike is not back within 5 minutes, the trip ends with a disconnect reason.

A trip ends when you tap Stop or Disconnect, when the bike stays disconnected for 5 minutes, when Nearby devices permission is lost or the bike is unpaired, or when storage fails or is full. GearLink then finalizes the trip once and shows the reason. Apart from Auto trips starting one on the next connection, it never restarts a trip by itself, switches bikes mid-trip or merges separate trips. If the app is killed, the saved rows are kept and the trip appears as Interrupted the next time GearLink starts.

Rows are written off the main thread and committed to disk at least once per second. If the writer falls behind or a write fails, recording stops and the trip is marked incomplete rather than silently dropping rows.

The live buffer from v0.3 still works without a trip: open Bike → Live data to view readings and Bike Info, or stop and export the latest 10,000 rows.

## What's fixed in v0.7.1

- Ride tile values shrink to fit at the largest font size instead of being cut off, and long captions such as "Trip economy · est." wrap so the est. label stays visible.
- Trips keeps the Records or Trip settings screen open after rotation or a night-mode change.
- Resting voltage is measured once per connection and never after the engine has run on that connection.
- Battery and engine history is read and written off the main thread.
- A recovered auto trip is replayed with its bike's throttle calibration and adds its battery and engine history line.
- A saved idle calibration value outside 0.2–4.9 V is ignored; the closed and full values are kept.

## What's new in v0.7

- Night shift layout: three tabs, Ride, Trips and Bike. Ride leads with speed inside a segmented RPM dial, four pinned readings with 60-second sparklines, alert banners for regulator voltage and FI codes, and one clear next step when no bike is connected.
- Auto trips, on by default (Trips → Trip settings): one trip is one connection. Connecting to the bike starts a trip. If the link drops, the trip continues when the bike is back within 5 minutes; after 5 minutes, or when you tap Disconnect, it ends. Auto trips that moved less than 0.5 km are discarded when they end, so turning the key on to check something leaves no trip; manual trips are always kept. Stop trip ends an auto trip early, and the next one starts on the next connection, not while still connected. With Auto trips off, trips are manual only.
- Throttle calibration (Bike → Throttle calibration): a three-step wizard records closed throttle with the engine off, full throttle with the engine off, and closed throttle with the engine running (Skip uses the first value). Each step saves only after you tap Ready · Hold steady and TPS stays within ±0.03 V for 2 seconds. Cancel, Back or a disconnect keeps the previous calibration. Only the Throttle reading changes; raw TPS volts and exports stay unchanged. Reset returns to the standard formula.
- Health history: Bike → Battery shows live volts, resting voltage, cranking dip and charging; Bike → Engine shows fuel trim health and idle stability. Both keep a per-trip history of the last 50 trips on this phone.
- Ride records (Trips): top speed, longest trip, best km/L (trips of 5 km or more), highest RPM and best 0–60 km/h for the current bike. Each opens its trip, and deleting a trip updates them.
- Redline: a visual caution only, not a Yamaha figure. Dial segments from the redline up are coral; default 6,000 rpm, adjustable in Edit dashboard from 3,000 to 8,000 rpm in 250 rpm steps.
- Derived readings such as Economy, Consumption, Trip economy, Fuel used, CO₂ and Altitude change rest on assumptions and are labelled est.

## Permissions

- Nearby devices (Bluetooth Connect), to talk to the paired bike.
- Notifications, so the recording notification and its Stop button can appear. Recording still works if you deny it.
- Location, precise and approximate together, requested only when you start a trip with Phone GPS on. With approximate access, GearLink labels GPS as approximate. Denying location, turning GPS off or revoking access keeps ECU recording going and marks GPS unavailable. GearLink never requests background location.
- Camera, requested only when you tap Scan QR code. Denying it still lets you paste the QR text.
- Foreground service (connected device, plus location only when location is allowed), so recording survives a locked screen.

## Reviewing a trip

Saved trips are listed newest first. Open one to see duration, ECU distance, average speed including stops, the startup Bike Info and the latest records. ECU distance is the last minus the first valid positive odometer (`0048`) reading; it shows as unavailable with fewer than two readings or when the counter decreases, and GPS distance is never substituted. Zero odometer readings are flagged and ignored.

Graphs show RPM, ECU and phone speed, throttle and battery voltage on one time axis. Drag the cursor or tap a graph to read exact values with units at that time. Traces break across gaps of two seconds or more; missing values show as `—` and a fresh zero as zero. Events list the start, end, signal gaps, GPS availability changes and observed RPM changes between positive and zero, with speed and voltage when available. GearLink does not infer stalls, automatic stops, faults or causes.

The Ultima throttle estimate is experimental and off by default: `100 × raw byte ÷ 177`, limited to 0–100 %. Raw 177 was observed at full grip; values in between are unverified. Exports keep the raw bytes and the original `125 × byte ÷ 256` reading.

## Export, privacy and retention

After a trip stops, export it through Android’s file picker. Export CSV writes `unix_ms,record_id,raw_hex,experimental_readings` rows in order. Trip ZIP holds the same `ecu.csv` plus `gps.csv`, `events.csv`, `timing.csv` (row to elapsed milliseconds), `bike-info.json` and `trip.json` (format version, units, counts, GPS choice, completeness and stop reason). With GPS off, `gps.csv` has only its header. Canceling or a failed export leaves the trip unchanged.

CSV can contain the bike’s full VIN and other identifiers. The ZIP is not encrypted and can also reveal your route. GearLink never shares files automatically. Keep exports and screenshots private.

Trips, the full VIN, coordinates, the GPS choice, the dashboard layout and remembered device keys stay in private app storage excluded from backup. Trips are kept until you confirm Delete; GearLink never deletes or overwrites an older trip to free space. Forget removes a device shortcut without changing Android pairing.

## Build

Run `bash build.sh` on Linux with JDK 17, Android SDK platform android-37.0, Build Tools 37.0.0, zip and an Android debug keystore. Adjust the local tool paths at the top of the script as needed. It runs the JVM checks and creates a debug-signed GearLink.apk without test classes. `bash test-icon.sh` checks the packaged manifest and icon.

## Device checklist

- Login by scan.
- Login by passkey.
- A wrong passkey shows the rejection message.
- With Motoron closed, live RPM for at least 2 minutes.
- Ignition off and on reconnects and logs in again.

## Reno15 acceptance checklist

Do these while parked with the engine safe to run. Never reproduce a road fault to test GearLink.

- Check the launcher icon under the available icon masks. Launch with Android animations enabled, then disabled: the launch screen stays black behind the mark and the first screen shows live values or `—` without a sweep.
- Increase Android font size. Check that tab labels and controls are readable, all four tabs open, and the screen scrolls without hiding actions.
- While parked, connect and switch through Ride, Trips and Bike. Check that live records still arrive, a fresh zero stays visible, and stale or disconnected Ride readings show `—`.
- Start a trip with GPS off from a disconnected state, then another while already connected. Lock the screen for at least two minutes, switch to other apps, rotate the screen and return. Saved rows should keep increasing.
- Stop from the notification. Start again and stop from Trips. Deny notifications once and check that Trips explains how to stop.
- Turn GPS on, allow precise location, and check that fixes appear. Repeat with approximate only and with location denied: ECU recording must continue and the GPS label must say what happened. Turn device location off mid-trip and back on.
- Switch the ignition off during a parked trip and back on within a minute: the trip shows Reconnecting, then continues with `bt_lost` and `bt_restored` events. Leave it off for more than 5 minutes and check that the trip ends with a disconnect reason.
- Force-stop GearLink during a parked trip, reopen it, and check that the trip appears as Interrupted and opens for review.
- Review a trip: move the cursor, open events, toggle the Ultima estimate, view startup and latest Bike Info. Export CSV and ZIP after accepting the warnings, cancel one export, and delete a test trip. Do not share the files.
- Reboot. Check that GearLink does not connect before you open it, then connects to the last successful bike when opened. Disconnect, forget the shortcut and confirm the bike is still paired in Android.
- Check recovery with Bluetooth off, Nearby devices denied, and the remembered bike unpaired. Each case should offer an Android action to restore access or pairing.

## v0.6.1 fuel trim fix

Short trim and Long trim now treat raw `0x80` as 0 %, the value the ECU sends whenever it is not correcting (engine off, warm-up, open loop). Earlier versions subtracted 100 instead of 128, so both trims read about 10.9 % too high and made a healthy engine look lean. The centre comes from recorded rides on one bike and is not yet confirmed against Yamaha's apps. O₂ correction is unchanged and still reads about 25 % with the engine off.

Device check (not yet performed): with the engine off or cold, Short trim shows 0.0 %; on a warm ride it moves a few percent either side of zero.

## v0.5.1 device checks (not yet performed)

- With GearLink open and no trip, switch the ignition off and on: Ride shows Reconnecting…, then live values return without tapping anything. The screen stays on throughout.
- Walk out of Bluetooth range with the phone and come back: GearLink reconnects by itself, and Bike shows the last connected time.
- Tap Disconnect, then switch the ignition off and on: GearLink stays disconnected until you tap Connect.
- Leave GearLink without a trip: the bike disconnects and the screen can turn off normally.

## v0.5 device checks (not yet performed)

- Open each tab at 1080×2400, at the default and at the largest Android font size; nothing is clipped and every action stays reachable.
- With TalkBack on, check that gauges, tiles and trip charts read their label, value and unit.
- Edit the dashboard while a trip records; the recording continues and the layout is kept after restarting the app.
- Back from trip review returns to the trip list; Back in customize mode leaves customize mode before leaving the app.
- With Remove animations on, nothing moves and the recording dot does not blink.

Protocol reference: [OpenYConnect v0.11](https://github.com/maxcodl/OpenYConnect/tree/v0.11). GearLink is independent of Yamaha.

## v0.7 device checks (not yet performed)

- Throttle calibration on the bike: calibrate closed and open throttle; Throttle text changes, raw TPS volts stay unchanged.
- Auto trip ride: with Auto trips on, connecting starts a trip; Disconnect ends it at once, and a drop of more than 5 minutes ends it. A reconnect within 5 minutes continues the same trip. An auto trip under 0.5 km is discarded; after a manual Stop trip, no new trip starts until the next connection.
- Regulator and FI banners appear on Ride when the bike reports a fault and clear when it recovers.
- Redline: set it in Edit dashboard and confirm the dial marks it.
