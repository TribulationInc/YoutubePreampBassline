/*
 * Bassline DSP for the YoutubePreamp fork.
 * Copyright (c) 2026 YoutubePreamp Bassline contributors.
 * MIT licensed; retains the upstream project's original LICENSE.
 * This is a behavioral, LDR-inspired model, NOT a measured circuit clone.
 */
(function () {
  "use strict";

  const BESSEL = [
    { factor: 1.4192, q: 0.5219 },
    { factor: 1.5912, q: 0.8055 },
  ];
  const OVERSAMPLE = 4;

  function clamp(value, min, max) {
    return Math.min(max, Math.max(min, Number.isFinite(value) ? value : min));
  }

  // A fourth-order, -3 dB-normalized Bessel response built from two SOS.
  // LP stage f0 = FSF * cutoff; HP uses the frequency-transformed inverse.
  // Each SOS is discretized using a prewarped bilinear transform.
  function besselCoefficients(kind, cut, sr) {
    return BESSEL.map(({ factor, q }) => {
      const frequency = kind === "lowpass" ? cut * factor : cut / factor;
      const k = Math.tan(Math.PI * clamp(frequency, 1, sr * 0.45) / sr);
      const norm = 1 / (1 + k / q + k * k);
      const base = kind === "lowpass" ? k * k * norm : norm;
      return {
        b0: base,
        b1: (kind === "lowpass" ? 2 : -2) * base,
        b2: base,
        a1: 2 * (k * k - 1) * norm,
        a2: (1 - k / q + k * k) * norm,
      };
    });
  }

  function biquad(x, coefficients, state) {
    const y = coefficients.b0 * x + state.z1;
    state.z1 = coefficients.b1 * x - coefficients.a1 * y + state.z2;
    state.z2 = coefficients.b2 * x - coefficients.a2 * y;
    return y;
  }

  function firKernel(length, cutoffCycles) {
    const coefficients = new Float64Array(length);
    const center = (length - 1) / 2;
    let sum = 0;
    for (let i = 0; i < length; i++) {
      const distance = i - center;
      const sinc = distance === 0 ? 2 * cutoffCycles :
        Math.sin(2 * Math.PI * cutoffCycles * distance) / (Math.PI * distance);
      const window = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (length - 1));
      coefficients[i] = sinc * window;
      sum += coefficients[i];
    }
    for (let i = 0; i < length; i++) coefficients[i] /= sum;
    return coefficients;
  }

  // Nonlinearities are evaluated at 4x sample rate; a 49-tap low-pass
  // decimates the result to reduce harmonics folding below Nyquist.
  class NonlinearStage {
    constructor(kernel) {
      this.previous = 0;
      this.history = new Float64Array(kernel.length);
      this.position = 0;
      this.kernel = kernel;
    }

    shape(x, drive, mode) {
      // High-headroom, non-inverting input amplifier driving the clipping cell.
      const amplified = x * (1.4 + 7 * Math.pow(drive, 1.5));
      const opamp = 10 * Math.tanh(amplified / 10);
      if (mode === "germanium") {
        // Opposing germanium junctions. Mismatch introduces gentle asymmetry.
        return 0.78 * Math.tanh(opamp * (opamp >= 0 ? 4.5 : 3.8));
      }
      // An asymmetric MOSFET-like transfer, biased away from the origin.
      return 0.79 * (Math.tanh(opamp * 2.1 + 0.18) - Math.tanh(0.18));
    }

    process(x, drive, mode) {
      const difference = x - this.previous;
      for (let i = 1; i <= OVERSAMPLE; i++) {
        const interpolated = this.previous + difference * (i / OVERSAMPLE);
        this.history[this.position] = this.shape(interpolated, drive, mode);
        this.position = (this.position + 1) % this.history.length;
      }
      this.previous = x;
      let value = 0;
      let offset = (this.position + this.history.length - 1) % this.history.length;
      for (let i = 0; i < this.kernel.length; i++) {
        value += this.kernel[i] * this.history[offset];
        offset = (offset + this.history.length - 1) % this.history.length;
      }
      return value;
    }
  }

  class BasslineDSP {
    constructor(sr) {
      this.sampleRate = sr;
      this.parameters = {
        drive: 35, mode: "mosfet", hp: 95, lp: 180,
        attack: 35, sustain: 55, compression: 35,
        compressorEnabled: true,
      };
      this.hpActual = this.parameters.hp;
      this.lpActual = this.parameters.lp;
      this.hpCoefficients = besselCoefficients("highpass", this.hpActual, sr);
      this.lpCoefficients = besselCoefficients("lowpass", this.lpActual, sr);
      this.kernel = firKernel(49, 0.107); // 4x Fs, comfortably below Fs/2
      this.channels = [];
      this.detectorPower = 0;
      this.reductionDb = 0;
      this.memory = 0;
      this.rmsMeter = 0;
    }

    configure(changes) {
      const p = this.parameters;
      if (changes.mode === "mosfet" || changes.mode === "germanium") p.mode = changes.mode;
      if (Number.isFinite(changes.drive)) p.drive = clamp(changes.drive, 0, 100);
      if (Number.isFinite(changes.hp)) p.hp = clamp(changes.hp, 95, 200);
      if (Number.isFinite(changes.lp)) p.lp = clamp(changes.lp, 150, 400);
      if (Number.isFinite(changes.attack)) p.attack = clamp(changes.attack, 0, 100);
      if (Number.isFinite(changes.sustain)) p.sustain = clamp(changes.sustain, 0, 100);
      if (Number.isFinite(changes.compression)) p.compression = clamp(changes.compression, 0, 100);
      if (typeof changes.compressorEnabled === "boolean") p.compressorEnabled = changes.compressorEnabled;
    }

    ensureChannels(count) {
      while (this.channels.length < count) {
        const makeState = () => ({ z1: 0, z2: 0 });
        this.channels.push({
          shaper: new NonlinearStage(this.kernel),
          hp: [makeState(), makeState()],
          lp: [makeState(), makeState()],
          scratch: new Float64Array(128),
        });
      }
    }

    updateFilters() {
      // Smooth cutoff changes (~15 ms) before recomputing filter coefficients.
      const p = this.parameters;
      this.hpActual += (p.hp - this.hpActual) * 0.18;
      this.lpActual += (p.lp - this.lpActual) * 0.18;
      this.hpCoefficients = besselCoefficients("highpass", this.hpActual, this.sampleRate);
      this.lpCoefficients = besselCoefficients("lowpass", this.lpActual, this.sampleRate);
    }

    opticalGain(samplePeak) {
      const p = this.parameters;
      const sr = this.sampleRate;
      const compression = p.compression / 100;
      const detectorTime = 0.008; // RMS-like sidechain smoothing
      const detectorCoeff = Math.exp(-1 / (detectorTime * sr));
      this.detectorPower = this.detectorPower * detectorCoeff +
        samplePeak * samplePeak * (1 - detectorCoeff);
      const rmsDb = 20 * Math.log10(Math.max(1e-8, Math.sqrt(this.detectorPower)));
      const threshold = -6 - 36 * compression;
      const knee = 9; // dB, intentionally fixed
      const over = rmsDb - threshold;
      let reduction = 0;
      if (over >= knee / 2) reduction = 0.75 * over; // fixed 4:1
      else if (over > -knee / 2) {
        reduction = 0.75 * Math.pow(over + knee / 2, 2) / (2 * knee);
      }
      // Compression = 0 means no reduction, independent of the input level.
      reduction *= compression;
      const attackSeconds = 0.003 + Math.pow(p.attack / 100, 2) * 0.15;
      const sustainSeconds = 0.12 + Math.pow(p.sustain / 100, 2) * 1.8;
      // Simple light memory approximates the two-speed recovery of an LDR.
      const memoryCoeff = Math.exp(-1 / (0.45 * sr));
      this.memory = Math.max(reduction, this.memory * memoryCoeff);
      const releaseSeconds = sustainSeconds * (1 + Math.min(1.5, this.memory / 12));
      const timeConstant = reduction > this.reductionDb ? attackSeconds : releaseSeconds;
      const coeff = Math.exp(-1 / (timeConstant * sr));
      this.reductionDb = this.reductionDb * coeff + reduction * (1 - coeff);
      const makeupDb = 6 * compression;
      return p.compressorEnabled ?
        Math.pow(10, (makeupDb - this.reductionDb) / 20) : 1;
    }

    // Process one native-render quantum. Stereo detector uses linked channels
    // so compression doesn't pull the stereo balance side to side.
    process(input, output) {
      if (!output || output.length === 0) return;
      const count = output.length;
      const length = output[0].length;
      this.ensureChannels(count);
      this.updateFilters();
      for (let ch = 0; ch < count; ch++) {
        if (this.channels[ch].scratch.length < length) {
          this.channels[ch].scratch = new Float64Array(length);
        }
      }
      const drive = this.parameters.drive / 100;
      let maxSquare = 0;
      for (let ch = 0; ch < count; ch++) {
        const source = input[ch] || input[0];
        const st = this.channels[ch];
        for (let i = 0; i < length; i++) {
          let sample = st.shaper.process(source ? source[i] : 0, drive, this.parameters.mode);
          for (let j = 0; j < 2; j++) sample = biquad(sample, this.hpCoefficients[j], st.hp[j]);
          for (let j = 0; j < 2; j++) sample = biquad(sample, this.lpCoefficients[j], st.lp[j]);
          st.scratch[i] = sample;
        }
      }
      for (let i = 0; i < length; i++) {
        let levelSq = 0;
        for (let ch = 0; ch < count; ch++) levelSq += this.channels[ch].scratch[i] * this.channels[ch].scratch[i];
        levelSq /= count;
        const gain = this.opticalGain(Math.sqrt(levelSq));
        for (let ch = 0; ch < count; ch++) {
          const wet = this.channels[ch].scratch[i] * gain;
          output[ch][i] = Number.isFinite(wet) ? wet : 0;
          maxSquare = Math.max(maxSquare, wet * wet);
        }
      }
      this.rmsMeter = Math.sqrt(maxSquare);
    }
  }

  const WorkletBase = typeof AudioWorkletProcessor === "undefined" ? class {} : AudioWorkletProcessor;
  class BasslineProcessor extends WorkletBase {
    constructor() {
      super();
      this.dsp = new BasslineDSP(sampleRate);
      if (this.port) {
        this.port.onmessage = event => {
          if (event.data && event.data.type === "configure") this.dsp.configure(event.data.params || {});
        };
      }
    }
    process(inputs, outputs) {
      this.dsp.process(inputs[0] || [], outputs[0] || []);
      return true;
    }
  }
  if (typeof registerProcessor === "function") registerProcessor("youtube-bassline-v1", BasslineProcessor);
  if (typeof module !== "undefined" && module.exports) {
    module.exports = { BasslineDSP, besselCoefficients, firKernel };
  }
}());
