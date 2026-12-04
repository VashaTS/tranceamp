# TranceAmp

A 2005-style (Winamp-era / Y2K chrome) Android player for AI-generated **instrumental trance**.

* Ships with 5 pre-generated trance tracks (playable fully offline).
* **GENERATE** asks the open-weights **ACE-Step v1.5** music model (MIT licence) running on a public
  Hugging Face ZeroGPU Space to compose a new instrumental track (uplifting, progressive, psytrance,
  tech trance or melodic; 1:30 – 3:00). The result is saved in app storage, gets an evocative name
  and is added to the persistent playlist.
* Media3/ExoPlayer playback with background service, media notification and lock-screen controls.
* Segmented spectrum analyzer / oscilloscope fed from the decoded PCM (no microphone permission).
* Rename / delete generated tracks (long-press), shuffle, repeat, tap the clock for remaining time.
* English UI + Polish translation.

## How generation works

The app speaks the Gradio queue protocol directly over HTTPS (same as `@gradio/client`):

1. `GET /config` → find the `generation_wrapper` dependency (fn_index, trigger id, hidden State inputs).
2. `GET /gradio_api/info` → ordered parameter list; values are matched by label and the server
   defaults fill everything else, so small UI changes on the Space don't break the app.
3. `POST /gradio_api/queue/join`, then read the SSE stream `GET /gradio_api/queue/data`
   (`estimation` → queue position/ETA, `process_starts`, `process_completed`).
4. Download the resulting MP3 into `files/tracks/`.

Primary endpoint: `https://ace-music-ace-step-v1-5.hf.space` (official ACE-Music Space).
Fallback (only when the primary API changes or errors): `https://victor-ace-step-jam.hf.space`
(`/generate`, returns WAV which is re-encoded to AAC on the phone).

### Quota (important)

ZeroGPU Spaces are free but rate-limited per Hugging Face user (or per IP when anonymous). The
Space reserves ~180 GPU-seconds per call, while the anonymous pool is ~120 s/day, so **anonymous
generation normally fails with a quota message**. Paste a free Hugging Face *read* token in
Settings: a free account gets its own daily quota (in practice ~3 runs/day because of the free-tier
runs limit); PRO gets far more. The token is stored only on the phone and sent only to `*.hf.space`
(header `x-hf-authorization`, as `gradio_client` does).

## Bundled tracks

Generated on 2026-12-04 with ACE-Step v1.5 `acestep-v15-turbo` (DiT-only, 8 steps, ode, shift 1.0)
running locally on CPU, because the ZeroGPU anonymous quota of the build machine was exhausted.
Prompts, seeds and BPM are recorded in `app/src/main/assets/tracks/tracks.json` and `tools/`.
Encoded as Ogg Opus 128 kbps.

## Build

```
JAVA_HOME=/path/to/jdk17 ./gradlew :app:testReleaseUnitTest :app:assembleRelease
# live end-to-end test against the real Space (optional HF_TOKEN in env):
./gradlew :app:testReleaseUnitTest --tests '*EndToEnd*' -De2e=true
```

Signing reads `keystore.properties` (git-ignored). Without it the release build is unsigned.

## Licences

* App code: © Szymon Marciniak.
* ACE-Step v1.5 weights: MIT. Generated audio is yours to use.
* Fonts: VT323 and DSEG7 Classic, SIL Open Font License 1.1 (see `third_party/`).
