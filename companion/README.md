# KAT Pocket Remote 0.15 for Flipper Zero

Use the companion when connecting KAT Mobile to a Flipper over Bluetooth. USB OTG reception uses the firmware console directly.

**Pocket RX (0.14).** In Flipper → Bluetooth, start Pocket RX with a paired Flipper. Settings → Flipper Zero → Show unknown protocols controls the filter on the next start. With this off the local journal keeps Princeton timing matches. With it on, it also records unidentified pulse activity above the configured threshold. The SD journal holds the start time, tuned frequency and event type. From 0.15 a matching bench LED event also keeps the measured Princeton LED frames from that press (50 HIGH/LOW intervals per complete frame). Open its row to view pulse timings or export SUB, FOB or JSON. Older entries remain metadata-only. A frame queue overflow leaves the event without an exportable waveform. Open SD history to review events after reconnecting. The phone imports each device, journal and sequence number once. Stop RX before clearing the Pocket history. The regular Signals library and Long RX history are separate.

Closing the Android activity or leaving Bluetooth range leaves reception active while the companion is running. Exiting the companion or restarting the Flipper stops reception. The phone provides separate controls for signal notifications, vibration and the unread summary. Force-stopping the Android app suspends phone alerts until the next launch.

**0.13 streams every receiver's pulses to KAT's decoders, so car keys, gates and every other remote KAT reads arrive over Bluetooth. It also transmits anything KAT builds: Replay, the car buttons and Send next code.** Earlier versions sent only 24-bit LED-style frames and signal levels, so a car key never showed up, and could transmit only the bench LED remote. KAT Mobile tells you on the Flipper tab when the connected Remote is an older one.

| Installed Flipper firmware | Companion file | F7 SDK API | Matching source |
| --- | --- | --- | --- |
| Unleashed 095 | [Download FAP](unleashed-095/kat_pocket_remote.fap) | 88.26 | [Unleashed source](unleashed-095/source/kat_pocket_remote/) |
| Doctor 006 | [Download FAP](doctor-006/kat_pocket_remote.fap) | 90.13 | [Doctor source](doctor-006/source/kat_pocket_remote/) |

Both files have the same installed name. Pick the row for the firmware already running on your Flipper. Copy that one file to the SD card under **apps/Sub-GHz/**. Open **Apps → Sub-GHz → KAT Pocket Remote**, enable Bluetooth, then open **Flipper → Bluetooth → Find Flipper** in KAT Mobile. For a cable session, exit the companion before starting USB RX.

For simultaneous monitoring, connect an external CC1101 before opening Remote. Connect over Bluetooth, choose which receiver uses AM/OOK or FM/2-FSK, then start RX. Both radios listen on the selected frequency, and KAT's decoders read both: an AM/OOK remote is read from the AM receiver and a 2-FSK remote from the FM receiver. The paired traces and two-row history show peak RSSI for each interval. Swap radios restarts both receivers on the same frequency and begins a fresh trace. Save an event before switching to keep it for comparison.

### How the stream works

The Remote squelches on each radio's signal strength. While the RSSI is at or above KAT Mobile's **Flipper peak threshold** (Settings, −65 dBm by default), it sends that radio's pulses, starting 512 pulses before the signal so the preamble is kept. After 80 ms below the threshold it sends a break, and KAT Mobile reports the frames its decoders hold. Lower the threshold to hear weaker remotes. If it is too close to the noise floor, the squelch stays open and noise fills the Bluetooth link.

KAT Mobile asks for the stream (`T`) before it starts reception and drains it (`G`) between signal-level polls. Each reply carries up to 115 pulses. A pulse is a 16-bit word: bit 15 is the level, and bits 0–13 are the duration in µs, or in 32 µs steps when bit 14 is set (for gaps up to 524 ms). The word 0 is a break. KAT Mobile's side is `native/src/mobile_ble.rs`, the Remote's is `kat_stream.h`, and `tests/kat_stream_test.c` checks it on a computer. An older KAT Mobile never asks for the stream, and gets the 0.12 behaviour.

### Transmitting

When no HackRF or USB Flipper is attached, KAT Mobile sends a transmission through the Remote. KAT's core builds it, as it does for those radios. The phone uploads it in 100-byte chunks (`Y`, up to 47 pulses each, 8192 pulses at most) and then asks the Remote to play it (`Z`).

The play request carries the frequency and the preset a USB Flipper's `.sub` would name: AM650 for OOK, FM238 or FM476 for 2-FSK, or a CC1101 register image for any other deviation. The Remote checks the radio and the firmware's region rules, pauses reception, transmits, and resumes reception in the same mode. In Dual RX the external CC1101 transmits.

A long remote takes a few seconds to upload: CAME TWEE, at 3912 pulses, is about 85 chunks. The bench LED lamp's button keeps its own path (`L`).

### Status

Earlier builds were used in Princeton LED bench tests. 0.13 has been checked on a computer. Its stream and transmit code runs in host tests, its replies decode in KAT's core, KAT's transmissions play back exactly as packed, and both builds pass the SDK's API check.

Both builds have also run in [FlipperZeroEmu](https://github.com/KaraZajac/FlipperZeroEmu), on the real Unleashed 095 and Doctor 006 firmware, with an emulated CC1101 module on the header. A script stood in for the phone, speaking this protocol over the emulated Bluetooth, and KAT Mobile's own code decoded and packed. Recordings played to the emulated radios decoded as desktop KAT reads them, from one radio and in Dual RX either way round. Transmissions through either radio matched what KAT built, to 16 µs. It has not yet run on a real Flipper.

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
