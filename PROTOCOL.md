# ILS Controller protocol — captured 2026-12-19

Source: clone capture. Phone capture APK advertised as the controller;
iPhone ILS: Connect v1.0.1 connected to it and the owner tapped through
controls (log shared 17:13 ET). Controller: "I.L.S. Controller Ver: 1.1.8",
MAC varies per unit, not bonded, LE only.

## Transport
- Nordic UART Service `6e400001-b5a3-f393-e0a9-e50e24dcca9e`
  - RX `6e400002-...` WRITE / WRITE NO RESPONSE (phone → controller)
  - TX `6e400003-...` NOTIFY + CCCD 0x2902 (controller → phone)
- iOS app enables TX notifications, then writes with response,
  chunked at **20 bytes** per write (long commands split mid-token).
- DFU service `00001530-...` present on real controller — **never write to it**.

## Framing (plaintext ASCII)
- Read settings on connect: `!R;`
- Write setting: `!W,<key>:<value>;`
- Multiple keys in one frame, comma-separated, observed once:
  `!W,mirrorsEnabled:false,mirrorsTurnAssistLightingEnabled:false;`
- Reply format to `!R;` not yet captured (clone couldn't answer; iOS app
  proceeded anyway after the owner echoed `!R;` back). Controller app logs and
  best-effort parses any TX reply (`key:value` pairs split on `;`/`,`).

## Keys and captured ranges
| Key | Values captured |
|---|---|
| mode | road, visualizer, demo, settings |
| drlColor | `R G B W brightness` e.g. `50 255 0 49 100`, `0 0 0 255 100` (white channel + brightness 0–100) |
| tsColor | same 5-number format, e.g. `255 132 0 0 100` (amber) |
| tsAnimation | 1–7 |
| startupAnimation | 1–7 |
| shutdownAnimation | 1–6 |
| hazardAnimation | 1–5 |
| visualizerMode | basic, dynamic |
| basicVisualizerColorPaletteEnabled | true/false |
| basicVisualizerColorPalette | 1–6 |
| basicVisualizerAnimation | 1–2 |
| visualizerFrequency | 1–7 |
| dynamicVisualizerColorPalette | 1–6 |
| dynamicVisualizerAnimation | 1–7 |
| activeDemoRoutine | turnSignalPatterns, startupAnimations, rainbowCycle1, rainbowCycle2, theaterChase1, fireDemo, kittDemo, meteorDemo, null |
| demoTurnSignalPatternsTiming | 200 / 900 / 1500 (ms) |
| demoRainbowCycle1Timing, demoRainbowCycle2Timing | 5 / 200 |
| demoRainbowCycle1ColorPalette, demoRainbowCycle2ColorPalette | 1–6 |
| demoTheaterChase1Timing | 50 / 250 |
| demoFireColorFrontRight/FrontLeft/RearRight/RearLeft | 1–3 each |
| tsOnTime, tsOffTime, sigOnTime, sigOffTime | 50–1500 (ms) |
| auxInputEnabled | true/false |
| auxInputType | 1–2 |
| mirrorsEnabled | true/false |
| mirrorsIdleMode | 1–4 |
| mirrorsTurnAssistLightingEnabled | true/false |
| runningAutolearn | true/false — **danger**: teaches turn-signal flash rate; only when signal setup changes |

Notes: animation/palette numbers are firmware presets; names unknown
(screenshots of iOS screens still outstanding). Colors are RGBW + brightness,
so custom colors and app-side sequencing (streaming drlColor) are possible.

## Mode gating (learned on-bike 2026-12-19, v1.1)
Verified v1.0 on the bike: colors/animations worked, but demo
routines and everything below them in the UI did nothing. In the capture,
iOS always sends `!W,mode:<section>;` before touching a section
(visualizer/demo/settings), and the firmware apparently ignores
section writes made from the wrong mode. v1.1 therefore sequences every
contextual tap as: mode frame → 500ms settle → (visualizerMode frame →
350ms settle →) dependent frame, via a frame-level queue that waits for
each frame's chunk writes to complete. Demo timing/palette/fire taps
also restart the last routine so the change is visible; settings taps
return to `mode:road` afterwards; colors stay bare in road/settings
(they worked) but return to road first from demo/visualizer. Explicit
"▶ Activate Demo" / "▶ Activate Visualizer" buttons send the mode
sequence alone (plus last routine / current visualizer submode).

## UI names from iOS screenshots (2026-12-19)
- Startup 1–7: Ramp Up, Wipe In/Out, Look, Blink, Wink, Stepped Wipe, Rainbow Wipe
- Shutdown 1–6: Ramp Down, Wipe In, Wipe Out, Stepped Wipe, Look, Wink
- Hazard 1–5: Standard, Strobe (L+R), Strobe, Chunk, Wipe
- Visualizer palettes 1–6: Rainbow, Sunset, Ocean, Pina Colada, Sulfur, No Green
- Frequency 1 = 63 Hz (2–7 names unknown); Basic animation includes Volume Meter (position unknown); Dynamic includes Pulse (position unknown); TS animation current Double Pulse (position unknown)
- Theater Chase 2 exists in iOS UI; command not captured, not guessed.
