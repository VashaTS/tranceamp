# TranceAmp

A 2005-style (Winamp-era / Y2K chrome) Android player for AI-generated **instrumental trance**.

* Ships with 5 pre-generated trance tracks (playable fully offline).
* **GENERATE** asks the open-weights **ACE-Step v1.5** music model (MIT licence) running on a public
  Hugging Face ZeroGPU Space to compose a new instrumental track (uplifting, progressive, psytrance,
  tech trance or melodic; 1:30 – 3:00). The result is saved in app storage, gets an evocative name
  and is added to the persistent playlist.
* Media3/ExoPlayer playback with background service, media notification and lock-screen controls.
* Segmented spectrum analyzer / oscilloscope fed from the decoded PCM (no microphone permission),
  synchronised to the audible position and animated on vsync (60–120 fps).
* Drag the ≡ handle to reorder any track (built-in too); the order is saved.
* Long-press a track: built-in tracks can be *removed from the playlist* (the audio stays in the
  app; Settings › *Restore built-in tracks* brings them back), generated tracks can be renamed or
  have their *file deleted* from the phone. Every track has *Report track* (email / GitHub issue),
  as required for AI-generated content on Google Play.
* Shuffle, repeat, tap the clock for remaining time.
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

| # | Title | Style | BPM | Shipped length |
|---|-------|-------|-----|----------------|
| 1 | Crystal Horizon | Uplifting | 138 | 2:44 (164.5 s; generated at 170 s, trimmed with a 3 s fade-out to remove an unclear sound in the tail) |
| 2 | Midnight Meridian | Progressive | 132 | 2:55 |
| 3 | Neon Cathedral | Tech trance | 136 | 2:40 |
| 4 | Solstice over Ibiza | Melodic | 128 | 2:45 |
| 5 | Halcyon Drive | Psytrance | 142 | 2:40 |

`tools/bundled_jobs.json` lists the *generation* durations (Crystal Horizon: 170 s); the lengths
above are the files actually shipped in the APK.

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

## Google Play materials

* `store/`: listing texts (EN/PL), icon, feature graphics, real UI screenshots, Play Console notes.
  Regenerate screenshots: `SCREENSHOTS=1 SHOT_DIR=$PWD/store/screenshots/en ./gradlew :app:testReleaseUnitTest --tests '*ScreenshotTest.en*'`
* Privacy policy: https://vashats.github.io/tranceamp/ (`docs/index.html`, deployed by `.github/workflows/pages.yml`; same text in `PRIVACY.md`).
