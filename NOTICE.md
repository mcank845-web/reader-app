# Open-Source Notices & Compliance (`io.github.mcank845.reader`)

## 1. Local-First Privacy Summary
- All imported books, covers, personalized row backgrounds, custom fonts, reading positions, notes, bookmarks, folders, and reading statistics are stored strictly inside the app's private local storage.
- Network access occurs **only** when the user explicitly:
  1. Opens the local **Tomato Downloader** (`127.0.0.1:18423` / `libtomato.so`).
  2. Enables and configures an **OpenAI-compatible TTS endpoint** (user-supplied API key stored encrypted via Android Keystore AES-256-GCM; offline Android system TTS is available with zero network usage).
- Zero ads, zero analytics, zero tracking SDKs, zero cloud sync.

## 2. Downloader Disclaimer
- This app integrates the third-party binary `TomatoNovelDownloader` (`libtomato.so`) unmodified as a local loopback service (`127.0.0.1:18423`).
- Users are solely responsible for complying with applicable copyright laws and terms of service when using the downloader.

## 3. Known Limitations
- PDF reader supports rendering, dark-mode warm invert, pinch zoom, and bottom-bar safe insets; it does **not** support text selection, highlights, or in-book full-text search.
- Supported formats: TXT, EPUB, PDF (no mobi / azw3 / cbz).
- No bundled font packs or built-in background wallpaper galleries; users import `.ttf/.otf` fonts and images locally via SAF.
- TTS supports OpenAI-compatible HTTP endpoints and Android system offline TTS.

## 4. Third-Party Components
- **AndroidX AppCompat / Core / RecyclerView / ConstraintLayout / Activity** — Apache License 2.0
- **Material Components for Android** — Apache License 2.0
- **TomatoNovelDownloader (`libtomato.so`)** — shipped unmodified per upstream license
- **epubkit / pdfkit** — internal project library modules (pure native Java, zero network)
