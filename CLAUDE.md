# ToolX — notes for Claude

Personal-use Android toolbox for video and image tasks. README.md covers the tool list, stack and the "adding a tool" steps; this file records the decisions behind them.

## Product decisions

- **Personal use**, installed on the user's and their family's phones, so the APK stays universal (all four ABIs; no abiFilters, decided 2026-11-22). No ads, no paywall, no analytics. The app goes online for two things only: Clean link expanding share short links (user OK'd on 2026-12-08: "u r free to go online … its just my app") and the update check on GitHub (user request, 2027-01-01); files never leave the phone. The only runtime permissions are location (Qibla) and camera (QR scanner), both OK'd by the user on 2026-11-22. The position is kept in local prefs; camera frames are decoded on the phone. Neither is ever sent anywhere.
- **Inspirations:** Tooly (com.yousx.thetoolsapp) provides the structure: a category grid, search, the same screen layout for every tool, offline. Vaux (com.vaux.vaux_editor) provides the video/image tool set. Do better than both: free exports have no watermark and there's no consent-screen nonsense.
- **minSdk 29 (Android 10).** This means no storage permissions: input comes from the system photo picker, output goes through the MediaStore Downloads collection to `Download/ToolX/Video`, `/Image`, `/Audio` and `/PDF` (user request, 2026-11-22: one ToolX folder in Downloads instead of Movies/Pictures/Music). Media there is still indexed, so it shows in the gallery and photo picker.
- **Media3 Transformer plus platform codecs, no FFmpeg.** The former "FFmpeg" tools were built natively on 2026-11-21 (user: "complete all coming soon features"):
  - **Video Reverse** (`video/VideoFrames.kt`): frames via `MediaMetadataRetriever.getFramesAtIndex` in batches of 8 → JPEGs in cache → AVC encoder input Surface in reverse with restamped PTS; audio decoded, reversed, AAC-encoded. Capped at 60 s and 1280 px long side.
  - **Video to GIF** (`video/GifEncoder.kt`): own GIF89a writer, per-frame median-cut palette (`Quantizer`) and `Lzw`; `GifEncoderTest` round-trips LZW with an independent giflib-style decoder.
  - **Convert video**: MP4 only, H.264 or H.265 (`VideoExtrasEngine.supportsSize` warns when no encoder accepts the size: Media3 would silently shrink it, as the emulator's HEVC encoder did to 180×400).
  - **Audio** (`audio/AudioCodec.kt`, `AudioDsp.kt`): decode to 16-bit PCM (≤20 min), then M4A (via WAV + Transformer), WAV, FLAC (MediaCodec, "fLaC" header ensured) or Opus (48 kHz, ≤2 ch, OGG muxer). Noise reduction is spectral gating (FFT 2048, hop ¼, noise profile from the quietest 10%, three passes to bound memory).
  - **Edit tags** uses jaudiotagger 3.0.1 (`TagOptionSingleton.isAndroid = true`) on a cache copy and saves a tagged copy; the original is never touched.
  - Still impossible: MP3 output (Android has no MP3 encoder) and MKV/AVI output. Revisit FFmpeg only if those matter; `ffmpeg-kit` was retired in 2025.
- **Audio input** uses the document picker (`OpenDocument`, `audio/*`), because the photo picker can't show audio. Read access is kept with `takePersistableUriPermission`. Audio output is AAC in `.m4a` (Convert audio can pick WAV/FLAC/Opus), saved to `Download/ToolX/Audio`.
- **Search** (`tools/ToolSearch.kt`, natural language since 2026-12-13: the user wanted "remove back image" → Remove background and "video backward" → Reverse video). Each typed word is stemmed and matched against title, keywords, category and description: exactly, as the start of a word ("back" → background), through a synonym group (photo = image = picture, backward = reverse, shrink = compress, join = merge…), or with one typo for words of 5+ letters. Filler words ("how to", "my") are dropped, and so is a word that matches no tool at all, so one odd word never empties the list; every remaining word must match ("trim pdf" still finds only Crop PDF, via its "trim" keyword). Ranking: title > keywords = category > description, and the word as typed beats a synonym or typo. Synonyms match whole words only, or "photo" → "pic" would find "pick". New synonym groups go in `GROUPS`; avoid words whose stem collides with tool text ("tracking" stems to "track", which matched "audio track").
- **No DI framework** (no Hilt). Keep it simple.
- **Everyday tools** follow Tooly's catalogue: Text, Units, Calculate, General, Finance, Random and Developer categories.
  - Each family is a `ToolModule` object (`tools/<family>/…Tools.kt`) that owns its `Tool` entries and its screens map. `ToolRegistry.modules` lists them, and `ToolXNavHost` falls through to `ToolRegistry.moduleScreen(id)`.
  - Pure logic lives in `TextOps` / `GeneralOps` so it can be unit-tested.
  - Shared form pieces are in `ui/common/Forms.kt`: `NumberField`, `Dropdown`, `DateField`, `ResultCard` (tap a row to copy it), `BigResult`, `ToggleChip`, `ChipRow`, and `fmt`/`money`.
  - These tools compute live as you type. There's no Run button, which matches the "feedback before saving" rule.
- **UI, themes and settings** were redone on 2026-11-21 at the user's request ("I don't like that cyan"; one unique colour per category).
  - **Themes** (`ui/theme/Themes.kt`): an `AppTheme` palette has `accents`, one colour per `ToolCategory` in enum order. Adding a category means adding an accent to *every* theme; `ThemeCatalogueTest` enforces that.
  - **The catalogue:** System, Light, Dark, AMOLED, Material You (API 31+), Nord, One Dark Pro, 10 light themes and 10 dark ones (Catppuccin, Gruvbox, Solarized, Rosé Pine, Everforest, GitHub, Ayu, Tokyo Night, Nord Light, One Light / Mocha, Dracula, Monokai Pro, Kanagawa, Palenight…).
  - **Building the scheme:** `AppTheme.toColorScheme()` builds the whole Material scheme. `secondaryContainer` is a soft tint of the primary colour; the old Teal90 there was the cyan the user disliked.
  - **Readability:** colours are made readable with `readable()`, which nudges them to 3:1 contrast. The tests check every theme: body text ≥ 4.5:1, category colours ≥ 3:1, and category colours distinct from each other.
  - **Category colours everywhere:** `CategoryTheme(category)` wraps every tool screen in ToolXNavHost, so buttons, chips and sliders take the category's colour. Home tiles use `categoryColor` / `categoryContainer`.
  - **Settings** (`core/AppSettings.kt`): SharedPreferences exposed as Compose state, holding the theme id, hidden categories (by enum name) and hidden tools (by id). `ToolRegistry.search` filters hidden items, which also removes them from search. The status-bar icon style follows the app theme, not the phone's setting.
  - **Home** (revised the same day at the user's request) is a `HorizontalPager` with pages Recent, All, then one per visible category; you swipe left and right between them.
    - The chip row mirrors the pager: tapping a chip jumps to its page, and the row auto-scrolls to follow a swipe.
    - The current page is remembered by key, so it survives rotation and categories being hidden.
    - **Recent:** `AppSettings.recordRecent` is called from ToolXNavHost on every tool open. It keeps up to 12, newest first; `pushRecent` is unit-tested.
    - **Search:** the only thing at the bottom (no tab bar). It searches every category and replaces the pager with results while there is text. It sits above the keyboard via the union of the navigation-bar and keyboard insets; padding with both would leave a gap. Back clears it.
    - **Burger menu:** the ☰ beside the title opens a `ModalNavigationDrawer` with Recent, All tools, each category, and Settings. Drawer swipe gestures are on only while it's open, so they don't fight the pager.
    - **Settings** is its own nav route ("settings") with a back arrow.
- **Step-by-step math** (`tools/math/`, module `MathTools`, listed under Calculate) was added 2026-11-21.
  - **Tools:** addition (2–6 numbers), subtraction, long multiplication, long division (remainder, or 1–4 decimal places, stopping early when exact), and fractions (+ − × ÷ with whole and mixed numbers).
  - **`StepMath`** builds a `Worksheet`: lines of cells keyed by column, with marks for carry, struck, borrowed, placeholder, brought-down and answer, plus a carry `group` for colour. It also builds explained `Step`s. `FractionSteps` builds equation chains (`Term.Frac` / `Mixed` / `Text`) like "4 × 3 over 5 × 7 = 12/35".
  - **Layout:** whole numbers only, as in school column methods. Multiplication shows one carry row per multiplier digit above the top number, in that digit's colour, then the partial rows (placeholder zeros greyed) and the addition carries. Long division shows the quotient over the dividend, each "n × divisor" subtraction, and brought-down digits.
  - **Tests:** `StepMathTest` and `FractionStepsTest` check the user's own examples (187 × 54 = 10,098 via 748 + 9,350, and 432 ÷ 15 = 28 r 12 = 28 4/5) plus textbook cases.
  - **More steps** (2026-12-13, user: "fraction simplifier with steps instead of fraction simplifier … same for exponent … same for decimal to fraction"). The old Calculate tools moved into `MathTools` but **kept their ids** (`calc_fraction`, `calc_decimal_fraction`, `calc_exponent`) so Recent and hidden-tool settings still match. The pure logic is in `MoreSteps.kt`, and `FracStep.lines` holds plain working lines. `StepsView` renders any `FracSolution`.
    - **Fraction simplifier:** the GCF comes from prime factors, showing the shared ones; Euclid is used above 10¹². Then divide by the GCF, then the mixed number. The extra rows show the exact decimal with its repeating block in brackets (1/6 = 0.1(6)).
    - **Decimal to fraction:** the digits go over 10ᵏ. Repeating decimals are typed with brackets, 0.1(6), and solved with the 10x trick (100x − 10x = 15). A long typed decimal also shows the nearest fraction with a bottom up to 1,000.
    - **Exponents, Power:** the base can be whole, decimal or a fraction; the exponent can be negative or a fraction (a root, then a power). Results over 40 digits show a digit count plus the full value; beyond ~20,000 digits only m × 10ᵉ is shown.
    - **Exponents, Root:** simplified radicals by grouping prime factors (√72 = 6√2, ∛24 = 2∛3).
  - **Division** is titled "Division with steps" (user, 2026-12-13); its keywords keep "long division", "long" and "long work" for search.
- **Clock time ↔ minutes** (`calc/ClockMinutes.kt`, under Calculate, 2026-12-13): minutes after midnight for "9am", "9:30 pm", "12 AM" (= 0), noon, "21:15" or "2130", and back (past 1,440 rolls into the next day), each with the steps (PM adds 12; h × 60 + m; ÷ 60 with remainder).
- **Shoe size** (`tools/units/ShoeSizes.kt`, module `ShoeTools`, under Units) converts through foot length.
  - **UK/US formulas:** size = 3 × last length (in) − offset, where the last is the foot + 0.5 in. Offsets: UK 25, US men's 24, US women's 22.5, UK kids 12, US kids 11⅔.
  - **Other systems:** EU = 1.5 × (foot + 1.5 cm). Brazil ≈ EU − 2 and Russia ≈ EU − 1. Japan is the foot in cm; Mondopoint, Korea and China are the foot in mm.
  - **Rounding:** EU-style sizes are whole numbers, UK/US go in half sizes. Kids' rows appear only within their range. Checked against a common chart row: 26 cm = UK 7 = US M 8 = US W 9.5 = EU 41.
- **PDF tools** (`tools/pdf/`, a `ToolModule` like the everyday tools) were added 2026-11-21, following iLovePDF's tool list, offline only.
  - **Libraries:** PdfBox-Android 2.0.27.0 does editing (call `PdfEngine.init` first; it's lazy). The platform `PdfRenderer` (pdfium) renders pages; it applies `/Rotate`, so its bitmaps are what the reader sees.
  - **Files:** every operation works on a cache copy (`PdfEngine.localCopy`, keyed by Uri + size). Output goes to `Download/ToolX/PDF` (`MediaKind.DOCUMENT`).
  - **Rotated pages:** all placement goes through `PdfOps.visualToUser` / `cropToUser`, which map "what the reader sees, top-left origin" to PDF user space for /Rotate 0/90/180/270. Stamps use a text matrix rotated by the page rotation, so they come out upright. Keep using these for anything new that places content.
  - **Copying pages** (split, organize, previews) must use `copyPage`:
    - It copies inherited MediaBox, CropBox, Resources and Rotate explicitly.
    - It trims resources to the XObjects and fonts the page draws (`usedResources`). Without that, a text-only split kept a shared 340 KB photo: 353 KB became 1.6 KB.
  - **Previews:** Page numbers and Watermark render the real operation on a one-page copy (`previewPage`). Compress runs every level in the background and shows the real resulting sizes, plus the first page that actually *draws* a re-encoded image. That page is found from its `Do` commands, because pages often list images they never draw.
  - **Redact** rasterizes only the pages with boxes (200 dpi), so their text is truly gone. Text-extraction checks confirmed that.
  - **Repair** retries with a fresh `%PDF` header if PdfBox rejects the original.
  - **Not built yet:** Edit PDF, Scan to PDF, OCR, Compare, Forms. **Impossible offline:** the Office conversions, HTML from a URL, AI summarize and translate, PDF/A.
- **Signal tools** (`tools/general/SignalTools.kt`, 2026-11-22): `GeneralOps.timeline` turns Morse into standard-timing `Pulse`s (dot 1, dash 3, gaps 1/3/7 units; PARIS = 50 units, tested), and `Signal` plays them on the torch (`CameraManager.setTorchMode`, no CAMERA permission), a `ToneGenerator` and an on-screen lamp, timed against the clock so it doesn't drift.
  - **Morse code** sends as beeps, flashlight and/or screen, 5–30 WPM, optional repeat.
  - **SOS signal** repeats SOS on flashlight, a full-screen flash dialog (full brightness on the dialog's own window, since it's the top window; tap or Back stops) and an optional alarm tone on `STREAM_ALARM`. Torch timing was measured on the emulator from CameraService logs: 200/600 ms pulses, 1.4 s between repeats.
- **Flashlight** (`FlashlightScreen` in `SignalTools.kt`): torch on/off, brightness via `turnOnTorchWithStrengthLevel` on Android 13+ when the flash has more than one level, strobe 1–15 Hz (clock-timed, 50% duty, with a seizure warning), or the screen as the light. One `LaunchedEffect` owns the torch, so leaving the screen always turns it off. The full-screen light dialog (`ScreenLight`) is shared with SOS.
- **QR tools** (`tools/qr/`, module `QrTools`, listed under General): ZXing core 3.5.3 makes codes, ML Kit `barcode-scanning` 17.3.0 (bundled model, offline) plus CameraX 1.4.1 scans them. `QrCodes` is pure: payload builders (Wi-Fi with backslash escapes, vCard 3.0, mailto, SMSTO, tel), a parser for those plus MECARD, MATMSG and geo, and `matrix()`. `QrCodesTest` round-trips encoded codes through ZXing's own decoder.
  - Maker: live preview drawn from the BitMatrix, always black on white with a 4-module quiet zone; PNG export ~1024 px.
  - Scanner: needs CAMERA only for live scanning; "Scan from photo" uses the photo picker and works without it. Wi-Fi "Join network" uses `ACTION_WIFI_ADD_NETWORKS` (Android 11+, no permission; the system shows "Save this network?"); Android 10 copies the password and opens Wi-Fi settings.
  - Emulator-tested: a Wi-Fi code saved as PNG and scanned back from the photo (password with `;` intact), the Save-network sheet, the live preview. The virtual room can't show a code, so live decoding needs a real phone.
- **Clean link** (`tools/links/`, module `LinkTools`, under General, 2026-12-08; user asked for a way to strip trackers like `igsh`, `si`, `_r`, `g_ep` before sharing). `LinkCleaner` is pure and works on whole shared text, cleaning every link in it.
  - **Rules:** a global list (utm_*, fbclid, gclid, igsh, mc_eid, …) plus per-site lists. Instagram, Threads, TikTok and Spotify drop *every* parameter (Instagram keeps `img_index`); other sites drop only known trackers, so links keep working. Amazon also loses its `/ref=…` path segment. A "Remove all parameters" chip is there for unknown sites. Kept parameters are copied raw, never re-encoded.
  - **Redirects** (google.com/url, l.facebook.com, l.instagram.com, youtube.com/redirect, …) are unwrapped to the real address.
  - **Short links** (vm.tiktok.com, maps.app.goo.gl, reddit /s/, t.co, …): their code can identify the share, so `ShortLinkExpander` follows their redirects online (manual `HttpURLConnection`, no cookies, mobile Chrome UA so t.co redirects, http upgraded to https). It stops once the address is no longer a short link, because full pages often redirect on to a login screen. Expansion starts 400 ms after typing stops, Share/Copy wait for it, and a failure shows the reason and "Try again". Emulator-checked: vm.tiktok.com → www.tiktok.com/?_r=1 → cleaned; a dead maps.app.goo.gl link shows "answered 404".
  - **Share target:** MainActivity has an ACTION_SEND text/plain filter labelled "Clean link". A share fills `SharedLink.pending` and opens the tool alone on the back stack (`ToolXNavHost(openTool)`), so Back returns to the sharing app. Emulator-checked 2026-12-08: shows in the share sheet as "ToolX · Clean link", cleans an Instagram reel link, flags a TikTok short link, Back leaves ToolX.
- **Qibla** (`QiblaScreen.kt`, pure maths in `Qibla.kt`): great-circle bearing and haversine distance to the Kaaba; the rotation-vector heading is magnetic, so `GeomagneticField` declination converts it to true north. Location asks GPS, fused and network at once and takes the first fix (fused alone at BALANCED skipped GPS on the emulator); last fix < 10 min is reused, and coordinates can be typed in. Checked: London 119.0° / 4,794 km.
- **Blur & pixelate** (`tools/image/BlurScreen.kt`, pure maths in `BlurOps`, 2026-11-22): Blur (3-pass box ≈ Gaussian, one channel at a time to keep memory at three buffers), Pixelate or Black box, on boxes you draw, the background (portrait-style) or people (the selfie segmenter again). Effect size is a fraction of the image's long side, so the preview matches the export; `BlurEngine.render` only processes the mask's bounding box plus a 3×radius margin, with pixel cells aligned to the whole image, and `BlurAndColorTest` checks that this equals processing everything. Export ≤12 MP, PNG stays PNG, otherwise JPEG 95.
- **Color codes** (`ColorCodesScreen.kt`, maths in `ColorMath`): an HSV square and hue bar (HSV is the state, so greys keep their hue), two-way HEX and R/G/B fields, HEX/RGB/HSL/CMYK/0xFF… rows, WCAG contrast for white and black text, a nine-step tint/shade scale, and up to 16 favourites in prefs. The photo-based Image › Color picker is unchanged.
- **Password generator** (Random; `PasswordGen` + `PasswordScreen.kt`): SecureRandom; random characters with at least one of each chosen class and an optional look-alike filter, "easy to type" made-up consonant-vowel words (exact entropy, no word list), or PINs. Strength is shown in bits. Copies are flagged sensitive (`EXTRA_IS_SENSITIVE`) so Android 13+ hides them in the clipboard preview; nothing is stored.
- **Add music** (`tools/video/AddMusic.kt`, pure model and mixer in `MusicMix.kt`; rebuilt 2026-12-13, user: "too bare bone" — wanted several tracks, any part of each on any stretch of the video, overlaps, per-track volume and speed).
  - **Model:** a `MusicClip` is a part of an audio file (`fromMs..toMs`) played at `speed` on the video from `startMs` to `endMs`. If the stretch is longer than one pass, "Repeat to fill" loops the part, otherwise the rest is silent; a shorter stretch cuts it off. A stretch that exactly fits the part stays fitted when the part or speed changes (`MusicTimeline.setPart` / `setSpeed`). Plus volume 0–200%, Keep pitch, 1.5 s fades (halved for short tracks), up to 12 tracks. Clips are saved as strings (`MusicTimeline.encode`).
  - **Audio is mixed by the app, not by Transformer:** `MusicMixEngine` decodes each part once (`AudioCodec.decode` with `startMs`), makes it 44.1 kHz stereo, changes speed (Media3 `SonicAudioProcessor` when keeping pitch, plain resampling otherwise, like a tape), and keeps it as raw PCM in the cache, keyed by `MusicClip.sourceKey`. Decoding runs in the engine's own scope, so a restarted preview doesn't throw away a half-decoded song; `retain` drops unused ones. `MusicMixer.mix` streams the mix in 1 s blocks (summed, then a tanh soft limiter above 0.8 so overlaps don't clip harshly) into a WAV the length of the video. The export is then two Transformer sequences: the video (own sound at its gain, or removed) and that WAV.
  - **Preview** is the same WAV, re-mixed 350 ms after any change: a second ExoPlayer follows the video player's play/pause/seek and is pulled back when it drifts over 120 ms. The timeline is a Canvas: one row per track (stretch faint, heard part solid, repeat marks), playhead; drag a bar to move it, drag elsewhere to scrub.
- **In-app updates** (`core/update/`, user request 2027-01-01: "app itself checks for newer application version on github and gives prompt to update"). `Release.kt` is pure (`UpdateRules`: parse, version compare, when to check and prompt); `Updater` does the work; `ui/common/UpdateDialog.kt` is the prompt.
  - **Check:** GitHub's `releases/latest` API without a token (the repo is public; making it private would break updates), on app open, at most every 6 h; failures stay silent. Settings has an on/off switch and "Check now". Debug builds never check by themselves, because their signature differs.
  - **Prompt:** only on Home and Settings, never over a tool. Update / Later (24 h) / Skip (this version). A release whose APK isn't attached yet doesn't prompt and doesn't use up the 6 h, since the GitHub build takes several minutes.
  - **Download:** the system `DownloadManager`, so it survives leaving the app, into the app's external files dir. The file is checked against GitHub's size and SHA-256, and deleted once the new version runs.
  - **Install:** a `PackageInstaller` session (permission REQUEST_INSTALL_PACKAGES, no FileProvider). Android shows "allow from this source" the first time and always its own confirmation, and refuses another signing key.
  - **For releases:** the tag must be a plain version like 1.4.0 (it is compared with `versionName`), and the release notes are shown in the prompt. Versions up to 1.3.0 have no updater, so those phones need one last manual install.
- **Profit calculator** (`fin_profit`, Finance, 2027-01-01, "profit calculator monthly yearly"): Business (price, cost, items sold per day/week/month/year, monthly expenses, tax on profit only; margin, markup, break-even) and Savings or deposit (amount × yearly rate, paid out, less tax). A year is 365 days or 52 weeks.
- **Video stitching** was asked for and is already Video › Merge (one after another, reorder, up to 20 clips); the user confirmed that covers it (2026-11-22).
- **Deliberately not built (user confirmed, 2026-11-21):** Currency and a "Sound" unit converter. Also no stopwatch or timer (2026-11-22: "clock apps can do that"), and no Islamic tools besides Qibla (2026-11-22: no prayer times, Hijri dates, tasbih or zakat). The Lucky wheel's upside-down labels are accepted as they are.
- **Background removal** (`tools/image/BackgroundEngine.kt`, `MaskOps.kt`, `BackgroundScreens.kt`) uses ML Kit **selfie** segmentation with the *bundled* model (~4.5 MB).
  - It runs on the device and finds **people only**. The Subject Segmentation API was rejected because Play services downloads its model.
  - **Network and ML Kit:** INTERNET is allowed (only for Clean link and the updater), but ML Kit's bundled data-transport library (CCT backend) would upload usage logs. `res/xml/network_security_config.xml` gives its log hosts (firebaselogging*.googleapis.com, play.googleapis.com, …) an empty `<trust-anchors />`, so every TLS handshake to them fails. ACCESS_NETWORK_STATE stays stripped with `tools:node="remove"`. Keep both. Verified on the emulator 2026-12-08, two layers: (1) with ACCESS_NETWORK_STATE stripped, a QR scan from a photo only logs "Error scheduling event … has ACCESS_NETWORK_STATE" and no upload job exists; (2) a throwaway build that granted it queued FIREBASE_ML_SDK events, and `adb shell cmd jobscheduler run -f com.toolx.app <id>` made CctTransportBackend fail on firebaselogging.googleapis.com with "Trust anchor for certification path not found". To repeat that check, read the job id from `dumpsys jobscheduler` (JobInfoSchedulerService).
  - The model runs once per photo, on the 2048 px working copy. The confidence map is turned into alpha with a smoothstep (the Edge and Softness sliders). The export scales that mask up to full resolution, capped at ~12 MP.
  - **Edge refinement:** the model's mask is coarse (256² inside), so on a real photo it overshot shoulders by 15–20 px into the background. `BackgroundEngine.refine` runs a fast *colour* guided filter (`MaskOps.guidedCoefficients` / `applyGuided`).
    - Settings: radius = side / 32 at ≤640 px, and eps 1e-3. At eps 1e-4 white flecks appeared in hair, and 2e-3 was no better on the shoulders.
    - Where the raw model confidence is below 0.05, refinement output is forced to 0, because otherwise it created stray specks in the background.
    - It removes most overshoot, but can't separate same-colour neighbours (navy suit against a navy flag). A matting model would be the next step.
  - **Passport photo:** `MaskOps.findHead` reads the head from the silhouette alone.
    - The crown is the first row of a solid run (≥3% of the height), so specks above the hair are skipped.
    - The chin is the narrowest row of the first real dip after the head. That dip must be ≥12% narrower than the head and come after ≥0.8× the head width in height.
    - Fallback: chin = top + 1.3 × head width.
    - Shoulders widen gradually, so the first version (a "much wider than the head" test) framed the whole body. The tests cover sloping shoulders and stray blobs.
    - `passportCrop` sizes the crop so the head fills each preset's `headFraction`. The crop box draws a dashed oval head guide, and the user adjusts by dragging.
  - Output is 300 dpi (35×45 mm = 413×531 px). The optional 4×6 in sheet (1800×1200) uses 2 mm gaps, unless butting the photos together fits more copies (2×2 in: 6 instead of 2).

## Live previews (design to keep consistent)

- **Images** (`tools/image/LivePreview.kt`): decode once at a capped size (longest side 2048 px), then on each option change wait ~150 ms and re-encode that copy in the background. Show the *encoded* result, so artifacts are visible, plus an estimated output size. When the output is larger than the preview, the size is extrapolated by pixel count and shown with `≈`. Long-press shows the original.
- **Video compress** (`tools/video/CompressPreview.kt`): each quality chip shows an instant size estimate (bitrate × duration). On a preset change, it waits ~0.5 s and then encodes a 3-second sample from the middle of the video with the exact export settings. The sample loops and can be toggled against the original, and its measured size refines the estimate. Samples live in the cache dir and are deleted when replaced or when leaving the screen. Sampling pauses during the real export.
- **Crop** (`tools/image/CropEditor.kt`): the crop box is a normalized `CropRect` (0..1), so it maps onto the working copy, the full decode and a downsampled decode alike. Corner drags keep the opposite corner fixed and enforce ratios in *pixel* space. The output estimate crops the working copy and reuses `renderPreview`.
- **Speed and volume** preview live in the player (`ui/common/Playback.kt`): `PlaybackParameters` handles speed and pitch, and `LoudnessEnhancer` handles boosts above 100%. Exports use the matching Media3 processors: the speed-changing effect pair, `SonicAudioProcessor` for pitch, and `ChannelMixingAudioProcessor` for gain.
  - **Gotcha:** Media3's speed-changing processor shifts pitch along with speed, like a tape. To keep pitch, `MediaExport.speedEffects` appends a Sonic `setPitch(1/speed)`. Video Speed always keeps pitch, to match the preview.
- **Full-width sliders** use `Modifier.systemGestureExclusion()`. Their end handles sit in the system Back-gesture zone, and dragging them used to leave the screen.
- **Video Crop & rotate** grabs a middle frame (`VideoEngine.frameAt`, rotated to display orientation) and reuses the image `CropCanvas`. The export applies the rotation first, then the crop in rotated coordinates. Media3 rotates counter-clockwise, and `Crop` uses NDC with y pointing up.
- **Merge** fits every clip into the first clip's resolution with `Presentation` (letterbox) and forces an audio track so silent clips work.
- Compression bitrate is capped at 90% of the source bitrate, so output can never be larger than the input.
- New tools should follow the same idea: give the user feedback before saving, using cheap proxies instead of full re-encodes.

## Build / environment

- AGP 8.7.3, Kotlin 2.1.0, Gradle 8.11.1, Compose BOM 2024.12.01, Media3 1.5.1, CameraX 1.4.1.
- **Run Gradle on JDK 21** (Android Studio's bundled JBR). Gradle 8.11.1 does not support Java 25. Upgrading to Gradle 9 would also require upgrading AGP, so upgrade the whole toolchain together, deliberately.
- **Signing and releases** (2026-11-22): release builds are signed with a permanent key, `D:CodeToolX-signing	oolx-release.jks` (alias `toolx`), outside the repo. Locally `app/build.gradle.kts` reads it from the git-ignored `keystore.properties`; on GitHub from the secrets KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD (values in `D:CodeToolX-signingGITHUB-SECRETS.txt`). Without a key it falls back to the debug key with a warning. Never regenerate the key: phones only accept updates signed with the same one.
  - `.github/workflows/release.yml` runs when a GitHub release is published (or by hand with a tag): JDK 21 + Gradle 8.11.1, `assembleRelease` with VERSION_NAME from the tag (minus "v") and VERSION_CODE = 100 + run number, checks the certificate is CN=ToolX, then attaches `ToolX-<tag>.apk` to the release.
- **Release (R8):** `proguard-rules.pro` has `-dontwarn` for `com.gemalto.jp2` (PdfBox's optional JPEG 2000 codec) and `java.awt` / `javax.imageio` / `javax.swing` (jaudiotagger's desktop artwork code). Without them R8 fails with "Missing classes". It also keeps `org.jaudiotagger.**` and `com.tom_roush.pdfbox.**` whole, because both use reflection. The release APK was checked on the emulator on 2026-11-21: Edit tags read tags and a cover, and PDF to text extracted text.
- There are no `gradlew` scripts checked in. For a command-line build, use the Gradle 8.11.1 distribution Studio downloaded (`~/.gradle/wrapper/dists/gradle-8.11.1-bin/*/gradle-8.11.1/bin/gradle`), with `JAVA_HOME` set to the JBR, and run `gradle --console=plain :app:compileDebugKotlin`.
- On the laptop, Android Studio's bundled JBR (`D:\installation\Android Studio\jbr`) is **Java 25**, so it can't be used. Use `C:\Users\anama\.jdks\jbr-21.0.11` as `JAVA_HOME`.
- Development has happened on Windows machines where git, a JDK or the Android SDK may not be on PATH. Check before assuming any of them is there.
  - The laptop has Git for Windows 2.56.1 (`C:\Program Files\Git\cmd`) since 2026-11-21. A shell opened before that install needs its PATH reloaded from the registry.

## Testing on the emulator

Files dragged onto the emulator land in `/sdcard/Download/`, but the photo picker won't see them until MediaStore rescans:

```
adb shell content call --method scan_volume --uri content://media --arg external_primary
```

(In Git Bash, `export MSYS_NO_PATHCONV=1` first, so device paths aren't rewritten.)

## Status

- **Built:**
  - Video: Trim, Compress, Mute, Extract audio, Volume, Speed, Crop & rotate, Split, Merge.
  - Audio: Trim, Cut, Merge, Speed, Volume.
  - Image: Resize, Compress & convert, Rotate & flip, Crop, Remove background, Passport photo.
  - PDF (16): Merge, Split, Compress, Organize, Rotate, Crop, PDF to JPG, Images to PDF, PDF to text/Markdown, Page numbers, Watermark, Sign, Redact, Protect, Unlock, Repair. All were export-tested on the emulator (see TESTING.md).
  - Everyday tools (2026-11-21): 16 text, 12 unit, 12 calculation (Clock time ↔ minutes added 2026-12-13; three moved to step-by-step math), 15 general (9 + SOS, Qibla, Flashlight and the two QR tools, 2026-11-22; Clean link, 2026-12-08), 5 finance (Profit calculator added 2027-01-01), 5 random and 1 developer.
    - All 58 were opened on the emulator with no crashes.
    - Spot-checked results: EMI, unit values, Roman numerals, number to words, base conversion, fraction, prime, factorial, and the wheel winner matching the pointer.
    - Compass, Level and Ruler need a real phone to judge accuracy.
    - The Ruler has no calibration slider (removed 2026-11-22 at the user's request, as other ruler apps have none). It uses the panel's `ydpi`, falling back to `densityDpi` when `ydpi` looks bogus.
  - Former "Soon" tools (2026-11-21): Video Reverse, Video to GIF, Convert video, Add music, Watermark video; Audio Convert, Reverse, Noise reduction, Edit tags; Image Round corners, Color picker, Watermark. No tool shows "Soon" any more. All were export-tested (TESTING.md).
- **Tests:** see `TESTING.md`.
  - 240 JVM unit tests (`gradle :app:testDebugUnitTest`) cover the pure logic.
  - The calc/finance helpers are `internal` top-level functions (`averageStats`, `emi`, `loanSchedule`, `futureValue`, `factorize`, …) so tests can reach them. Keep new logic out of composables, and add a test with an independently known expected value.
  - On the emulator, sensors can be faked with `adb emu sensor set acceleration x:y:z` and `adb emu sensor set magnetic-field x:y:z`.
- **Export-tested on the emulator (2026-11-21):**
  - Video:
    - Volume, Speed (3.93 s from 7.8 s at 2×) and Split (3 parts).
    - Crop & rotate: the output frame matched the selected box.
    - Merge: square + portrait clips gave 720×720 with letterboxing, 19.6 s.
  - Audio: Trim, Cut, Merge (mixed 44.1 kHz stereo + 22 kHz mono), Speed (both pitch modes) and Volume.
  - Audio outputs were decoded on the PC (Windows MediaTranscoder) and measured: gain ×1.50 at 150%, and pitch correct after the fix.
  - **Not tested yet:** the image tools' live preview, the compress preview, image Crop, and the audio level of video Volume (the emulator camera's audio is synthetic).
- **Export-tested (2026-11-21), background tools:** both run on a public-domain portrait: the 2012 White House photo, `/sdcard/Download/portrait.jpg` on the emulator. Results:
  - Remove background: white and transparent output.
  - Passport 35×45 mm: 413×531 px, with an 8-copy sheet.
  - Passport 2×2 in: 600×600 px, with a 6-copy touching sheet.
- **Testing tips:**
  - **PDF test files:** a script in the session scratchpad wrote a 4-page test PDF by hand (headings, bullets, an account number to redact, an embedded JPEG, a `/Rotate 90` page, and a MediaBox inherited from /Pages), plus damaged copies with a cut-off xref, a bad header and leading junk. Outputs were checked by rendering them with the app's own PDF to JPG (pdfium, independent of PdfBox) or by extracting their text.
  - On screens with a drawing canvas (Redact, Sign, Crop), adb swipes that start on the page draw or move things instead of scrolling. Scroll from the left margin (x ≈ 30).
  - Escape doesn't always close the keyboard. Use `KEYCODE_BACK`.
  - The photo picker lists the *newest* image first, and your own outputs and screenshots count. Save screenshots to `/data/local/tmp`, not `/sdcard`, and clear `Download/ToolX/Image` between runs, or the next test silently uses a previous output as its input.
  - `uiautomator dump` fails while an ExoPlayer view is on screen, so tap by coordinates there.
  - The audio document picker path on the emulator is Audio › Unknown › Music.
  - The audio picker groups files by artist/album tags: untagged files sit under Audio › Unknown › <folder>, but a file tagged by Edit tags moves to Audio › <artist> › <album>.
  - On Edit tags the keyboard covers the lower fields: tap one field, type, then `KEYCODE_BACK` before the next tap. An extra Back with the keyboard already closed leaves the tool and discards the form.
  - App cache files (e.g. Noise reduction preview WAVs) can be pulled with `adb shell "run-as com.toolx.app cat cache/<name> > /data/local/tmp/<name>"`.
  - `screenrecord` clips of a static screen are only a frame or two long, so they're useless as test inputs.
