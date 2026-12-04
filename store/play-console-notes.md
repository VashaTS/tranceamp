# Play Console notes: TranceAmp (pl.vashats.tranceamp)

Upload `release/tranceamp-1.1.aab` (versionCode 2, versionName 1.1). Enrol in Play App Signing; the key in
`release/tranceamp-key.zip` is the **upload key** (alias `tranceamp`). It is the same key that signed the 1.0 and 1.1 APKs.

## Store listing basics
- App or game: **App**. Free. Category: **Music & Audio**. Tags: Music, Music players (or similar).
- Texts: `listing-en.md` (default language en-US) and `listing-pl.md` (pl-PL). Both mention that all music is AI-generated.
- Images: `icon-512.png` (512x512, the real adaptive launcher icon), `feature-1024x500.png` (EN) and
  `feature-1024x500-pl.png` (PL), phone screenshots in `screenshots/en/` and `screenshots/pl/` (6 each, 1080x2160, 1:2).
  They are real renders of the 1.1 UI by `ScreenshotTest` (Robolectric, native graphics). The analyzer is fed with PCM decoded from the bundled tracks.
- The listing avoids third-party trademarks (no "Winamp"); it says "2005-style player".
- Privacy policy URL: **https://vashats.github.io/tranceamp/** (GitHub Pages, `docs/index.html`, EN + PL).
  Fallback with the same text: https://github.com/VashaTS/tranceamp/blob/main/PRIVACY.md
- Contact email: sajmon313@gmail.com. Website: https://github.com/VashaTS/tranceamp

## App content
- **Ads:** No ads.
- **App access:** all functionality is available without login. GENERATE optionally uses the user's own Hugging Face token.
  It usually fails without one because of the free GPU quota, and the app explains this. If review asks, say: "Built-in playback needs no access. Generation uses a public third-party AI service with a daily free quota; a free Hugging Face token can be entered in Settings."
- **Target audience:** not designed for children. Choose 13+ or 18+; do not select under 13.
- **News / Government / Financial / Health / COVID:** No.
- **Data safety:** see below.

## Generative AI (AI-Generated Content policy)
- Declare in the questionnaire (if asked) that the app **generates content with AI**: music audio, instrumental only.
- **What the user controls:** only a style (5 presets), a length and, implicitly, a random seed. **The user cannot enter free-text prompts.**
  Every prompt is composed by the app (`TranceStyles.kt`) and always asks for instrumental trance with no vocals. This greatly limits the potential for offensive output.
- **Model:** ACE-Step v1.5 (MIT licence), run on public Hugging Face ZeroGPU Spaces. The built-in tracks were generated with the same model.
- **In-app reporting:** every track has a long-press **"Report track" / "Zgłoś utwór"** action. It explains that the content is AI-generated and offers:
  - Email: opens the mail app to sajmon313@gmail.com with the track details pre-filled.
  - GitHub issue: opens github.com/VashaTS/tranceamp/issues/new, pre-filled with the label `track-report`.
  - Remove/delete: built-in tracks are removed from the playlist; generated tracks are deleted from the phone.
- **Risk to be aware of:** the policy text says users should be able to report "without needing to exit the app". Email and GitHub hand off to another app, which many apps do, but a strict reviewer could object.
  The fix, if it ever comes up, is a small in-app form posting to a report endpoint (for example a Cloudflare Worker). That endpoint would then be a data-collection point and must be added to Data safety. It is not built now.
- The description states clearly that all music is AI-generated.

## Data safety form
Recommended answer: **"No data collected" / "No data shared".** Reasoning for the reviewer:
- The developer operates no server and receives nothing. There are no SDKs besides AndroidX/Media3: no analytics, ads, crash reporting or advertising ID.
- GENERATE sends, at the user's explicit tap, an HTTPS request straight to a public Hugging Face Space.
  The request contains a prompt composed by the app, not the user (style text, length, BPM, key, seed). None of this is user data in Play's categories.
  Hugging Face sees the IP address as any web server does; the app itself does not collect it.
