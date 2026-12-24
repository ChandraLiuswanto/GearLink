# GearLink

Experimental Android 12+ telemetry viewer for the Yamaha Gear Ultima Hybrid. Connect to a previously paired CCU over Bluetooth LE to view RPM and save the latest 10,000 records as CSV. Only Bluetooth Connect permission is required.

Test while parked. RPM was observed on one bike. Other fields are provisional and may not match your model. Export before reconnecting, which clears the capture. Keep raw captures private.

## Build

Run `bash build.sh` on Linux with JDK 17, Android SDK platform android-37.0, Build Tools 37.0.0, zip and an Android debug keystore. Adjust the local tool paths at the top of the script as needed. It runs the decoder checks and creates a debug-signed GearLink.apk.

Protocol reference: [OpenYConnect v0.11](https://github.com/maxcodl/OpenYConnect/tree/v0.11). GearLink is independent of Yamaha.
