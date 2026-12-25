# GearLink

Experimental Android 12+ telemetry viewer and trip recorder for the Yamaha Gear Ultima Hybrid. Pair in Android first, then choose the bike in GearLink. Once GearLink successfully subscribes to a bike’s notifications, Dashboard offers Reconnect for that bike on later launches. GearLink does not scan or connect automatically, has no internet access and never sends commands to the bike; its only Bluetooth write enables notifications.

Test while parked. RPM was observed on one bike; other readings are experimental and may not match your model.

## Recording a trip

Open Capture while parked, choose whether to save phone GPS, then tap Start trip. GearLink remembers the GPS choice on this phone and shows it before every start. GPS is off until you turn it on.

A recording service owns the Bluetooth connection. If the bike is already connected, the trip attaches to that connection and saves the current Bike Info snapshot with its original receipt times; earlier rows are not added to the trip. Otherwise GearLink prepares storage first, then connects and subscribes. Every valid ECU record is saved, including unknown IDs, with no 10,000-row limit. Recording continues with the screen locked, while you use other apps and when RPM is zero.

Android shows a notification with Stop while a trip records. It contains no identifiers or coordinates. If notifications are denied, open GearLink and tap Stop recording in Capture.

A trip ends when you tap Stop, when the bike disconnects, when Nearby devices permission or Bluetooth is lost, or when storage fails or is full. GearLink then finalizes the trip once and shows the reason. It never restarts a trip by itself, switches bikes mid-trip or merges separate trips. If the app is killed, the saved rows are kept and the trip appears as Interrupted the next time GearLink starts.

Rows are written off the main thread and committed to disk at least once per second. If the writer falls behind or a write fails, recording stops and the trip is marked incomplete rather than silently dropping rows.

The live buffer from v0.3 still works without a trip: open Live records in Capture to view readings and Bike Info, or stop and export the latest 10,000 rows.

## Permissions

- Nearby devices (Bluetooth Connect), to talk to the paired bike.
- Notifications, so the recording notification and its Stop button can appear. Recording still works if you deny it.
- Location, precise and approximate together, requested only when you start a trip with Phone GPS on. With approximate access, GearLink labels GPS as approximate. Denying location, turning GPS off or revoking access keeps ECU recording going and marks GPS unavailable. GearLink never requests background location.
- Foreground service (connected device, plus location only when location is allowed), so recording survives a locked screen.

## Reviewing a trip

Saved trips are listed newest first. Open one to see duration, ECU distance, average speed including stops, the startup Bike Info and the latest records. ECU distance is the last minus the first valid positive odometer (`0048`) reading; it shows as unavailable with fewer than two readings or when the counter decreases, and GPS distance is never substituted. Zero odometer readings are flagged and ignored.

Graphs show RPM, ECU and phone speed, throttle and battery voltage on one time axis. Drag the cursor or tap a graph to read exact values with units at that time. Traces break across gaps of two seconds or more; missing values show as `—` and a fresh zero as zero. Events list the start, end, signal gaps, GPS availability changes and observed RPM changes between positive and zero, with speed and voltage when available. GearLink does not infer stalls, automatic stops, faults or causes.

The Ultima throttle estimate is experimental and off by default: `100 × raw byte ÷ 177`, limited to 0–100 %. Raw 177 was observed at full grip; values in between are unverified. Exports keep the raw bytes and the original `125 × byte ÷ 256` reading.

## Export, privacy and retention

After a trip stops, export it through Android’s file picker. Export CSV writes `unix_ms,record_id,raw_hex,experimental_readings` rows in order. Trip ZIP holds the same `ecu.csv` plus `gps.csv`, `events.csv`, `timing.csv` (row to elapsed milliseconds), `bike-info.json` and `trip.json` (format version, units, counts, GPS choice, completeness and stop reason). With GPS off, `gps.csv` has only its header. Canceling or a failed export leaves the trip unchanged.

CSV can contain the bike’s full VIN and other identifiers. The ZIP is not encrypted and can also reveal your route. GearLink never shares files automatically. Keep exports and screenshots private.

Trips, the full VIN, coordinates, the GPS choice and remembered device keys stay in private app storage excluded from backup. Trips are kept until you confirm Delete; GearLink never deletes or overwrites an older trip to free space. Forget removes a device shortcut without changing Android pairing.

## Build

Run `bash build.sh` on Linux with JDK 17, Android SDK platform android-37.0, Build Tools 37.0.0, zip and an Android debug keystore. Adjust the local tool paths at the top of the script as needed. It runs the JVM checks and creates a debug-signed GearLink.apk without test classes. `bash test-icon.sh` checks the packaged manifest and icon.

## Reno15 acceptance checklist

Do these while parked with the engine safe to run. Never reproduce a road fault to test GearLink.

- Check the launcher icon under the available icon masks. Launch with Android animations enabled, then disabled: the launch screen stays black behind the mark, and the needle sweeps only when animations are enabled.
- Increase Android font size. Check that tab labels and controls are readable, all three tabs open, and the screen scrolls without hiding actions.
- While parked, connect and switch through Dashboard, Capture and Devices. Check that live records still arrive, a fresh zero stays visible, and stale or disconnected Dashboard readings show `—`.
- Start a trip with GPS off from a disconnected state, then another while already connected. Lock the screen for at least two minutes, switch to other apps, rotate the screen and return. Saved rows should keep increasing.
- Stop from the notification. Start again and stop from Capture. Deny notifications once and check that Capture explains how to stop.
- Turn GPS on, allow precise location, and check that fixes appear. Repeat with approximate only and with location denied: ECU recording must continue and the GPS label must say what happened. Turn device location off mid-trip and back on.
- Switch the ignition off during a parked trip and check that the trip ends with a disconnect reason.
- Force-stop GearLink during a parked trip, reopen it, and check that the trip appears as Interrupted and opens for review.
- Review a trip: move the cursor, open events, toggle the Ultima estimate, view startup and latest Bike Info. Export CSV and ZIP after accepting the warnings, cancel one export, and delete a test trip. Do not share the files.
- Reboot. Check that GearLink does not connect automatically and Reconnect selects the last successful bike. Disconnect, forget the shortcut and confirm the bike is still paired in Android.
- Check recovery with Bluetooth off, Nearby devices denied, and the remembered bike unpaired. Each case should offer an Android action to restore access or pairing.

Protocol reference: [OpenYConnect v0.11](https://github.com/maxcodl/OpenYConnect/tree/v0.11). GearLink is independent of Yamaha.
