# GearLink v0.6 bike login and QR scan Design

**Status:** Done (since 2026-12-26 16:09 WIB)

## Intent

GearLink gets telemetry only after Motoron has connected to the bike first (user report). The Y-Connect unit (CCU) streams only after the phone sends a login frame: message `0xAA`, local `0x7F00`, carrying the unit ID and passkey from the QR code on the module. GearLink only enables notifications and listens, so it depends on another app's login. v0.6 makes GearLink log in by itself and keep the session alive the way Motoron does, so it works with Motoron closed or uninstalled.

Prior art (all four send the same login; all four keep sending a periodic frame afterwards):
- **OpenYConnect** v0.11 (Yamaha R15M): QR descrambling, login frame, `0x62` phone status every 2 s (`protocol/Pairing.kt`, `ble/BikeLink.kt`, `protocol/Frame.kt`).
- **Y-Lite** (`kerthmfy/ylite-android`, Yamaha scooters, frames captured from YamahaMotorOn, the Motoron app): the CCU hangs up about 2 s after connect without the login; `0xA6` heartbeat A/B every 1 s (`ble/CcuProtocol.kt`).
- **RideSync** (`agasthya36/xsr-companion`, `docs/yamaha_xsr_ble_spec.md`): same login, `0x058A` heartbeat byte layout including phone battery.
- **open-xsr-connect** (`MdHussain02/open-xsr-connect`): advertised names `YCCU_` and `YSCCU_`, several bike-label text formats (`ble/bike_label.dart`).

## Goals

1. **Bike login per bike:** the user saves a login for a paired bike from one text field that accepts either the QR text or the passkey (user decision: "accept both"; the labelled formats are my addition from prior art).
2. **In-app QR scan:** a Scan QR code button opens the camera and fills the field from the module's QR code. The decoder comes from ZXing core vendored as source (user decision).
3. **Login on connect:** when a bike has a saved login, every connect and reconnect sends the login after subscribing and waits for the bike's answer before expecting data.
4. **Heartbeat:** after a successful login, GearLink sends Motoron's `0xA6` heartbeat every second while connected (user decision: "Yes, add the 0xA6 heartbeat").
5. **Clear failures:** a rejected login, an unanswered login and a bike that sends nothing without a login each show a specific message with a way to fix it.
6. **Resolve open finding #17** (listed under Resolves).

## Non-goals and anti-goals

- **No other bike writes:** GearLink sends only the notification enable, the login frame and the `0xA6` heartbeat (`0x058A`, `0x058B`). No OpenYConnect-style phone status (`0x62`), call/message (`0x61`) or navigation (`0x60`) frames, no ECU or engine commands, no probing of other IDs.
- **No scanning for bikes:** pairing still happens in Android settings, and GearLink still never runs a BLE scan.
- **No accounts or internet.** The login never leaves the phone except in the login frame to that bike.
- **No Motoron interop:** GearLink does not read Motoron's data or coordinate with it.
- **Riding:** no new touch actions meant for riding; login and scan are set up while parked.

## Constraints

- Build on `main` at `72e9e84` (v0.5.1). Version becomes 0.6, code 7. Keep Java and native Android Views, min SDK 31, target SDK 35, package `local.gearlink`, the same signing key, Palette colours and Components only (no raw colours outside `Palette.java`), 48 dp touch targets, status words alongside colour, tabular figures.
- **Permissions:** exactly the current seven plus `android.permission.CAMERA`, with `<uses-feature android:name="android.hardware.camera" android:required="false"/>`. Camera permission is requested only when the user taps Scan QR code.
- **Third-party code:** ZXing core 3.5.3 (Apache-2.0) vendored as source under `third_party/zxing/`, limited to the root package, `common` (and its subpackages) and `qrcode` (decoder and encoder). Its `LICENSE` and a `NOTICE` line ship in the repo. `build.sh` compiles it with the production sources; it must build with `javac --release 8`. No other libraries.
- **Workers:** Opus, Sonnet, Astra (GPT-6 Astra) and Sol (GPT-6.1 Sol), per the git-gud routing table. No Lucif, including as a fallback. (User decision 2026-12-26 15:13: "enable astra and sol".)
- Synthetic test data only: no real QR text, passkey, unit ID or VIN in tests, logs, commits or docs.
- Existing checks stay green. The final gate remains `bash build.sh && bash test-icon.sh && bash emu-gate.sh`.

