# GearLink v0.3 — Dashboard and remembered devices

**Status:** Done (since 2026-12-24 21:37 WIB)

## Intent and approach

Make RPM easy to read and the factory CCU easy to reconnect on the OPPO Reno15 without disrupting sensor discovery. Extend v0.2’s Java UI rather than rewrite the build and BLE lifecycle. Use the existing clickable mockup and generated mint G artwork. Leave view layout and storage APIs to the builder.

## Requirements

- Launch on black with the new launcher mark. Sweep the needle once unless motion is disabled. No text, forced delay or Bluetooth wait.
- Use dark surfaces, mint accents, 48 dp touch targets and three tabs: Dashboard, Capture, Devices.
- Open Dashboard with connection status, a large RPM gauge and experimental speed and battery readings. Show `—` when missing, disconnected or two seconds stale. Preserve fresh zeroes.
- Offer **Choose device** initially and one-tap **Reconnect** for the last successful device. No automatic connections. List remembered devices newest first, then other Android-paired devices. v0.2 has no history to import.
- Remember only successful notification subscriptions. Keep unique device keys and recency private on this phone, outside backups. Allow one active connection. Forget removes a disconnected shortcut without unpairing.
- Preserve notification-only BLE, `BLUETOOTH_CONNECT` only, live readings, unknown records, 10,000-row rolling capture, drop count and existing exports across tab changes.
- No commands, scanning, uploads, simulated data, navigation, speculative sensor labels or distance corrections. Never publish captures, identifiers or private logs.

## Capture → Bike Info

Show experimental ECU powered hours (`F1A1` seconds ÷ 3600), ignition count (`F1A2`), raw warning-lamp counters (`F421`, `F44D`) and distance (`FF67` bytes 48–51 ÷ 10 km, zero-based) alongside `0048`. Use unsigned big-endian values. Research details: `FF62` histogram, `FF63` counters and `FF65` start-temperature bins. Show the full unmasked VIN (`F190`, 17 ASCII characters), model code (`F197`) and ECU software ID (`F194`) on the phone. List every received record ID with decoded fields and latest raw hex, including unknowns. Keep identifiers out of device history and logs. Warn that private CSV exports may include VIN. Test with synthetic identifiers only.

Keep one-time snapshots for this connection with their receipt time, exempt from dashboard expiry. Clear on disconnect. Show `—` for absent or malformed data. Test decoding, truncated records and switching bikes with synthetic inputs.

## Acceptance

- Run `Check.java` and build the v0.3 APK with `build.sh`.
- Test stale and zero readings, duplicate names, failed subscriptions and buffer rollover using synthetic inputs.
- On Reno15 verify icon masks, reduced motion, large text, reconnect after reboot, forget without unpairing and uninterrupted capture across tabs. Bluetooth off, denied permission and lost pairing must each show a recovery action. Report any unperformed device checks explicitly.

## Status History

- 2026-12-24 20:55 WIB: Draft
- 2026-12-24 20:55 WIB: Waiting approval
- 2026-12-24 20:59 WIB: Revised: Add Bike Info under Capture
- 2026-12-24 20:59 WIB: Waiting approval
- 2026-12-24 21:00 WIB: Revised: Show full VIN and all received records locally
- 2026-12-24 21:00 WIB: Waiting approval
- 2026-12-24 21:09 WIB: Approved
- 2026-12-24 21:37 WIB: Done
