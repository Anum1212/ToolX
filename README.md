# ToolX

A personal Android toolbox for video, audio and image tasks. Everything runs on the phone, with no ads. The only time it goes online is Clean link expanding a share short link.

## Tools

| Video | Status | Audio | Status | Image | Status |
|---|---|---|---|---|---|
| Trim | ✅ | Trim | ✅ | Resize | ✅ |
| Compress (1080p / 720p / 480p / 360p) | ✅ | Cut a section | ✅ | Compress & convert (JPG / PNG / WebP) | ✅ |
| Mute | ✅ | Merge | ✅ | Rotate & flip | ✅ |
| Extract audio (M4A) | ✅ | Speed (keep or change pitch) | ✅ | Crop | ✅ |
| Volume (0–300%) | ✅ | Volume (0–300%) | ✅ | Round corners / circle (PNG) | ✅ |
| Crop & rotate | ✅ | Convert (M4A / WAV / FLAC / Opus) | ✅ | Color picker (HEX, RGB, HSL, CMYK, palette) | ✅ |
| Split | ✅ | Reverse | ✅ | Watermark (text or logo, tiled) | ✅ |
| Merge | ✅ | Noise reduction (with before/after preview) | ✅ | Remove background (people) | ✅ |
| Speed | ✅ | Edit tags (title, artist, album, cover…) | ✅ | Passport photo (+ 4×6 print sheet) | ✅ |
| Reverse (up to 60 s, with sound) | ✅ | | | Blur, pixelate & redact (boxes, background or people) | ✅ |
| | | | | Image metadata (EXIF, camera, location), Remove metadata (lossless) | ✅ |
| | | | | Photo to pencil sketch, Meme generator, Stitch screenshots | ✅ |
| Video to GIF | ✅ | | | Color codes (HSV picker, HEX ↔ RGB, contrast, favourites) | ✅ |
| Convert (H.264 / H.265 MP4) | ✅ | | | | |
| Add music (several tracks, each part placed on the video, overlap, volume, speed, fades) | ✅ |
| Watermark | ✅ | | | | |

Audio exports are AAC in `.m4a` unless Convert picks another format. There's no MP3 output (Android has no MP3 encoder) and no MKV/AVI output; everything is done with the platform codecs, no FFmpeg.

### PDF (all offline; saved to `Download/ToolX/PDF`)

| Pages | Convert | Stamp & secure |
|---|---|---|
| Merge, Split (ranges / every N / extract), Organize (reorder, rotate, delete), Rotate, Crop (auto-trim to content) | PDF to JPG/PNG (72–300 dpi), Images to PDF (A4 / Letter / fit), PDF to text or Markdown, PDF to HTML | Page numbers, Watermark, Sign (drawn), Redact (true removal), Protect (AES-256), Unlock, Change password, Compress, Repair, PDF metadata, Remove metadata, Word counter |

Not built yet (possible offline): Edit PDF (add text/images), Scan to PDF, OCR, Compare, PDF forms.
Not possible offline: PDF ↔ Word/PowerPoint/Excel, HTML to PDF from a URL, AI summarizer, Translate, PDF/A.

### Everyday tools (all offline, results update as you type)

| Category | Tools |
|---|---|
| Text (18) | Text cases, Find & replace, Sort lines, Text counter, Repeat, Remove white spaces / empty lines / duplicate lines / duplicate words / line breaks, Prefix/suffix, Number lines, Reverse text / lines / words, Add line breaks, Text diff, Duplicate word finder |
| Units (13) | Length, Area, Mass, Temperature, Cooking, Time, Energy, Angle, Speed, Data, Data transfer, CSS units, Shoe size (EU, UK, US men/women, kids, Japan, Mondopoint/Korea/China, Australia, Brazil, Russia) |
| Calculate (17) | Percentage, Average, Proportion, Aspect ratio, Prime number, Factorial, Age, Time calculator, Clock time ↔ minutes, plus step-by-step working for addition (carries), subtraction (borrowing), long multiplication, division, fractions (+ − × ÷, mixed and whole numbers), fraction simplifying, decimal to fraction (repeating decimals too) and exponents (powers and simplified roots) |
| General (15) | Clean link (strips trackers like igsh, si, utm; also in the share sheet), Ruler, Morse code (beeps, flashlight or screen), SOS signal, Flashlight (strobe, brightness), QR code maker, QR scanner, Qibla, Roman numerals, Number to words (incl. lakh/crore), Compass, Text ↔ bytes, Time zones, Level, Day counter |
| Finance (5) | Loan EMI, Profit calculator (business or savings, monthly and yearly), Investment (lump sum + SIP), Bill splitter, Discount |
| Random (6) | Lucky wheel, Flip a coin, Yes or no, Rock paper scissors, Roll dice, Password generator (random, easy-to-type, PIN) |
| Developer (2) | Base converter, Hash generator (SHA-1/256/384/512, HMAC, files) |

