#include <stdlib.h>
#include <string.h>
#include <math.h>

#include "aubio/src/aubio_priv.h"
#include "aubio/src/fvec.h"
#include "aubio/src/onset/onset.h"
#include "aubio/src/tempo/tempo.h"

#ifdef __EMSCRIPTEN__
#include <emscripten/emscripten.h>
#else
#define EMSCRIPTEN_KEEPALIVE
#endif

static float *g_onsets = NULL;
static int g_onsets_len = 0;
static float *g_beats = NULL;
static int g_beats_len = 0;

static void clear_results() {
  if (g_onsets) { free(g_onsets); g_onsets = NULL; }
  if (g_beats) { free(g_beats); g_beats = NULL; }
  g_onsets_len = 0;
  g_beats_len = 0;
}

static void append_float(float **arr, int *len, int *cap, float v) {
  if (*len + 1 > *cap) {
    int newcap = (*cap == 0) ? 64 : (*cap * 2);
    float *p = (float*)realloc(*arr, newcap * sizeof(float));
    if (!p) return;
    *arr = p;
    *cap = newcap;
  }
  (*arr)[(*len)++] = v;
}

static int aubio_analyze_impl(const float *samples, int n_samples, int sample_rate,
                             int hop_size, int win_size,
                             const char *onset_method, const char *tempo_method,
                             float onset_threshold, float onset_minioi_s,
                             float silence_db) {
  clear_results();
  if (!samples || n_samples <= 0 || sample_rate <= 0) return 0;
  if (hop_size <= 0) hop_size = 512;
  if (win_size <= 0) win_size = 1024;

  if (!onset_method) onset_method = "default";
  if (!tempo_method) tempo_method = "default";

  aubio_onset_t *onset = new_aubio_onset(onset_method, (uint_t)win_size, (uint_t)hop_size, (uint_t)sample_rate);
  aubio_tempo_t *tempo = new_aubio_tempo(tempo_method, (uint_t)win_size, (uint_t)hop_size, (uint_t)sample_rate);
  if (!onset || !tempo) return 0;

  aubio_onset_set_silence(onset, (smpl_t)silence_db);
  aubio_tempo_set_silence(tempo, (smpl_t)silence_db);

  if (onset_threshold > 0.0f) {
    aubio_onset_set_threshold(onset, (smpl_t)onset_threshold);
  }
  if (onset_minioi_s > 0.0f) {
    aubio_onset_set_minioi_s(onset, (smpl_t)onset_minioi_s);
  }

  fvec_t *in = new_fvec((uint_t)hop_size);
  fvec_t *out_onset = new_fvec(1);
  fvec_t *out_beat = new_fvec(2);

  int onset_cap = 0, beat_cap = 0;
  int pos = 0;
  
  while (pos < n_samples) {
    for (int i = 0; i < hop_size; i++) {
      int idx = pos + i;
      in->data[i] = (idx < n_samples) ? (smpl_t)samples[idx] : 0.0f;
    }
    aubio_onset_do(onset, in, out_onset);
    if (out_onset->data[0] != 0) {
      smpl_t ts = aubio_onset_get_last_s(onset);
      append_float(&g_onsets, &g_onsets_len, &onset_cap, (float)ts);
    }
    aubio_tempo_do(tempo, in, out_beat);
    if (out_beat->data[0] != 0) {
      smpl_t ts = aubio_tempo_get_last_s(tempo);
      append_float(&g_beats, &g_beats_len, &beat_cap, (float)ts);
    }
    pos += hop_size;
  }
  del_fvec(in); del_fvec(out_onset); del_fvec(out_beat);
  del_aubio_onset(onset); del_aubio_tempo(tempo);
  return 1;
}

EMSCRIPTEN_KEEPALIVE
int aubio_analyze(const float *samples, int n_samples, int sample_rate,
                  int hop_size, int win_size,
                  const char *onset_method, const char *tempo_method) {
  // Backwards-compatible entrypoint: tuned to be less sensitive to noise
  return aubio_analyze_impl(samples, n_samples, sample_rate,
                           hop_size, win_size,
                           onset_method, tempo_method,
                           0.8f, 0.15f, -50.0f);
}

EMSCRIPTEN_KEEPALIVE
int aubio_analyze_params(const float *samples, int n_samples, int sample_rate,
                         int hop_size, int win_size,
                         const char *onset_method, const char *tempo_method,
                         float onset_threshold, float onset_minioi_s,
                         float silence_db) {
  return aubio_analyze_impl(samples, n_samples, sample_rate,
                           hop_size, win_size,
                           onset_method, tempo_method,
                           onset_threshold, onset_minioi_s, silence_db);
}

EMSCRIPTEN_KEEPALIVE int aubio_get_onsets_len() { return g_onsets_len; }
EMSCRIPTEN_KEEPALIVE float* aubio_get_onsets_ptr() { return g_onsets; }
EMSCRIPTEN_KEEPALIVE int aubio_get_beats_len() { return g_beats_len; }
EMSCRIPTEN_KEEPALIVE float* aubio_get_beats_ptr() { return g_beats; }
EMSCRIPTEN_KEEPALIVE void aubio_clear_results() { clear_results(); }
