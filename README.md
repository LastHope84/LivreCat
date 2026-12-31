# LivreCat

**A personal ebook reader for Android.** EPUB, PDF, comics and documents, on your own shelves,
with no account and no analytics — the library lives on the device and nowhere else.

[![Release](https://img.shields.io/github/v/release/LastHope84/LivreCat?label=release&color=7E22CE)](https://github.com/LastHope84/LivreCat/releases/latest)
[![Build](https://github.com/LastHope84/LivreCat/actions/workflows/build.yml/badge.svg)](https://github.com/LastHope84/LivreCat/actions/workflows/build.yml)
[![Licence](https://img.shields.io/badge/licence-GPL--3.0--or--later-blue)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Android%208%2B-3DDC84)](https://developer.android.com)

Formerly **MyEbookApp**. Stable release: **2.0.8** — Android 8.0 or later, arm64-v8a. The package
is unchanged, so it installs over earlier builds as an ordinary update.

## Download

- **GitHub**: <https://github.com/LastHope84/LivreCat/releases/latest>
- **Mirror**: <https://rhealyn.clodhost.com/downloads/LivreCat-latest.apk>

The APK is signed with the project keystore, so it installs over any earlier build of the same
package. Android refuses an update whose signing certificate differs; if that ever happens, back up
before uninstalling, because an uninstall takes the library with it.

Every release is listed in [CHANGELOG.md](CHANGELOG.md); the reader's own guide is
[docs/USER_GUIDE.md](docs/USER_GUIDE.md) and is also available inside the app.

## Screenshots

<table>
<tr>
<td><img src="docs/screenshots/library.png" width="200" alt="Library grid with covers, progress and favorites"></td>
<td><img src="docs/screenshots/library-shelves.png" width="200" alt="Navigation drawer with formats, status and custom shelves"></td>
<td><img src="docs/screenshots/book-details.png" width="200" alt="Book details with metadata, status and shelves"></td>
<td><img src="docs/screenshots/reading-appearance.png" width="200" alt="Reading appearance controls: theme, typeface, size, spacing and margins"></td>
</tr>
<tr>
<td><img src="docs/screenshots/reader-sepia.png" width="200" alt="EPUB page in the sepia theme"></td>
<td><img src="docs/screenshots/reader-controls.png" width="200" alt="EPUB reader with page controls"></td>
<td><img src="docs/screenshots/pdf-reader.png" width="200" alt="PDF reader with a yellow highlight"></td>
<td><img src="docs/screenshots/pdf-annotate.png" width="200" alt="PDF annotation tools: pen, marker, text, shapes and colours"></td>
</tr>
<tr>
<td><img src="docs/screenshots/pdf-select.png" width="200" alt="PDF text selection with copy, define, sentence, highlight and speak"></td>
<td><img src="docs/screenshots/pdf-highlight.png" width="200" alt="Highlighted passage on a PDF page"></td>
<td><img src="docs/screenshots/comic-reader.png" width="200" alt="Comic reader showing an illustrated page"></td>
<td><img src="docs/screenshots/comic-controls.png" width="200" alt="Comic reader with page slider and direction toggle"></td>
</tr>
</table>

## What it does

### Reading

- **EPUB** through the Readium Kotlin Toolkit: saved position, table of contents, in-book search,
  and appearance controls for theme, font, size, spacing and margins — including a **double-page**
  view for wide screens. OpenDyslexic, Accessible DfA and iA Writer Duospace are bundled.
- **PDF** pages through Android's `PdfRenderer`, with a selectable text layer from PDFBox for copy,
  dictionary lookup, translation, read-aloud and whole-document search. **Double page**, **page
  rotation** for sideways scans (remembered per book), and a screen-orientation choice.
- **PDF annotations**: pen and highlighter handwriting, text boxes, boxes, ovals and arrows, with
  colours, sizes, eraser and undo. Saved per book and page, included in backups, and written into
  the shared, Kindle or LocalSend copy without touching the original PDF.
- **CBZ and CBR comics**: swiping, tap zones, pinch and double-tap zoom, a page slider and a
  remembered right-to-left mode for manga.
- **Physical keys and touch lock**: Volume Down, Page Down, Right, Space or Enter turns forward
  and Volume Up, Page Up, Left or Backspace turns back in EPUB, PDF and comics, including Boox
  side buttons and Bluetooth page turners; volume keys used for pages do not change the device
  volume, including on BOOX firmware that adjusts it on release. Disable Touch While Reading ignores every tap, swipe,
  pinch and zoom in the reader so a stray touch cannot turn a page; Back or Esc leaves the book,
  double-tap the center of the page to unlock touch and bring the controls back, and hold the
  center for 3 seconds to confirm turning touch lock on or off. Touch works again in the library.
- **Highlights** with colours, notes and a place to reopen them; drag to stretch a PDF selection.
- **Read aloud** through any installed speech engine — Google's, **SherpaTTS**, Piper-based ones —
  with a media notification and page following. Engines that offer languages instead of voices are
  handled, and an engine that accepts text and stays silent is reported rather than waited on.
- **Go to page** accepts a page number or the book's own label (`A98`, `xii`).
- Dictionary lookup, offline translation into a separate copy, and Send to Kindle by email.

### Reading journal (off by default)

- **Reading journal**: turn it on under **Settings → Additional features → Reading journal** and a
  **Reading journal** entry appears in the drawer, with a **Reading journal** button in book details.
  The journal is a shelf you curate: **+ Add** in the journal takes you back to the library to pick
  a title, and tapping it adds the book and opens its journal page ready to rate and save notes
  (**Cancel** or Back returns to the journal). You can also add with **Add to Reading journal** in
  book details, or by long-pressing books and choosing **Add to reading journal** in **Actions**.
  **Remove from journal** at the bottom of a book's page (after a confirmation) or **Remove from
  reading journal** in Actions takes them out again; ratings, notes, thoughts and quotes are kept. Each added
  book gets its own
  book-like page: its cover, an optional 1–5 star rating, a **Notes** field, a separate
  **Thoughts & opinions** box for personal reactions and opinions, and its favorite quotes
  (highlights from the reader gather there automatically, or add a line by hand). Swipe to turn
  the pages, or open **Covers** to pick any book on the shelf.
- **Journal pages survive deletion**: if a book in the journal is removed from the library or its
  file is deleted, its journal page stays as an independent entry with its own copy of the cover,
  rating, notes, thoughts, opinions and quotes, while the book leaves library lists. Removing that
  standalone page from the journal deletes it entirely. Books that are not in the journal are
  deleted completely as before (backups can still restore them).
- **Export**: **Export** in the journal — or **Journal CSV**, **Journal PDF** and **Journal PDF
  (dark paper)** in **Settings → Library maintenance** — saves the journal as a CSV for the data,
  or as a keepsake PDF with one page per book (rating, Notes, Thoughts & opinions and quotes), on
  either cream paper or dark paper. All are shared
  through Android's share sheet and kept in `Downloads/MyEbookApp`.
- Off by default and hidden while off, so nobody is asked to rate or review what they read unless
  they switch it on. Journal membership, ratings, notes and thoughts are stored with the book and travel in
  backups; books that already had ratings or notes stay in the journal when it becomes curated, and
  detached journal pages travel in backups with their covers.

### The book itself

- **Fix text in a book**: correct a typo or a mangled OCR word in the EPUB itself, without touching
  its markup.
- **Stylesheets**: edit the book's own CSS, with a check before saving that refuses anything that
  would not parse, and a **generic stylesheet** — the repair Sigil and Calibre offer — that writes a
  plain readable baseline and links it into every chapter.
- **Chapters**: see the spine as the reader meets it, remove a document, reorder the book.
- **Metadata and covers** written into the EPUB, so the corrected file is the one you keep.
- **Create a new EPUB**: under **New & import → New EPUB file**, write chapters in a small Markdown-like editor, pick a cover and language, tweak the stylesheet before saving, and add a real EPUB to the library. Books you make this way get their own **Created** shelf and a **Downloads/MyEbookApp/Created** copy, separate from other imports.
- **Article → EPUB** (off by default): under **New & import**, **Article import** takes a Wikipedia/Wikivoyage/Wikibooks/Wikisource page or ordinary article/recipe, and **RSS feed** takes a feed; both save offline EPUBs with images, with local declarative site recipes and feed deduplication. No crawling, login or paywall bypass, and no network activity while switched off.
- **LocalSend** (off by default): send a book to a nearby LocalSend device or receive books straight into your library from LocalSend on a PC or phone, over the same Wi-Fi or hotspot using the LocalSend v2.2 protocol with certificate-based encryption. Books received this way appear on an automatic **Received via LocalSend** shelf. No account, no internet, no background listener; active only while its screen is open.

### Library

- Folder scanning with a background service, **Add File**, or opening a book from any file manager.
- Search titles, authors, publishers, series and tags; full-text search inside books on demand.
- Cover grid or detailed list, favourites, read/to-read/finished shelves, custom shelves, automatic **Created** and **Received via LocalSend** shelves for books written in the app or received from another device, and an A–Z rail for large shelves.
- Share a whole shelf in one request by long-pressing it in the library menu, following any active search and confirming the shelf name and book count first.
- Duplicate cleanup, a removed-books list that stays removed, reading statistics and an activity log.
- Backup and restore to a `.zip`, optionally including the book files the app owns.
- A short two-page, skippable first-run welcome: page 1 covers adding books and how restoring a backup works with Add Folder / Add File / Restore shortcuts, page 2 covers the reader basics; an empty-library starter card and one-time reading tip; replay it from Settings.
- **MOBI, AZW, AZW3 and PRC** converted to EPUB with libmobi; encrypted files are refused.

## Supported files

| Format | What the app does |
| --- | --- |
| EPUB | Opens in the reader. |
| CBZ | Opens as a comic. |
| CBR | Opens as a comic; ZIP-based CBR files use the ZIP reader. |
| PDF | Opens as pages, with text features when the PDF has a text layer. |
| MOBI, AZW, AZW3, PRC | Added to the library and offered conversion to EPUB. |
| TXT, HTML, XHTML, FB2 | Converted to EPUB automatically on import (Add File, Open from another app or Share). |
| DOC, DOCX, RTF, ODT | Converted to EPUB automatically on import, keeping headings, formatting, tables, lists and embedded images (DOC keeps the Word 97–2003 text). |
| ZIP (book bundle) | A ZIP containing EPUB, PDF, CBZ, CBR, MOBI or AZW3 books is unpacked into books on a custom shelf named after the archive; copies are saved under Downloads/MyEbookApp/<archive name>/ with nested folders kept. |
| ZIP, RAR (comics) | Accepted by Add File / Open with as a comic (CBZ/CBR) when the archive contains page images. |

LivreCat appears in the Android share sheet for any shared file and works out book formats from the extension, MIME type or file contents (handy for Chrome downloads). The folder scanner finds EPUB, CBZ, CBR, PDF and MOBI/AZW3/PRC files and ignores hidden folders; TXT, HTML, FB2, DOC, DOCX, RTF and ODT (and .zip archives of EPUBs or page images, plus .rar comic archives) are accepted by Add File, Open from another app and the Share menu. Other formats are ignored. Compatibility varies between files.

## Privacy

- Library records, progress, shelves and settings stay on the device. No account, no telemetry.
- Books added with Add File or opened from another app are copied into app storage and also saved in
  `Downloads/MyEbookApp`, so they can be found outside the app.
- Online metadata lookup sends the title and author you enter; dictionary lookup sends the selected
  word. Translation runs on the device after a language pack is downloaded on request.
- Article → EPUB is off by default and makes no requests while off. When enabled, only the link or
  feed you tap Fetch on is requested, one at a time; no crawling, logins or paywall bypass.
- LocalSend is off by default and opens no listener or multicast socket while off. When enabled, it
  talks only to devices on the same local Wi-Fi and only while a LocalSend screen is open.
- A backup file contains library details, settings and your Kindle email address. Keep it safe.

## Limitations

- Some EPUBs do not open correctly, and conversion quality depends on the source.
- PDF text features need a real text layer; a scanned PDF keeps the page controls and hides the rest.
- Offline translation ships only in the arm64 build and needs downloaded language packs.
- Restore replaces the library on the device; books added afterwards leave the library but their
  files are not deleted.
- Folder access is a per-package Android permission: on a new phone, re-add the folder and rescan.
- Aggressive battery settings (especially MIUI/HyperOS) can stop background scans.

**Coming from 1.20.x:** the package name changed at 1.21, so Android treats it as a different app.
Back up in the old app, install this build, restore that backup, then re-add your folders and
uninstall the old one. The `v1.20.1` release stays available as a fallback.

## Build from source

The CI workflow is the reference build: JDK 17, Gradle 8.13, Android SDK 35 (36 for the
offline-translation build), NDK 26.1.10909125, CMake 3.22.1+. The Gradle wrapper is included;
libmobi is not, so fetch it first:

```sh
git clone --depth 1 --branch v0.12 https://github.com/bfabiszewski/libmobi.git app/src/main/cpp/libmobi
cp app/src/main/cpp/config.h app/src/main/cpp/libmobi/config.h
./gradlew assembleDebug
```

The published arm64 build also compiles Foxlet Translate 0.5.0 from the pinned commit
`0eff2a15032362115848a496ce1df8ed9fc68650` and passes it with `-PfoxletAar=/path/to/foxlet-release.aar`.
Without it the app builds with a fail-closed translation stub (`app/src/nofoxlet`).

Source-level regression tests need only Python 3:

```sh
python3 -m unittest discover -s tests
```

## Project layout

```text
app/src/main/java/          Library, readers, conversion, backup and settings
app/src/main/cpp/           JNI wrapper and CMake build for libmobi
app/src/foxlet/             Real offline-translation runtime (arm64 build)
app/src/nofoxlet/           Fail-closed translation stub (normal build)
app/src/main/res/           Icons and Android resources
docs/USER_GUIDE.md          User guide (also available inside the app)
licenses/                   Full third-party licence texts
tests/                      Python source-level regression tests
```

## For maintainers

**Signing.** The keystore is not in this repository and neither is its password. CI restores it from
`KEYSTORE_BASE64` and reads the password from `KEYSTORE_PASSWORD`, passed to Gradle as
`MYEBOOKAPP_KEYSTORE_PASSWORD`. A build with neither is unsigned rather than failing, so
contributors can still compile; CI refuses to publish an unsigned APK.

**Versions.** `version.properties` holds `versionCode` and `versionName` and is committed. Bump both
when preparing a release; `-PversionCode=` and `-PversionName=` override them for a one-off build.

**Publishing.** A release is published in three places, and all three must agree:

1. **The project server** — `/var/www/rhealyn.clodhost.com/public/downloads/`: `LivreCat-latest.apk`
   (a symlink to the numbered build), `LivreCat-<version>.apk`, and `update.json`, which the app
   reads once a day:
   ```json
   {"versionName":"1.33.6","versionCode":380,"url":"https://github.com/LastHope84/LivreCat/releases/download/v1.33.6/LivreCat-v1.33.6.apk","builtAt":"2026-12-06T03:36:26Z","mirror":"https://rhealyn.clodhost.com/downloads/LivreCat-latest.apk"}
   ```
   `url` points at the GitHub release asset, not the server: a download from an unfamiliar domain is
   what a careful reader refuses. `versionCode` must be higher than the installed one. Both files
   must be readable by `www-data`. The server keeps only the newest stable build on disk. The old
   `MyEbookApp-latest.apk` name stays as a symlink to the same file, so links saved before the rename
   still work.
2. **GitHub** — `main`, a `vX.Y.Z` tag on the commit that marks the release stable, and the release
   assets built by CI. A tag containing `experimental` publishes a pre-release and never touches the
   stable download. Experimental tags also publish `experimental.json` in the repository root; the
   app reads it only when the reader turns on **Include experimental builds** in Settings → Updates,
   and it never changes `update.json`.
3. **This repository** — a `CHANGELOG.md` entry and the "Stable release" line above.

To mark a build stable:

```sh
cd ~/projects/LivreCat
# confirm the APK and update.json on the server match this version first
git commit -am "Mark X.Y.Z as the stable release"
git tag vX.Y.Z
git push origin main && git push origin vX.Y.Z
```

The working tree, the served `update.json` and the pushed tag are the three things to check first
when asked about release state.

**Test builds.** The installed identity can be overridden without touching the Kotlin namespace, so a
test build installs beside the stable app. Run the **Build APK** workflow manually with `app_id` and
`app_label`; such a build never overwrites the `latest` release asset. It also proves that a backup
taken by the stable package restores into a different one: `BackupPaths.rebase()` re-roots stored
paths at the restoring app's `filesDir`. Folder access cannot travel — Android grants persisted
permissions per package — so the folder is picked again with **Choose folder**.

## Licence

Copyright (c) 2026 LastHope84.

LivreCat's own code is free software: you can redistribute it and/or modify it under the terms of the
**GNU General Public License, version 3 or later** ([LICENSE](LICENSE)). Derivative works must stay
under the same licence and make their source available.

CBR support uses junrar under the UnRAR licence, which is free to use but not GPL-compatible. An
additional permission under GPLv3 section 7 allows the combination; see
[LICENSE-EXCEPTION.md](LICENSE-EXCEPTION.md). A build without junrar and CBR support would be
strictly GPL-only.

Third-party components keep their own licences, including libmobi (LGPL-3.0-or-later), Readium
(BSD-3-Clause), Apache PDFBox (Apache-2.0), Foxlet Translate (MIT), Mozilla translation models
(MPL-2.0) and the bundled fonts (SIL OFL 1.1). See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
and the [`licenses/`](licenses/) directory.

## Credits

LivreCat is a personal project by LastHope84, built with Claude (Anthropic).

Thanks to the libmobi, Readium, PDFBox, junrar, Foxlet, Bergamot, Marian and Mozilla translations
projects, and to the font authors.
