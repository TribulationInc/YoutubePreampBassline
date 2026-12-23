// Node-only deterministic checks of the SAME DSP used in the browser worklet.
const assert = require('node:assert/strict');
const path = require('node:path');
// Exercise processor registration and message-driven parameter updates too.
const registered = new Map();
global.sampleRate = 48000;
global.AudioWorkletProcessor = class { constructor(){ this.port = { onmessage: null }; } };
global.registerProcessor = (name, ctor) => registered.set(name,ctor);
const { BasslineDSP, besselCoefficients } = require(path.join(__dirname, '../src/main/resources/bassline-processor.js'));
const Processor = registered.get('youtube-bassline-v1');
assert(Processor, 'AudioWorkletProcessor must be registered');
const processor = new Processor();
processor.port.onmessage({data:{type:'configure',params:{mode:'germanium',hp:130,compression:40}}});
assert.equal(processor.dsp.parameters.mode,'germanium');
assert.equal(processor.dsp.parameters.hp,130);
const outStereo = [new Float32Array(128),new Float32Array(128)];
assert.equal(processor.process([[new Float32Array(128),new Float32Array(128)]],[outStereo]),true);
assert(outStereo[0].every(Number.isFinite) && outStereo[1].every(Number.isFinite));

const sr = 48000;
const n = 128;
function gainAt(coefficients, frequency) {
  const w = 2 * Math.PI * frequency / sr;
  const z1 = {re: Math.cos(w), im: -Math.sin(w)};
  const z2 = {re: Math.cos(2*w), im: -Math.sin(2*w)};
  const complexAbs = (a,b,c) => Math.hypot(a + b*z1.re + c*z2.re, b*z1.im + c*z2.im);
  return coefficients.reduce((result,c) => result *
    complexAbs(c.b0,c.b1,c.b2)/complexAbs(1,c.a1,c.a2),1);
}

// Bessel cutoffs are normalized to the composite -3 dB point.
for (const [kind,fc] of [['highpass',95], ['lowpass',400]]) {
  const response = gainAt(besselCoefficients(kind,fc,sr),fc);
  assert(Math.abs(20 * Math.log10(response) + 3.06) < 0.4,
    `${kind} should be approximately -3 dB at its nominal cutoff: ${response}`);
  const other = gainAt(besselCoefficients(kind,fc,sr), kind === 'highpass' ? 30 : 1600);
  assert(other < .06, `${kind} must attenuate its stopband: ${other}`);
}

function simulate(mode,comp) {
  const dsp = new BasslineDSP(sr);
  dsp.configure({mode,drive:70,hp:95,lp:180,compression:comp,compressorEnabled:true});
  const len = sr * 3;
  const filtered = new Float32Array(len);
  for(let i=0;i<len;i+=n){
    const l = Math.min(n,len-i);
    const input = [new Float32Array(l)];
    const output = [new Float32Array(l)];
    for(let j=0;j<l;j++) input[0][j] = .45 * Math.sin(2 * Math.PI * 50 * (i+j)/sr);
    dsp.process(input,output);
    filtered.set(output[0],i);
  }
  function amplitudeAt(freq){
    const start = sr*2;
    let re=0,im=0;
    for(let i=start;i<len;i++){
      re+=filtered[i]*Math.cos(2*Math.PI*freq*i/sr);
      im-=filtered[i]*Math.sin(2*Math.PI*freq*i/sr);
    }
    return 2*Math.hypot(re,im)/(len-start);
  }
  return {dsp,a50:amplitudeAt(50),a100:amplitudeAt(100),a150:amplitudeAt(150)};
}
const mos = simulate('mosfet',0);
const ge = simulate('germanium',0);
assert(mos.a100 > 0.01, `MOS: 100 Hz harmonics not present (${[mos.a50,mos.a100,mos.a150]})`);
assert(ge.a100 > 0.001, `Ge: 100 Hz harmonics not present (${[ge.a50,ge.a100,ge.a150]})`);
assert(mos.a150 > 0.001, `MOS: 150 Hz harmonics missing (${mos.a150})`);
assert(ge.a150 > 0.001, `Ge: 150 Hz harmonics missing (${ge.a150})`);
assert(Math.abs(mos.a100-ge.a100) > 0.003 || Math.abs(mos.a150-ge.a150) > 0.003,
  'MOS and germanium transfer curves should be different');
const compressed = simulate('mosfet',100);
assert(compressed.dsp.reductionDb > .25, `Optical compression must create gain reduction: ${compressed.dsp.reductionDb}`);
assert(Number.isFinite(compressed.a100));
console.log('DSP checks PASS');
console.table({
  mosfet: {harmonic50:mos.a50,harmonic100:mos.a100,harmonic150:mos.a150},
  germanium: {harmonic50:ge.a50,harmonic100:ge.a100,harmonic150:ge.a150},
  compressed: {gainReductionDb:compressed.dsp.reductionDb,harmonic100:compressed.a100},
});

// Real worklet entrypoint smoke test using a minimal AudioWorklet host shim.
// Ensures the registered processor handles stereo blocks, parameter messages,
// disable/enable of its optical section and silent input without NaN/Infinity.
const fs = require('node:fs');
const vm = require('node:vm');
let registeredName = null;
let ProcessorClass = null;
const sandbox = {
  sampleRate: sr,
  Float64Array, Float32Array, Math, Number,
  AudioWorkletProcessor: class {
    constructor() {this.port = {onmessage: null};}
  },
  registerProcessor(name, processor) {registeredName = name;ProcessorClass = processor;},
};
vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../src/main/resources/bassline-processor.js'), 'utf8'), sandbox);
assert.equal(registeredName, 'youtube-bassline-v1');
assert(ProcessorClass);
const worklet = new ProcessorClass();
assert.equal(typeof worklet.port.onmessage, 'function');
worklet.port.onmessage({data:{type:'configure',params:{mode:'germanium',hp:200,lp:400,compressorEnabled:false}}});
assert.equal(worklet.dsp.parameters.mode, 'germanium');
const twoChannels = [new Float32Array(128),new Float32Array(128)];
const out = [new Float32Array(128),new Float32Array(128)];
for (let i=0;i<128;i++) {
  twoChannels[0][i]=Math.sin(i*2*Math.PI*50/sr)*.5;
  twoChannels[1][i]=Math.sin(i*2*Math.PI*50/sr)*.25;
}
assert.equal(worklet.process([twoChannels],[out]),true);
assert(out.flatMap(x=>Array.from(x)).every(Number.isFinite));
worklet.port.onmessage({data:{type:'configure',params:{compressorEnabled:true,attack:0,sustain:100,compression:100}}});
for(let i=0;i<200;i++)worklet.process([twoChannels],[out]);
assert(out.flatMap(x=>Array.from(x)).every(Number.isFinite));
worklet.process([[new Float32Array(128), new Float32Array(128)]],[out]);
assert(out.flatMap(x=>Array.from(x)).every(Number.isFinite));
console.log('AudioWorklet interface PASS');
