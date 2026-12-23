# Bassline DSP / UI — implementation record

## Scope and non-regression

Only the **SUB** band routes through `BasslineStage`. The original XOver band filter, disconnect switch and volume remain in their former relative positions before/after the Bassline stage, respectively. LOW, MID, HIGH, Delay and Dub Siren are not reimplemented. With Bassline HARMONICS off, SUB traverses the clean path at unity gain by default.

The upstream original SUB cutoff is controlled in the original Settings panel (default Sub/Low 100 Hz). Set it to 70 Hz there if desired. Bassline harmonic HP/LP are **not** the original crossover filters.

## Audio graph

- `audio/preamp/XOver.scala`: creates exactly one Bassline stage between original SUB filter and SUB on/off/fader.
- `audio/preamp/BasslineStage.scala`: a clean SUB gain and independently controllable SUB INPUT gain; the latter connects to an `AudioWorkletNode` after runtime module load; wet output goes through DIST LEVEL, wet analyser, summing node and mix analyser.
- `resources/bassline-processor.js`: nonlinear stage (4× shaping + 49-tap anti-alias decimator), Bessel 4th-order HP and LP (two SOS per filter), LDR-like optical compressor (RMS detector, soft knee, fixed ratio, two-speed memory-dependent response), linked stereo gain reduction.
- `dom/BasslineInjector.scala`: hardware style switches, faders and one DRIVE rotary, true two-needle monitor. Initial values and all changes are persisted in `BasslineState`.
- `project/ChromeBundlerPlugin.scala`: includes and exposes `js/bassline-processor.js` as a Web Accessible Resource in Manifest V3.

## Numerical design details

**Bessel:** Texas Instruments fourth-order 3 dB-normalized lowpass section factors `1.4192 / 1.5912` and Q `0.5219 / 0.8055`. For the highpass the factors are inverted by analog frequency transformation. Each stage uses a prewarped bilinear transform. Coefficients are recalculated once each 128-sample block with a 0.18 per-block transition smoothing. The filter is not a 24 dB hard cutoff.

**Clipping:** High-headroom (non-inverting) op-amp-inspired stage drives an asymmetric MOSFET-like curve or opposing germanium-diode-like soft clip. At the moment their parameters are listening/design approximations. There is no simulation of actual transistor parasitics, thermal response, bias supply, or diode I/V current network.

**Optical compressor:** stereo-linked RMS-inspired detector (`~8 ms` power smoothing); compression target 4:1 with `9 dB` soft knee. The Compression macro combines lower threshold, greater reduction, and modest makeup. Attack (approx 3–153 ms) and Sustain (nominal 120–1920 ms) control independent attack/release time constants. The simulated light memory modifies release based on prior gain reduction. The wet signal still passes through the worklet when compression is disabled, retaining the signal path's latency.

**Meter:** `AnalyserNode` before the original SUB fader tracks clean+wet and another post-wet fader tracks distorted-only. Their RMS sample window is 1024 frames, smoothed visually; scale is illustrative dBFS, not a calibrated 300ms analog VU specification.

## Open verification / potential next iterations

1. Run `sbt chrome` with an sbt/JDK environment capable of resolving the old upstream dependencies; adjust compatibility errors if required. The current packaging is a source-only deliverable, not a compiled extension.
2. Load the unpacked extension in a current Chrome/Chromium browser, verify `AudioWorklet.addModule` under extension isolation/CSP and observe the DSP status text. The extension may need changes for newer YouTube DOM selectors.
3. Play a known audio reference and verify the sum exactly matches upstream in bypass. Check for clicks on enabling the wet branch, and phase/latency around the wet harmonic crossover region.
4. Capture FFT sweeps at 40, 50, 60, 70 Hz fundamental and show energy at 80–210 Hz. Confirm expected changes in second/third harmonic when switching MOSFET/germanium.
5. Measure processing CPU and glitches at 44.1/48/96 kHz; tune oversampling/filter optimization as needed.
6. Tune/measure a real LDR/op-amp compressor or diode network if authentic transfer/envelope curves are desired.
7. Validate accessibility, slider touch support and meter legibility in YouTube dark mode/mobile watch layouts.

## Verification performed

`node tools/test-dsp.js` passed checks for Bessel cutoff/stopband response, MOSFET and germanium-generated harmonics, compressor gain reduction, and the actual AudioWorklet registration/stereo block interface. A browser integration smoke test was attempted, but Chromium returned `ERR_BLOCKED_BY_ADMINISTRATOR` for local HTTP and `file:` pages in this environment. The source build cannot currently be executed here because sbt and its dependency cache are unavailable and network resolution is restricted. This is not a published extension or a verified Chrome release.

## Versioning and attribution

The original upstream `LICENSE` was not modified. The upstream project name, upstream links, Scala namespace and behavior of the original sections were intentionally preserved. This is an external source snapshot, **not** a GitLab branch and not a published browser extension.
