# GearLink v0.4 — Trip recorder design

**Status:** Done (since 2026-12-25 10:36 WIB)

## Purpose

Start a trip while parked, lock the phone and review the whole ride afterward. At the observed rate, v0.3 retains only about 2½ minutes. Preserve startup records and show what the bike and phone reported around a loss of power, without claiming to diagnose it.

## Baseline and approach

Build on released v0.3 (`9e64afa`), not the older code on `main`. Bring that baseline into the isolated v0.4 branch before new work. Keep Java, Android 12+, target 35, package `local.gearlink`, signing continuity and version 0.4/code 4.

You chose locked-screen recording, remembered optional GPS, separate CSV and ZIP exports, graphs and calibrated throttle. A larger memory buffer still loses data on process death. A single combined CSV repeats coordinates and breaks existing tools. I propose a private on-disk trip store with separate timestamped streams. Leave the storage engine and chart implementation to the builder.

## Recording

- Keep Dashboard, Capture and Devices. Under Capture, show GPS choice, Start trip, recording time, saved rows, GPS state, Stop and saved trips. Retain v0.3 live viewing and rolling export without starting a trip. Prepare a clickable mockup with synthetic data before UI implementation.
- Start from the visible app with a paired bike. One service owns one Bluetooth connection. Reuse an existing connection without reconnecting or duplicating callbacks. Arm storage before a new subscription. If already connected, preserve the latest Bike Info snapshot separately with original receipt times. Never invent earlier trip rows.
- Record every valid ECU record, including unknown IDs, beyond 10,000 rows. Keep recording through screen lock, app switches, screen recreation and zero RPM. Show a foreground notification with Stop and no identifiers or coordinates. Explain how to stop in Capture if notifications are denied.
- Stop on user request, disconnect, Bluetooth permission loss or storage failure. Stop GPS and the recording service, finalize once and show the reason. No silent restart, bike switching mid-trip or merging separate sessions. Reject late callbacks. Failed connections must not promote a device.
- Write off the UI thread with bounded memory. Commit at least once per second under normal operation. On overload or write failure, mark incomplete rather than silently dropping rows. Recover committed data after process death as interrupted. List trips newest first; retain until confirmed deletion. Never overwrite an older trip to free space.

## Phone GPS and privacy

GPS defaults off. Remember the choice locally and show it before every start. Request location only when enabled, while visible. Use Android’s connected-device foreground service, adding the location type only when authorized. Request applicable foreground-service, notification and location permissions. No background-location permission, scanning, internet, cloud sync or vehicle commands. Bluetooth writes remain limited to enabling notifications.

Request phone fixes about once per second. Save each new in-trip fix with UTC and elapsed time, latitude, longitude, horizontal accuracy and reported speed if available. Reject stale pre-trip fixes and duplicates. Label approximate access and missing fixes. Denial, GPS loss or revocation must not stop ECU recording. Never substitute zero for missing speed or reuse old coordinates as fresh.

Keep trips, full VIN and coordinates in private storage excluded from backup. No sensitive logs, public fixtures or vehicle data in device history.

## Review after parking

- Open a saved trip to see duration, ECU distance, average speed including stops, startup Bike Info and latest raw records. Use last minus first valid positive `0048` reading, with no correction. Require two readings and positive duration. Flag zero dropouts; show unavailable for decreasing counters or insufficient data. Never silently substitute GPS distance.
- Show aligned RPM, ECU and phone speed, throttle and voltage graphs. A shared cursor shows time, values and units. Use monotonic elapsed time for ordering, duration and freshness. Keep wall time for display and CSV. Break traces across gaps of two seconds or more. Show missing values as `—` and fresh zero as zero.
- Mark start, end, signal gaps, GPS availability changes and observed RPM transitions between positive and zero. Show speed and voltage at each transition when available. Do not infer a stall, automatic stop, electrical fault or cause of power loss. No live safety alerts, navigation or speculative hybrid labels.
- Offer an opt-in Gear Ultima estimate beside the original throttle reading: clamp `100 × 0001[8] / 177` to 0–100%, using an unsigned zero-based byte. Label it experimental. Raw 177 was observed at full grip; intermediate accuracy is unverified. Preserve raw bytes and the original `125 × byte / 256` scale in CSV.

## Export

After stopping, export through Android’s file picker. Warn that CSV can contain VIN and the unencrypted ZIP can also reveal routes. Never share automatically. Cancellation or failure leaves the trip intact.

- Standalone CSV and ZIP `ecu.csv` contain the same complete ordered rows with `unix_ms,record_id,raw_hex,experimental_readings`. No GPS columns.
- ZIP also includes `gps.csv`, `events.csv`, `bike-info.json` and `trip.json`. Include elapsed milliseconds for events and fixes, an ECU row-to-elapsed-time index in `timing.csv`, units, format version, counts, GPS choice, completeness and stop reason. With GPS off, write a header-only GPS file. Stream large exports without loading the trip into memory.

## Acceptance

1. Replay at least one hour of synthetic data at 70 records/second. Verify all 252,000 rows in order, startup records, matching CSV exports, bounded memory and readable ZIP contents.
2. Test recovery, full storage, failed exports, deletion, failed subscription, repeated Stop, reconnect isolation, missing GPS, permission changes and clock jumps. Test throttle bytes 0, 177 and 255, stale boundaries, counter resets and graph gaps.
3. Preserve v0.3 checks. Verify the signed APK, manifest and no packaged test classes. On Reno15, check locked-screen capture, app switching, notification Stop, GPS on/off and reopening an interrupted trip while parked. Report unperformed checks. Never reproduce a road fault for testing.

## Resolves

- gearlink-v03-28i https://github.com/ChandraLiuswanto/GearLink/issues/3 — Test that wall-clock jumps cannot change freshness at 1,999 or 2,000 ms.
- gearlink-v03-775 https://github.com/ChandraLiuswanto/GearLink/issues/4 — Exercise production connection and recording logic with fake callbacks: stale links, matching subscription success, packet-free expiry, recovery actions and export after disconnect.

## Status History

- 2026-12-25 09:47 WIB: Draft
- 2026-12-25 09:47 WIB: Waiting approval
- 2026-12-25 09:51 WIB: Approved
- 2026-12-25 10:36 WIB: Done
