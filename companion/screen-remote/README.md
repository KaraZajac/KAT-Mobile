# Screen Remote 0.14 for Doctor 006

This optional companion is derived from the [Doctor 006 source](../doctor-006/source/kat_pocket_remote/) in this tree under the same [license](../LICENSE). The Android asset is `app/src/main/assets/kat_screen_remote.fap`.

The official companion remains at its original path. The local variant has its own app ID and data directory. It advertises `SCR1` in hello bytes 17–20. The app sends uppercase `Q` only after confirming support. The main loop acknowledges the request when ready and not transmitting, then exits through normal cleanup. Lowercase `q` is unchanged.

## Rebuild

From the repository root in a fresh checkout, use uFBT with the Doctor 006 F7 SDK, API 90.13. Use a new destination directory.

```sh
cp -R companion/doctor-006/source/kat_pocket_remote kat_screen_remote
git apply --directory=kat_screen_remote companion/screen-remote/auto-exit.patch
cd kat_screen_remote
ufbt
```

The output is `dist/kat_screen_remote.fap`. The SHA-256 of the bundled build is `10f6bcc38e53e4299db873137c47b34fac5b6edbccfc10e44942effbec40e729`. This identifies this build only.

## Check on hardware

Pair a Flipper at its home screen. Open Flipper → Bluetooth → Connect. Check that Screen works before installing either companion. Install the official companion when prompted, then opt in to the local variant. Open Local Remote, start RX and select Screen. Confirm the system display returns without pressing a physical key. With Official Remote 0.14, press Back on the Flipper when prompted. Check that the top Back button preserves the connection and Disconnect clears it.

![Flipper Screen](../../docs/flipper-screen/screen.png)