Not built, by decision: Currency (needs live exchange rates, which conflicts with "no network") and a "Sound" unit converter.

## Releases

Publish a release on GitHub (Releases > Draft a new release, with a tag like `v1.0.0`) and the "Build release APK" workflow builds a signed `ToolX-v1.0.0.apk` and attaches it to the release, ready to download and install on any Android 10+ phone. To build for a release that already exists, use Actions > Build release APK > Run workflow.

Saved files go to `Download/ToolX`, in the sub-folders `Video`, `Image`, `Audio` and `PDF`.

### Look and settings

- Every category has its own colour, used on its tiles and throughout its tools.
- 25 themes: System, Light, Dark, AMOLED, Material You (wallpaper), Nord, One Dark Pro, plus 10 light and 10 dark themes based on popular schemes (Catppuccin, Gruvbox, Solarized, Dracula, Tokyo Night, Rosé Pine, Everforest…).
- Settings can hide whole categories or single tools, and hidden items also disappear from search.
- Swipe left and right between Recent, All and each category. The ☰ menu jumps anywhere and opens Settings.
- A Recent page shows the tools you've used lately.
- Search sits at the bottom, within thumb reach, and covers every category.
- The app checks GitHub for a newer release when you open it and offers to install it (switch it off in Settings).

## Stack

- Kotlin, Jetpack Compose, Material 3 (light/dark)
- AndroidX Media3 Transformer for video and audio (hardware encoders)
- Platform `ImageDecoder` / `Bitmap` for images, Coil for previews
- ML Kit selfie segmentation (bundled model, on-device) for background removal; its usage-log hosts are blocked by the network security config
- PdfBox-Android (Apache 2.0, ~3 MB) for PDF editing; the platform `PdfRenderer` for page images
- System photo picker (images/video) and document picker (audio) for input, MediaStore for output, so the app needs no storage permissions
- minSdk 29 (Android 10), targetSdk 35

## Getting started

1. Install [Android Studio](https://developer.android.com/studio). It bundles the JDK and Android SDK.
2. Open this folder in Android Studio and let Gradle sync. Studio uses
   `gradle/wrapper/gradle-wrapper.properties` and downloads Gradle 8.11.1.
3. To build from the command line, first create the wrapper scripts once (from Studio's terminal):
   `gradle wrapper --gradle-version 8.11.1`, then run `./gradlew assembleDebug`.
4. Run on a device or emulator (Android 10+).

## Project layout

```
app/src/main/java/com/toolx/app/
├── MainActivity.kt
├── core/            ProcessingViewModel (run/runAll/cancel/progress), MediaExport (Transformer runner), MediaSaver, formatting
├── tools/
│   ├── ToolRegistry.kt   every tool + its id, icon, category, search keywords
│   ├── video/            VideoEngine (Media3), VideoPreview (ExoPlayer), screens
│   ├── audio/            AudioEngine (Media3), screens
│   └── image/            ImageEngine (ImageDecoder), crop editor, screens
└── ui/              theme, home grid, navigation, shared components
                     (pickers, preview player, range picker, MergeFrame)
```

### Adding a tool

For text, unit, calculator, general, finance, random or developer tools, add the `Tool` entry and its screen to that family's `ToolModule` object (e.g. `tools/text/TextTools.kt`). Registry and navigation pick it up automatically. For media tools:

1. Add (or flip `available = true` on) its entry in `ToolRegistry`.
2. Write the operation in `VideoEngine` / `AudioEngine` / `ImageEngine` so it returns `SavedMedia`.
3. Write a screen using `VideoToolFrame` / `AudioToolFrame` / `ImageToolFrame` (or `MergeFrame` for multi-file tools).
4. Map the id to the screen in `ToolXNavHost.ToolScreen`.
