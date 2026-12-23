# ILS Controller (Android)

An Android controller for the **Intelligent Lighting Systems (I.L.S.) LED controller** — the Bluetooth box behind some custom motorcycle headlight DRL / turn-signal setups (developed and tested on a 2018 Yamaha YZF-R6).

## ⚠️ Safety warnings — read first
- **Never write to the DFU service.** The controller exposes a firmware-update (DFU) service; a bad flash can brick it permanently with no recovery. This app never touches it — don't add code that does.
- **Don't run auto-learn casually.** `runningAutolearn` teaches the controller your turn-signal flash rate. Only run it when your signal setup actually changes. It's behind a double-confirm in the app for a reason.
- **Use at your own risk.** This is an unofficial, reverse-engineered controller. Test parked, ignition on, one known command first (e.g. a DRL color preset) and confirm the strips respond before exploring.
- **Check your local lighting laws** before using colored DRLs / animations on public roads. Show modes are for parked/show use in most places.

## Why this exists
The official companion app, **ILS: Connect**, was iOS-only and was **removed from the App Store in November 2026** (it only ever had a handful of ratings). If you own one of these controllers and use Android — or delete the iOS app — you lose control of your lights entirely.

So I captured the protocol: a phone advertised itself as the controller, the iOS app connected to it, and I recorded every command it sent while tapping through the controls. Then I rebuilt the controller for Android. Full protocol notes are in [`PROTOCOL.md`](PROTOCOL.md).

## Install
**Easiest:** download `ils-controller-debug.apk` from the [Releases](../../releases) page, open it on your phone, and allow "Install unknown apps" if prompted. (Debug-signed sideload build; Play Protect may warn about an unknown developer — "Install anyway" if you trust the source.)

**From source:** `./build.sh` — manual aapt2 + javac + d8 + zipalign + apksigner build, no Gradle. Needs JDK 17 and Android platform/build-tools 34; point `TOOLS` in `build.sh` at your SDK location. Pure Java, zero dependencies, minSdk 29 / targetSdk 34. Note: the splash artwork isn't in this repo; the app runs fine without it.

## What it does
- BLE scan/connect (Nordic UART Service), reads settings on connect, logs/parses replies
- DRL + turn-signal color control: hue slider, individual R/G/B/W channel sliders, separate brightness (the iOS app hid brightness and always sent 100), presets, save-as-custom colors per channel
- Live-send: changes stream to the bike as you drag
- Custom DRL rainbow cycle (app-side color streaming) — show-off mode
- Turn-signal / startup / shutdown / hazard animations
- Visualizer (basic/dynamic palettes, animations, frequency) and demo routines with timings
- Advanced signal timings, aux input, mirror settings, raw command box, log view
- Dark (Midnight Carbon) + light (Clean Light) themes, auto-switching with system

## How it works
Plaintext ASCII framing over Nordic UART: `!R;` reads settings, `!W,key:value;` writes them, chunked at 20 bytes with response, queued sequentially. One hard-won lesson baked in: **the firmware ignores section writes sent from the wrong mode**, so every contextual tap sequences `mode:<section>` → settle → command through a frame queue. Details in [`PROTOCOL.md`](PROTOCOL.md).

## Status
v1.5.1, tested on-bike. Some demo routines and secondary tabs are still being polished. Issues/PRs welcome — especially from other owners of this controller.

*Unofficial project, not affiliated with Intelligent Lighting Systems, Inc. or Yamaha.*
