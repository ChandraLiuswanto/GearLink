# GearLink

Experimental Android 12+ telemetry viewer for the Yamaha Gear Ultima Hybrid. Pair in Android first, then choose the bike in GearLink. Once GearLink successfully subscribes to a bike’s notifications, Dashboard offers Reconnect for that bike on later launches. GearLink does not scan or connect automatically. It requests only Bluetooth Connect permission.

Test while parked. RPM was observed on one bike; other readings are experimental and may not match your model. The Capture tab keeps the latest 10,000 rows and counts older rows dropped as the buffer fills. You can export after disconnecting, but starting a new connection clears the old capture.

Bike Info can display the full VIN and other identifiers from the current connection. CSV may also contain those identifiers after disconnect. Keep captures and screenshots private. Device history stores only Bluetooth device keys on this phone, outside backups. Forget removes the shortcut without changing Android pairing.

## Build

Run `bash build.sh` on Linux with JDK 17, Android SDK platform android-37.0, Build Tools 37.0.0, zip and an Android debug keystore. Adjust the local tool paths at the top of the script as needed. It runs the decoder checks and creates a debug-signed GearLink.apk.

## Reno15 acceptance checklist

- Check the launcher icon under the available icon masks. Launch with Android animations enabled, then disabled: the launch screen stays black behind the mark, and the needle sweeps only when animations are enabled.
- Increase Android font size. Check that tab labels and controls are readable, all three tabs open, and the screen scrolls without hiding actions.
- While parked, connect and switch through Dashboard, Capture and Devices. Check that Capture still receives records, a fresh zero stays visible, and stale or disconnected Dashboard readings show `—`. Open Bike Info and check that snapshots survive tab changes but clear on disconnect.
- Disconnect and export a capture after accepting the VIN warning. Cancel once to check the capture is still available. Do not share the resulting CSV.
- Reboot. Check that GearLink does not connect automatically and Reconnect selects the last successful bike. Disconnect, forget the shortcut and confirm the bike is still paired in Android.
- Check recovery with Bluetooth off, Nearby devices denied, and the remembered bike unpaired. Each case should offer an Android action to restore access or pairing.

Protocol reference: [OpenYConnect v0.11](https://github.com/maxcodl/OpenYConnect/tree/v0.11). GearLink is independent of Yamaha.
