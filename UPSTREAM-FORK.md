# YoutubePreamp — Bassline fork

**Original application:** [YoutubePreamp by Lorenzo Testa](https://gitlab.com/kklorenzotesta/youtubepreamp), a Scala.js browser extension for a four-band sound-system preamp. Original copyright and MIT license remain in [`LICENSE`](LICENSE).

This fork adds a parallel **Bassline Harmonic Generator**, inspired by an analog non-inverting op-amp → MOSFET/germanium clipping → fourth-order Bessel filters → LDR optical compressor signal chain. The UI has a Bakelite-style dark chassis, ivory meter face and green/red printing inspired by a Micronta analog multimeter. The screenshot reference is not redistributed.

**Attribution:** the crossover, delay, Dub Siren, browser integration, initial UI and original code belong to Lorenzo Testa and contributors. Bassline DSP, controls and styling are additions to that project; this is not an official upstream release. The existing MIT license is preserved.

## Signal flow

```text
YOUTUBE AUDIO → PREAMP → ORIGINAL 4-BAND CROSSOVER
                           │
           SUB ────────────┼────► Clean gain ──────────────────┐
                           │                                   │
                           └────► SUB INPUT volume             │
                                     │                         │
                            non-inverting op-amp gain          │
                                     │                         │
                            MOSFET / Germanium clipping        │
                                     │                         │
                         Bessel 4th-order HP 95–200 Hz         │
                                     │                         │
                         Bessel 4th-order LP 150–400 Hz         │
                                     │                         │
                         LDR-inspired optical compressor       │
                                     │                         │
                                DIST LEVEL ────────────────────┤
                                                               ▼
                                                     SUB sum / VU monitor
                                                               │
                                                    Existing SUB switch/fader
                                                               │
                                              Original crossover output mix
                           LOW/MID/HIGH remain unchanged ─────┘
```

**Important:** Bessel HP/LP cutoffs are normalized at the composite -3 dB point using fourth-order SOS factors/Q from Texas Instruments' *Active Low-Pass Filter Design*. "24 dB/oct" is the asymptotic slope of each fourth-order filter, not a brick-wall limit. The distorted branch can therefore pass energy below the HP or above the LP at an attenuated level.

## Controls

| Control | Meaning | Default |
|---|---|---:|
| HARMONICS switch | Enables the wet branch (initially off) | OFF |
| CLIPPING switch | MOSFET-like / germanium antiparallel-like curve | MOS |
| OPTICAL COMP switch | Uses / bypasses optical model (same worklet path) | ON |
| SUB INPUT fader | Independent input level **before** op-amp gain | 100% |
| DRIVE rotary | Gain of the op-amp/clipping model | 35 |
| CLEAN fader | Unprocessed SUB level | 100% |
| HIGH PASS fader | 4th-order Bessel HP | 95 Hz |
| LOW PASS fader | 4th-order Bessel LP | 180 Hz |
| ATTACK fader | About 3–153 ms in the optical control path | 35 |
| SUSTAIN fader | About 120–1920 ms, plus dynamic LDR memory | 55 |
| COMPRESSION fader | Linked threshold/makeup/reduction amount; knee & ratio fixed | 35 |
| DIST LEVEL fader | Post-compressor output before clean sum | 45% |

The analog models are **behavioral approximations**, not a circuit-level MOSFET, germanium diode or photocell emulation. The LDR model has a fixed 9 dB soft knee, a 4:1 target ratio, a macro mapped to threshold -6 to -42 dB and up to +6 dB makeup gain, with memory-dependent release. More faithful component modelling would require a schematic or measurements.

The **two-needle meter** reads the pre-existing SUB after clean/wet summation (dark/ivory needle) and the DIST level after compression (red needle) using `AnalyserNode`, not made-up values. Needle values use a dBFS-oriented RMS scale, not a calibrated hardware VU standard.

## Build / installation

The upstream build is retained: Scala 2.13.6 / Scala.js 1.6.0 / sbt and Java (upstream documentation specifies Java 8). The Windows bootstrap uses JDK 11 and detects sbt in both Program Files locations:

```powershell
.\setup-bassline-fixed.ps1 -Build
```

This runs the DSP checks and packages the extension in `target/chrome`. With a working compatible JDK and sbt:

```sh
sbt chrome
# Chrome unpacked extension: target/chrome
# optional: JS_ENV=production sbt chrome
```

The custom plugin copies `src/main/resources/bassline-processor.js` to `target/chrome/js/bassline-processor.js` and includes it in `manifest.json` `web_accessible_resources`. It is loaded at runtime via `chrome.runtime.getURL` and `AudioWorklet.addModule`.

In `chrome://extensions`: enable Developer Mode, choose **Load unpacked**, select `target/chrome`, then open a normal YouTube watch page. No publishing to the Web Store is implied.

### Safety and compatibility

- DSP starts **off**; no load or worklet failure should interrupt the original SUB clean sound.
- The DSP processor has to load successfully to hear the wet path. Look for `DSP ONLINE`; otherwise `DSP UNAVAILABLE · CLEAN ONLY`.
- Real-time audio can clip at loud source levels, especially when CLEAN + DIST LEVEL + SUB fader are high. Start with conservative levels.
- Only Chrome packaging is wired in this fork; Firefox needs a separate package implementation for the worklet resource.
- The original extension depends on historical versions of Scala/sbt and YouTube DOM selectors; YouTube-side compatibility and Chrome end-to-end operation still need testing.
- The ZIP is a **source snapshot**; it does not include the original Git history. To publish a true history-preserving fork, fork/clone the upstream GitLab repository and apply these changes to that checkout.

## Tests

```sh
node tools/test-dsp.js
```

Checks include Bessel frequency response and harmonic outputs from a 50 Hz signal in both clipping modes, optical gain reduction, and the real AudioWorklet class interface with stereo blocks. These are repeatable unit checks of the DSP module, **not** an assertion that the extension was compiled or played successfully on YouTube.

See [`docs/BASSLINE_ARCHITECTURE.md`](docs/BASSLINE_ARCHITECTURE.md) for implementation choices and verification gaps.

## Upstream

- Project: https://gitlab.com/kklorenzotesta/youtubepreamp
- Original Chrome extension: https://chrome.google.com/webstore/detail/youtubepreamp/mcjbehbddnhmcecicjalhcigjhdccaac
- Original Firefox extension: https://addons.mozilla.org/en-US/firefox/addon/youtubepreamp/
- License: MIT, copyright 2019 Lorenzo Testa, preserved as-is

## Standalone DSP/UI workbench

To exercise the actual `AudioWorklet` and the prototype hardware-style UI without compiling Scala.js:

```sh
python3 -m http.server 8787
# open http://localhost:8787/tools/bassline-lab.html
```

Press **START 50 Hz TEST** (starts a synthetic sine oscillator; use low volume). This exercises the processor actually packaged into the extension and the two `AnalyserNode` needles, but it is not a substitute for an integration test of the Scala.js extension.