- The optional HF token is a credential the user pastes to use their own Hugging Face quota. It is sent only to `*.hf.space`, at the user's request, as the `x-hf-authorization` header.
  It is stored only on the device and excluded from Android backups (`data_extraction_rules.xml` / `backup_rules.xml`). Play exempts user-initiated transfers to a service the user expects to receive the data.
- Report track opens the user's own email app or browser; the user decides whether to send.
- Security (if asked): all network traffic uses HTTPS. There is no deletion request because no data is collected. Users can delete the token and tracks in the app or by uninstalling.
- *Conservative alternative* if a reviewer insists that the token or prompts count as collected:
  declare **App activity > Other user-generated content** (or **Other actions**) as *collected, not shared*.
  Mark it: processed ephemerally = no; required = no (optional, user-initiated); purpose = **App functionality**; encrypted in transit = yes.

## Content rating (IARC questionnaire)
Category: **Music / Audio** if offered, otherwise "All Other App Types". Answer **No** to:
violence, sexuality, profanity, controlled substances, gambling and horror. User-to-user interaction: **No** (there is no sharing between users).
Location sharing: No. Digital purchases: No. Unrestricted web browsing: No (the only network use is the generation API; the HF and GitHub links open the user's browser).
If asked about **AI-generated content**: yes. It is instrumental music only, produced from fixed app-defined prompts, with in-app reporting.
Expected result: **Everyone / PEGI 3 / USK 0**.

## Permissions
- `INTERNET`, `ACCESS_NETWORK_STATE`: GENERATE only (built-in tracks play offline).
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`: Media3 `MediaSessionService` with `foregroundServiceType="mediaPlayback"`.
- `POST_NOTIFICATIONS`: playback notification. Requested at runtime on Android 13+ the first time the user taps Play or a track. It is asked once, and the app works if it is denied.
- `WAKE_LOCK`: ExoPlayer `WAKE_MODE_LOCAL` keeps playback running with the screen off.
- No location, contacts, microphone, camera or storage permissions. The analyzer reads the decoded audio inside the player, not the microphone.

## Foreground service declaration (Policy > App content > Foreground service permissions)
- Service: `pl.vashats.tranceamp.playback.PlaybackService` (Media3 `MediaSessionService`), type **mediaPlayback**.
- Task type to choose: **Media playback**.
- Text to paste:
  > TranceAmp is a music player. When the user taps Play or a track, the app plays audio with ExoPlayer inside a Media3 MediaSessionService. Users expect the music to keep playing when the screen is off or they switch to another app, as with any music player. The service shows the standard media notification with play/pause/next/previous and lock-screen controls. It requests audio focus and pauses on focus loss or when headphones are unplugged. Media3 moves it out of the foreground when playback is paused. It is only started by a direct user action in the app, its media notification or a Bluetooth/headset media button.
- Impact if not allowed: music would stop as soon as the app leaves the foreground.
- **Video:** record a new one for this app (unlisted YouTube or Drive link). Open TranceAmp, tap a track, show the notification, lock the screen while the music continues, then pause from the notification.

## Release checklist
- New personal developer accounts must run a **closed test with at least 12 testers for 14 days** before production access.
- Release name `1.1`. Release notes:
  - en-US: "Smooth 60–120 fps visualizer in sync with the music. Drag to reorder tracks. Remove built-in tracks from the playlist and restore them in Settings. Report track."
  - pl-PL: "Płynny wizualizer 60–120 kl./s zsynchronizowany z muzyką. Zmiana kolejności przeciąganiem. Usuwanie wbudowanych utworów z listy i przywracanie w Ustawieniach. Zgłaszanie utworów."
- Countries: all, or at least Poland.
- AAB checks done: targetSdk 36, minSdk 24, no native code, `foregroundServiceType=mediaPlayback` declared, `POST_NOTIFICATIONS` requested at runtime, the HF token excluded from backups, R8 minify on.