## Approaches considered

1. **GearLink logs in itself, with a typed/pasted field and an in-app ZXing scanner.** Chosen by the user. Works without any other app, and scanning avoids typing 24 characters.
2. **Keep listen-only and tell the user to open Motoron first.** No code, but GearLink stays dependent on another app and breaks whenever Motoron's link drops.
3. **Field only, scan with Google Lens and paste.** No camera permission or vendored code, but more steps for the user. Rejected by the user in favour of the in-app scan.

## Design decisions

These are my calls unless marked as the user's.

- **Credentials:** unit ID = 14 uppercase hex characters, passkey = 6 ASCII letters or digits (always digits when it comes from the scrambled QR).
  - **QR text:** trimmed, must be exactly 24 characters. Plain text is `plain[i] = qr[ORDER[i]]` with `ORDER = {7,14,20,0,12,17,6,22,2,13,10,1,16,19,8,21,23,5,15,3,9,18,4,11}`, and must match `^[0-9A-F]{14}[0-9]{6}[0-9]{4}$`. Unit ID is `plain[0..14)`, passkey `plain[14..20)`.
  - **Labelled text** (open-xsr-connect's label formats): `CCUID:<id>;PASSKEY:<key>` (any order, extra fields such as `VIN:` ignored, case-insensitive keys) and `<id>,<key>` (comma, semicolon or whitespace between). `<key>` here is 6 ASCII letters or digits, kept as written.
  - **Passkey only:** trimmed, exactly 6 ASCII letters or digits. The unit ID comes from the bike's Android Bluetooth name when it is `YCCU_` or `YSCCU_` followed by 14 hex characters (case-insensitive, stored uppercase).
  - **Parse order:** 24-character scrambled QR first, then labelled text, then passkey only. A scanned QR goes through the same parser.
  - **Cross-check:** if the bike's name is in `YCCU_<id>`/`YSCCU_<id>` form and a QR or labelled unit ID differs, reject it.
- **Storage:** a private `AtomicFile` in app files, one line per bike: `<mac>,<unitId>,<passkey>`. Malformed lines are skipped. `allowBackup` stays false. Forget also deletes that bike's login. A random 32-character lowercase hex phone ID is generated once and stored in the same private area; it is never shown.
- **Login frame:** `0xAA`, local `0x7F00`, data = ASCII(`unitId + passkey + phoneId`) followed by one byte `0x01`, counter `0`, encoded in the existing frame format (`type | localCount | id(2 BE) | len | data | counter | checksum`, checksum = `256 − (sum of preceding bytes & 0xFF)`). The bonding flag is always 1 with the real unit ID and passkey. Motoron sends a flag-0 frame first (Y-Lite's capture: ack `00`) and then flag 1 (ack `01`); OpenYConnect found the flag-0 step unnecessary and skips it, and GearLink does the same.
- **Connection order with a saved login:** connect → discover → enable notifications (unchanged) → request MTU 512 → write the login to `6e400002-b5a3-f393-e0a9-e50e24dcca9e` with default write type, split into chunks of `MTU − 3` bytes (20 if the MTU request fails), one chunk in flight, next chunk on `onCharacteristicWrite` → wait up to 6 s for the reply.
  - **Accepted:** a `0x5A` frame whose local `0x7F01` first byte is `1`. Then "Connected · waiting for data", the heartbeat starts, and the existing `SILENT_MS` deadline starts. Telemetry arriving before the reply also counts as accepted.
  - **Rejected:** a `0x5A` reply with any other value. GearLink disconnects, does not auto-reconnect (same as a manual Disconnect) and shows "The bike rejected the login. Check Bike login in Devices." A recording trip ends with the reason "Login rejected".
  - **No answer:** no reply and no telemetry within 6 s counts as a drop with the message "The bike didn't answer the login." and follows the normal v0.5.1 reconnect schedule.
  - The `0x5A` reply is consumed by the login step and is not recorded as a reading row, in the live buffer or in trips.
- **Heartbeat** (byte layout from Y-Lite and RideSync, sent through the same one-in-flight write queue as the login):
  - Every 1,000 ms on the elapsed clock from login acceptance until the link drops, GearLink disconnects or the service stops: frame A then frame B.
  - **A** (15 bytes): `A6 01 05 8A 08 | year(2, BE) month day hour minute second | battery | counter | checksum`, phone local time, `battery` = phone battery percent × 2 (0–200; 0 when unknown).
  - **B** (9 bytes): `A6 01 05 8B 02 00 00 | counter | checksum`.
  - Both frames of a tick carry the same counter, starting at 0 on each connection and wrapping at 255.
  - The battery level comes from the sticky `ACTION_BATTERY_CHANGED` broadcast (no permission).
  - If writes back up (more than 4 heartbeat frames queued), skip that tick instead of queueing more.
- **Without a saved login:** connection works exactly as in v0.5.1 (listen-only, no heartbeat). When such a bike hits "No telemetry received", Ride and Devices show "The bike sent no data. It may need its login." with an Add login action.
- **Status text:** "Logging in…" between subscription and the login answer, on Ride and Devices, in gold with the word.
- **When a bike is remembered:** unchanged, on successful subscription.
- **UI** (per the mock `gearlink-login-mock-a1.html` shown in chat):
  - The Devices current-bike card gains a Bike login line: "Not set · needed if the bike sends no data" with Add, or "Saved · YCCU_<first 4>…<last 3>" with Change. The passkey is never shown after saving.
  - Add/Change opens a sheet titled "Bike login" with the field (hint "QR text or passkey"), Scan QR code and Save, plus "Stored only on this phone. GearLink sends it to this bike each time it connects." After a scan, the sheet shows "Unit YCCU_<first 4>…<last 3> · matches this bike" when the name cross-check passes.
  - Save validates inline. Errors: "Enter the QR text or the 6-character passkey."; "This QR code belongs to another bike."; "This bike's Bluetooth name has no unit ID. Scan the QR code instead."
  - Saving or changing a login while connected reconnects that bike once so the new login is used.
- **Scanner:** a full-screen camera screen using Camera2 directly (back camera, continuous autofocus, `TextureView` preview, `ImageReader` YUV_420_888 frames decoded off the main thread with ZXing `QRCodeReader` on the Y plane). Text "Point at the QR code on the Y-Connect module" and Cancel. The first QR that parses as a valid Y-Connect code closes the scanner and fills the field. A QR that decodes but is not a Y-Connect code shows "That QR code isn't a Y-Connect code." and scanning continues. The camera closes on pause, Cancel and Back.
- **Camera permission denied:** the sheet shows "Camera access is off. Paste the QR text instead." and, after a permanent denial, an Open settings action.
- **README:** replaces "never sends commands to the bike; its only Bluetooth write enables notifications" with a description of the login frame and the once-a-second clock heartbeat (date, time and phone battery), documents Bike login and scanning, the camera permission, that the login is stored only on the phone, and a device checklist: login by scan, login by passkey, wrong passkey, Motoron closed, ignition off and on.

## Left to the builder

- Class and method names, and whether the scanner is a separate Activity or a full-screen view in `Main`.
- How `Meter` exposes the `0x5A` reply to `Session`.
- Test structure.

## Success criteria

1. **Parsing:** a JVM check covers a synthetic QR that decodes to the expected unit ID and passkey, wrong length, non-hex unit ID, lowercase input, surrounding whitespace, `CCUID:…;PASSKEY:…;VIN:…`, `<id>,<key>`, a 6-character passkey with a `YCCU_` name and with a `YSCCU_` name, a passkey with a name in neither form (error), and a QR or labelled unit ID that differs from the name (error).
2. **Frame bytes:** a JVM check asserts the exact login frame for synthetic credentials (length 60, start `AA 01 7F 00 35`, data, trailing `01`, counter `00`, valid checksum).
3. **Session login flow** (SessionCheck with the fake transport): after subscription it requests MTU, writes the frame in chunks of `MTU − 3` (and 20 when the MTU request fails) one at a time, shows "Logging in…", and then: an accepted reply moves to "Connected · waiting for data"; a rejected reply disconnects with no reconnect attempts and ends a recording trip as "Login rejected"; no answer in 6,000 ms is a drop that reconnects on the v0.5.1 schedule (not at 5,999 ms); telemetry before the reply counts as accepted; a bike without a login makes no writes beyond the notification enable.
4. **Heartbeat:** a JVM check asserts exact A and B bytes for a fixed synthetic time and battery (including battery unknown → 0 and 100 % → 200). SessionCheck shows the first pair right after acceptance, one pair per 1,000 ms, the counter shared within a tick and wrapping after 255, none before acceptance, none for a bike without a login, none after a drop, and the skip when the queue is backed up.
5. **Reply not recorded:** a check shows a `0x5A`/`0x7F01` frame adds no live-buffer row and no trip row.
6. **Storage:** checks cover save, load, malformed lines, Forget deleting the login, and the phone ID staying stable across loads.
7. **Scanner decode:** a JVM check encodes a synthetic 24-character QR with the vendored ZXing encoder, renders it to a luminance buffer and decodes it back to the same credentials.
8. **UI:** audit checks show the Devices card Bike login line in both states, and the sheet's error strings. `emu-gate.sh` opens the Bike login sheet from Devices, checks the field and both buttons meet the touch-target and label audit, and opens and cancels the scanner with the emulator camera without a crash.
9. **Packaging:** the final gate passes with version 7 / 0.6, exactly the eight permissions, the same certificate, no `*Check` classes in the dex, and ZXing's licence in the repo.
10. **README** updated as described.
11. **Real bike (user, after merge-ready):** with Motoron closed, GearLink logs in and shows live RPM for at least 2 minutes. Not a gate for the run, because no bike is available to the builders.

## Edge cases

- **Bike name in neither `YCCU_` nor `YSCCU_` form** (renamed in Android or a different module): only a QR or labelled login is accepted.
- **Phone clock changes or time zone switch mid-ride:** the heartbeat simply sends the new local time; scheduling uses the elapsed clock.
- **Login saved for a bike that is later unpaired:** kept until Forget, unused while unpaired.
- **Reconnect during a trip:** each reconnect logs in again before data is expected. Time spent logging in counts toward the 5-minute trip limit.
- **Write refused by the stack** (`writeCharacteristic` returns false): retry that chunk after 50 ms, at most 20 times, then treat it as a drop.
- **Disconnect during the login:** the pending login and its timer are cancelled. Stale callbacks from an old link are ignored with the existing `Dashboard.current` guard.
- **Motoron connected at the same time:** the CCU may refuse a second central. GearLink reports the normal connection failure; the README says to close Motoron.
- **No camera, or the camera fails to open:** Scan shows "Camera unavailable. Paste the QR text instead." and stays on the sheet.
- **Login changed while a trip records:** reconnecting for the new login is allowed and keeps the trip, recording `bt_lost`/`bt_restored` as usual.

## Resolves

- gearlink-v03-ach https://github.com/ChandraLiuswanto/GearLink/issues/17 — Session.java:308,388 Start trip from not connected with the bike off logs "Bluetooth lost" for a link that never existed, then waits 5 minutes. Fix: no `bt_lost` before the trip's first subscription. Test: SessionCheck shows a trip started while not connected writes no `bt_lost` until it has subscribed once.

## Status History

- 2026-12-26 14:55 WIB: Draft
- 2026-12-26 14:55 WIB: Waiting approval
- 2026-12-26 14:59 WIB: Revised: add Motoron's 0xA6 heartbeat, YSCCU_ names, labelled bike-code formats and prior-art sources
- 2026-12-26 14:59 WIB: Waiting approval
- 2026-12-26 15:01 WIB: Approved
- 2026-12-26 15:13 WIB: Revised: workers may use Astra and Sol (user); status stays Approved
- 2026-12-26 15:58 WIB: Blocked: final re-review found 1 Important (login chunk failure after early telemetry, #18)
- 2026-12-26 16:04 WIB: Unblocked: user authorized one more fix and re-review for #18
- 2026-12-26 16:04 WIB: Approved
- 2026-12-26 16:09 WIB: Done
