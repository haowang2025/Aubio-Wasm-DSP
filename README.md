# Aubio WebAssembly DSP Engine

This project provides an ultra-lightweight (~62KB) WebAssembly compilation of the world-class [aubio](https://aubio.org/) C library. It allows you to perform highly accurate, real-time Audio Onset (impacts) and Beat Tracking (downbeats) directly in the browser or Node.js without any server-side dependencies.

This engine is actively used as the core DSP module in **AgentBlueprintStudio**, powering zero-latency structural anchor generation for AI video editing agents.

## Features

- 🏎️ **Blazing Fast**: Compiles C to Wasm via Emscripten (`-O3`), analyzing a 3-minute audio track in milliseconds.
- 🪶 **Tiny Footprint**: Only `62KB` `.wasm` file. We stripped heavy dependencies like FFTW in favor of lightweight alternatives (OOURA) specifically for web usage.
- 🎯 **High Precision**: Exposes adaptive thresholds, minimum inter-onset intervals (`minioi`), and algorithms (like `energy` or `hfc`) to filter noise and deliver professional-grade beat mapping.
- 🌐 **Universal**: Works in vanilla JS, Web Workers, Node.js, and modern frameworks (React/Vue/Svelte).

## Usage Example

```javascript
import AubioDSPModuleFactory from './aubio_dsp.js';

// Initialize the Wasm Module
const Module = await AubioDSPModuleFactory({
  locateFile: (path) => path // Point to where your aubio_dsp.wasm is
});

// Allocate memory for audio samples
const samples = new Float32Array([...]); // Your mono float32 audio data [-1.0 to 1.0]
const ptr = Module._malloc(samples.length * 4);
Module.HEAPF32.set(samples, ptr >> 2);

// Run the analysis (returns 1 on success)
const ok = Module.ccall(
  'aubio_analyze_params',
  'number',
  ['number','number','number','number','number','string','string','number','number','number'],
  // Ptr, Length, SampleRate, HopSize, WinSize, OnsetMethod, TempoMethod, Threshold, MinIOI, SilenceThreshold
  [ptr, samples.length, 44100, 512, 1024, 'energy', 'default', 0.15, 0.15, -45.0]
);

if (ok) {
  // Read Beats
  const bLen = Module.ccall('aubio_get_beats_len', 'number', [], []);
  const bPtr = Module.ccall('aubio_get_beats_ptr', 'number', [], []);
  const beats = new Float32Array(Module.HEAPF32.buffer, bPtr, bLen);

  // Read Micro-Onsets (Impacts)
  const oLen = Module.ccall('aubio_get_onsets_len', 'number', [], []);
  const oPtr = Module.ccall('aubio_get_onsets_ptr', 'number', [], []);
  const onsets = new Float32Array(Module.HEAPF32.buffer, oPtr, oLen);

  console.log("Detected Beats (seconds):", beats);
  console.log("Detected Onsets (seconds):", onsets);

  // Free memory
  Module.ccall('aubio_clear_results', 'void', [], []);
}

Module._free(ptr);
```

## Build Instructions (Optional)

If you want to recompile `aubio_dsp.wasm` yourself:

1. Setup [Emscripten SDK](https://emscripten.org/).
2. Clone the `aubio` repository inside this directory.
3. Run the `emcc` build command targeting the C wrapper (`aubio_dsp_wrapper.c`) and the required aubio source files.

## License

This wrapper is licensed under MIT. The underlying `aubio` library is licensed under GNU GPL v3.
