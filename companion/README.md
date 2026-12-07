# KAT Pocket Remote 0.12 for Flipper Zero

Use the companion when connecting KAT Mobile to a Flipper over Bluetooth. USB OTG reception uses the firmware console directly.

| Installed Flipper firmware | Companion file | F7 SDK API | Matching source |
| --- | --- | --- | --- |
| Unleashed 095 | [Download FAP](unleashed-095/kat_pocket_remote.fap) | 88.26 | [Unleashed source](unleashed-095/source/kat_pocket_remote/) |
| Doctor 006 | [Download FAP](doctor-006/kat_pocket_remote.fap) | 90.13 | [Doctor source](doctor-006/source/kat_pocket_remote/) |

Both files have the same installed name. Pick the row for the firmware already running on your Flipper. Copy that one file to the SD card under **apps/Sub-GHz/**. Open **Apps → Sub-GHz → KAT Pocket Remote**, enable Bluetooth, then open **Flipper → Bluetooth → Find Flipper** in KAT Mobile. For a cable session, exit the companion before starting USB RX.

For simultaneous monitoring, connect an external CC1101 before opening Remote. Connect over Bluetooth, choose which receiver uses AM/OOK or FM/2-FSK, then start RX. Both radios listen on the selected frequency. The paired traces and two-row history show peak RSSI for each interval. A peak on both radios does not identify the modulation. The AM receiver also delivers measured Princeton-style LED pulse frames. KAT Mobile checks their timing while both level plots continue. Swap radios restarts both receivers on the same frequency and begins a fresh trace. Save an event before switching to keep it for comparison.

Earlier builds were used in Princeton LED bench tests. Some companion paths are specific to the bench remote. Support for arbitrary transmitters or other firmware versions has not been verified.

## Long Range Remote RX

Open **Remote** on Android. Enter the TLS broker hostname, port and phone credentials, then tap **Test server**. After the subscription succeeds, **Set up Flipper** becomes available. Open KAT Pocket Remote on the paired Flipper and select it on the phone. **Scan Wi-Fi** lists networks seen by the ESP-AT module. Choose a network, enter its password, and set the internal AM receiver frequency in MHz. Enter the Flipper publisher credentials for first-time setup. Leave both account fields empty to keep an existing device account.

**Save & connect** sends the settings over the paired Bluetooth link. The Flipper joins Wi-Fi and publishes a one-time confirmation through the broker. The phone closes Bluetooth after receiving that confirmation. Subsequent receiver settings changes require being within Bluetooth range again. Right on the Flipper starts a new session with its saved settings. Back stops it.

**Flipper online** is updated by live telemetry. The trace is received signal strength over time on the tuned frequency. A stale status shows the age of the last update. The Princeton LED journal on the SD card stores the Flipper clock time and receive frequency, with one entry per press (a 220 ms quiet interval separates presses). A returning phone requests missing entries from the device, in batches of eight. The phone keeps the entries in a local database and shows the latest 100. **Read SD history over Bluetooth** is also available in setup. Keep the Flipper running for network recovery. A stopped session resumes from the same SD journal on its next start.

Use a TLS broker trusted by the module. Give the phone subscribe access to `kat/home/rx/princeton` and publish access to `kat/home/rx/sync`. Give the device the reverse permissions. These fixed topics are intended for a private broker namespace and a single Flipper. The module remembers the Wi-Fi credentials. The device broker credential is stored on the Flipper SD card in `apps_data/kat_pocket_remote/mqtt.txt`; exclude this file from shared backups. The event log is `apps_data/kat_pocket_remote/presses.bin`.

The phone shows the Wi-Fi network reported by the modem. **Remember this Wi-Fi on my phone** saves a verified network and its encrypted password for reuse. Use **Saved networks** to choose or forget a profile. Forgetting a profile affects this phone only.

**Read SD history** opens a nearby Bluetooth connection even when the broker is disconnected. It checks the SD journal and imports missing records. Tap a Princeton row to inspect the time, frequency and record number; when the same Flipper is online, the phone requests the record from its card over MQTT. New entries also store up to 1.2 seconds of received signal strength ending at detection. Each 50 ms bin holds the strongest RSSI sample measured on the tuned channel. Missing bins remain gaps. The graph and measured minimum and peak travel with the event over MQTT or Bluetooth and stay available on the phone. Older journal entries keep their original details. The detail view distinguishes a local copy from a verified SD response. You can sort the list, remove entries with confirmation and restore them on the phone.

## Building from source

The Android application and Rust core are in the project above this folder. Each companion source folder contains a separate uFBT app. Install uFBT and obtain the F7 SDK archive from the matching [Unleashed firmware release](https://github.com/DarkFlippers/unleashed-firmware/releases/tag/unlshd-095) or [Doctor firmware release](https://github.com/thedoctorz/doctor-firmware/releases/tag/doctor-006). From the selected source folder run the following with the matching archive path:

```shell
ufbt update --hw-target f7 --local "/path/to/firmware-sdk.zip"
ufbt
```

The firmware-specific Bluetooth profile is in remote.c. The source files identify the companion licence as GPL-3.0-or-later. The licence text and SHA-256 checksums for the two supplied binaries are included alongside this file.
