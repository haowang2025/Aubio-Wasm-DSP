// Convenience JS wrapper around aubio_dsp.js (Emscripten module)
// Usage (Node):
//   const AubioDSPModule = require('./aubio_dsp.js');
//   const { analyze } = await createAubio(AubioDSPModule);
//   const { beats, onsets } = analyze(float32Samples, sampleRate);

async function createAubio(AubioDSPModuleFactory) {
  const Module = await AubioDSPModuleFactory();

  function analyze(samples, sampleRate, {
    hopSize = 512,
    winSize = 1024,
    onsetMethod = 'default',
    tempoMethod = 'default',
  } = {}) {
    if (!(samples instanceof Float32Array)) {
      throw new Error('samples must be a Float32Array');
    }

    const ptr = Module._malloc(samples.length * 4);
    Module.HEAPF32.set(samples, ptr >> 2);

    const ok = Module.ccall(
      'aubio_analyze',
      'number',
      ['number','number','number','number','number','string','string'],
      [ptr, samples.length, sampleRate, hopSize, winSize, onsetMethod, tempoMethod]
    );

    Module._free(ptr);

    if (!ok) return { beats: [], onsets: [] };

    const bLen = Module.ccall('aubio_get_beats_len', 'number', [], []);
    const bPtr = Module.ccall('aubio_get_beats_ptr', 'number', [], []);
    const beats = Array.from(Module.HEAPF32.subarray(bPtr >> 2, (bPtr >> 2) + bLen));

    const oLen = Module.ccall('aubio_get_onsets_len', 'number', [], []);
    const oPtr = Module.ccall('aubio_get_onsets_ptr', 'number', [], []);
    const onsets = Array.from(Module.HEAPF32.subarray(oPtr >> 2, (oPtr >> 2) + oLen));

    // free module-side buffers
    Module.ccall('aubio_clear_results', 'void', [], []);

    return { beats, onsets };
  }

  return { Module, analyze };
}

module.exports = { createAubio };
