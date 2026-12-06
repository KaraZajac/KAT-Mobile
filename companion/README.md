# KAT Pocket Remote 0.11 for Flipper Zero

Use the companion when connecting KAT Mobile to a Flipper over Bluetooth. USB OTG reception uses the firmware console directly.

| Installed Flipper firmware | Companion file | F7 SDK API | Matching source |
| --- | --- | --- | --- |
| Unleashed 095 | [Download FAP](unleashed-095/kat_pocket_remote.fap) | 88.26 | [Unleashed source](unleashed-095/source/kat_pocket_remote/) |
| Doctor 006 | [Download FAP](doctor-006/kat_pocket_remote.fap) | 90.13 | [Doctor source](doctor-006/source/kat_pocket_remote/) |

Both files have the same installed name. Pick the row for the firmware already running on your Flipper. Copy that one file to the SD card under **apps/Sub-GHz/**. Open **Apps → Sub-GHz → KAT Pocket Remote**, enable Bluetooth, then open **Flipper → Bluetooth → Find Flipper** in KAT Mobile. For a cable session, exit the companion before starting USB RX.

For simultaneous monitoring, connect an external CC1101 before opening Remote. Connect over Bluetooth, choose which receiver uses AM/OOK or FM/2-FSK, then start RX. Both radios listen on the selected frequency. The paired traces and two-row history show peak RSSI for each interval. A peak on both radios does not identify the modulation. The AM receiver also delivers measured Princeton-style LED pulse frames. KAT Mobile checks their timing while both level plots continue. Swap radios restarts both receivers on the same frequency and begins a fresh trace. Save an event before switching to keep it for comparison.

Earlier builds were used in Princeton LED bench tests. Some companion paths are specific to the bench remote. Support for arbitrary transmitters or other firmware versions has not been verified.

## Building from source

The Android application and Rust core are in the project above this folder. Each companion source folder contains a separate uFBT app. Install uFBT and obtain the F7 SDK archive from the matching [Unleashed firmware release](https://github.com/DarkFlippers/unleashed-firmware/releases/tag/unlshd-095) or [Doctor firmware release](https://github.com/thedoctorz/doctor-firmware/releases/tag/doctor-006). From the selected source folder run the following with the matching archive path:

```shell
ufbt update --hw-target f7 --local "/path/to/firmware-sdk.zip"
ufbt
```

The firmware-specific Bluetooth profile is in remote.c. The source files identify the companion licence as GPL-3.0-or-later. The licence text and SHA-256 checksums for the two supplied binaries are included alongside this file.
