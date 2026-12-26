# Next up

Agreed with Rhea on 2026-12-01, after 1.23.1 shipped.

## Calibreification pass — agreed 2026-12-21

Rhea wants the full set of Calibre-style library and repair tools, except the
external OPDS catalogue (kept below for later, still wanted eventually).

Already in the app (no work needed): multi-select and bulk actions (reading
status, custom shelves, favourites, share, remove, MOBI/AZW3 conversion),
per-book metadata editing with online lookup and covers, whole-book plain-text
find and replace, stylesheet editing and the generic stylesheet, chapter
remove/reorder, cover/metadata written into the EPUB, per-book bookmarks,
highlights with notes, duplicate cleanup, backup/restore.

### Batch A — Library curation
- [x] Bulk metadata: edit title/author/series/series index/tags/language for
      several books at once, with "leave unchanged" fields.
- [x] Bulk embed metadata into EPUBs ("polish books") — write current library
      title, author, series, cover and tags into the selected files.
- [x] Saved filters / smart shelves (e.g. Unread · EPUB · series: X), shown
      beside custom shelves.
- [x] Author pages: browsable list of authors with their books, alongside
      series/tags/publishers.
- [x] Series order everywhere: series lists sorted by series index and missing
      index numbers visible.
- [x] Global bookmarks manager across books (list, jump, remove).

### Batch B — Book repair and polish
- [x] Check book: EPUB health check (missing manifest resources, spine
      references, broken internal links, orphan files, missing cover/title/
      language) with a clear report and safe fixes where possible.
- [x] Find and replace upgrade: regular-expression mode and a preview/count of
      matches before changing the file (plain whole-book replace already exists).
- [x] Merge / split: join books into an omnibus or split one EPUB into parts,
      keeping progress and highlights with the parts.

### Batch C — Formats and sharing
- [x] TXT, HTML and FB2 → EPUB conversion on import.
- [x] Word (DOC, DOCX), RTF and ODT → EPUB conversion on import.
- [x] ZIP of EPUBs as a library shelf (extracts the books, copies kept under
      Downloads/MyEbookApp/<archive name>/).
- [x] Export highlights and notes for a book (or all books) as Markdown/text.
- [x] Export/share bookmarks list.
- [x] Deferred: OPDS catalogue browser (external library) — moved to the
      v3.0.0 plan below.

## Release plan — agreed with Rhea on 2026-12-22

### v2.0.0 — the stable LivreCat milestone — released 2026-12-23
Promoted to **v2.0.0 stable** after Rhea tested the 1.37.x experimental builds on
the phone: offline-first library, reader, repair, curation, conversion, sharing
and imports all complete. Tagged `v2.0.0`, published on GitHub and the server
mirror, with `update.json` pointing at it. Screenshots for the READMEs
(LivreCat and Nightpage) are gathered from Rhea's clean library next.

### v2.0.8 — stable maintenance release — released 2026-12-25
Promoted after Rhea tested the 2.0.x test builds on the phone. Gathers the
folder-removal fix, Copy/Share in the readers, TXT selection fix, source-format
shelves, repeat-ZIP reuse, Settings swipe-back and the slim maintenance buttons.
Tagged `v2.0.8`, published on GitHub and the server mirror with `update.json`.

### v2.1 — small additions agreed 2026-12-22 (after v2.0.8 is stable)
Implemented in 2.1.0, with the two-page welcome in 2.1.1 and the separate New & import drawer section in 2.1.2; in testing via the experimental builds while v2.0.8 remains the stable release.
- **Create a new EPUB.** A blank/pasted-text book editor: choose title, author,
  language, cover and chapters, write and format text, reorder/remove chapters,
  style with the existing stylesheet tools, save into the library as a real
  EPUB — closing the loop from create → edit → repair → merge/split → share.
- **Article → EPUB (Wikipedia, articles, recipes and feeds).** Paste or share
  a link and turn it into an offline book. Three layers:
  - Wikimedia projects (Wikipedia, Wikivoyage, Wikibooks/Cookbook, Wikisource)
    via the public API, with lead/section images and attribution.
  - Generic readable-article extraction for ordinary HTML pages (jsoup +
    readability-style main-content extraction), then the existing HTML→EPUB
    converter; fails clearly on JS-only, login or paywall pages and never
    bypasses them.
  - Local declarative recipes (URL pattern, CSS selectors for title/author/
    date/body, image/cleanup rules; no executable code) for sites that need a
    nudge, editable and removable by the user. A recipe that stops matching
    reports it instead of saving a broken book.
  - Optional RSS/Atom feed recipes: user-initiated fetch of the latest N
    articles, either as one issue/book or separate books, deduplicated by feed
    ID/link, images embedded, no background polling or notifications by
    default. (JSON Feed and more sites can follow later.)
  - Boundaries: one URL or one feed fetch at a time, user-initiated, no
    crawling, no login/paywall/anti-bot bypass, optional and disable-able.
  - Off by default: when disabled it is not shown in the menus and makes no
    network requests; the user turns it on in Settings when they want it.
- **Double-page zoom guard.** On a two-page spread (PDF and comics), double-tap
  zoom is off by default, so a double tap cannot zoom one half of the spread by
  accident; pinch zoom still works. A **Double-tap zoom** switch in the page
  reader's menu, beside Double page, turns it back on and is remembered.
  Single-page reading keeps double-tap zoom as it is.
- **First-run tutorial / onboarding.** A short, skippable welcome shown once:
  what LivreCat is (offline, no account), real buttons to Add Folder / Add
  File / Restore a backup, and the reading basics; plus a dismissible
  empty-library starter card and once-only contextual tips. Replayable from
  Settings, never blocking, no new permissions or dependencies.

### v2.3.0 — PDF annotations (requested 2026-12-26)
- A full PDF annotation mode in the reader: freehand pen, highlighter, text
  boxes (tap to place, tap again to edit/delete), rectangle, ellipse and arrow
  shapes, eraser, colour and size choices, undo, and page navigation while
  annotating. Annotations are saved per book and page, follow page rotation,
  and travel in backups.
- Share, Send to Kindle and LocalSend export an annotated copy (vector content
  appended with PDFBox), leaving the original PDF untouched; if export fails
  the original file is shared or sent. In testing via experimental builds; v2.0.8 remains
  the stable release.

### v2.2.2 — Large ZIP bundles and large EPUBs
- ZIP bundles of EPUBs are no longer capped at 512 MB total / 128 MB per EPUB:
  extraction streams entries and checks the phone's free space (with a 4 GB
  per-EPUB / 16 GB total safety ceiling), and reports low space clearly.
- The EPUB reader opens app-stored and created files directly instead of
  copying them into cache first, so large EPUBs open without doubling storage.

### v2.2.1 — Created shelf for new EPUBs (requested 2026-12-26)
- Books made with Create a new EPUB get a dedicated **Created** shelf in the
  library (shown once at least one exists) and a dedicated
  `Downloads/MyEbookApp/Created` folder for their convenience copies.
  Existing created books are placed on the shelf automatically, and created
  EPUB files travel in backups. In testing via experimental builds; v2.0.8
  remains the stable release.

### v2.2 — LocalSend support (requested 2026-12-26)
- Opt-in LocalSend v2.2 sender and receiver (New & import → Receive via LocalSend;
  book details → Send via LocalSend), mutual TLS with a local device identity,
  one transfer at a time, only active while its screen is open. In testing via
  experimental builds; v2.0.8 remains the stable release.

### Maybe pile (not scheduled)
- **Cloud sync** between devices — Rhea is unsure whether she wants it; if it
  ever happens it must stay optional (no mandatory account or forced cloud),
  and could work with a folder the user already syncs instead of our own
  server. Everything else keeps working without it.

### v3.0.0 — the online frontier (external library / OPDS)
Starts after v2.0.0 is stable. A catalogue browser for external OPDS libraries:

- Read both **OPDS 1.2 (Atom XML)** and **OPDS 2 (JSON)** feeds, since current
  catalogues are mixed and Project Gutenberg plans to retire XML OPDS in 2027.
- Add a catalogue by URL, with optional username/password for private catalogues
  such as Calibre-Web / calibre-server; credentials stay on the phone.
- Browse entries with covers (cached, graceful offline fallback), search inside
  catalogues that support it, and download readable formats into the library
  through the normal import path (metadata/cover from the entry, then ordinary
  shelves, progress, highlights and backups).
- Starter catalogues to know: Project Gutenberg
  (`https://www.gutenberg.org/ebooks/search.opds/`), Liber Liber (via the EDRLab
  Catalog Registry, ranked first for Italian), Standard Ebooks (Patrons Circle
  login for OPDS), ManyBooks, Feedbooks, Unglue.it, Internet Archive (OPDS 2
  only, public-domain/open-access downloads; borrowable lending books are not
  plain downloads and stay unsupported), plus smaller language catalogues like
  textos.info, Wolne Lektury and Chitanka.
- Skip DRM/borrowable loans and formats the app cannot read.

---

## Older notes

Agreed 2026-12-01; the items below were the next list before the Calibreification pass.

## 1. Highlights drawn in the text

Notes on saved passages shipped in 1.23.0, but the passage is only highlighted
in the Quotes sheet, not on the page. Drawing it inside the EPUB means Readium's
decoration API (`DecorableNavigator`), which is experimental in the 3.1.2
toolkit. Two unknowns to settle on device:

- whether a stored quote locator carries enough to re-apply a precise range
- how decorations behave across theme, font and layout changes

Needs a session with the phone in hand, not just compiling.

## 2. Calibre companion — later, when a PC is at hand

**Deferred on 2026-12-01:** this one needs a real Calibre running to test
against, so it waits for a day when the desktop is available. Kept here so the
thinking is not lost.

Two independent pieces, either of which is useful alone:

- **Read a synced Calibre folder**: a Calibre library on disk is folders with
  `metadata.opf` and `cover.jpg` beside each book. If that folder is synced to
  the phone, read those sidecars instead of the online lookup.
- **OPDS browser**: Calibre's content server and Calibre-Web both publish OPDS.
  Browse, search and download straight into the library. Could also run
  `calibre-server` on this server for access from anywhere.

Never write to Calibre's `metadata.db`: reading sidecars and speaking OPDS are
safe, third-party writes to that SQLite file are how libraries get corrupted.

## 3. Continue reading from the home screen

Next after highlights, and the only one of the three that needs nothing but the
phone.

- **App icon long-press shortcut** ("Continue reading") — cheap, no dependency,
  gives most of the benefit.
- **Home-screen widget** — cover, title, progress, tap to open at the saved
  page. Needs the Glance dependency and a widget receiver, and wants a session
  with the device.

A widget cannot host actual reading: widgets are static layouts, with no
pagination or text rendering. "Mini reader in a widget" is not a smaller
version of the reader, it is not possible.

## When the app settles: weekly update checks

The daily check is deliberate while the app is changing every day. Once it is
quiet, move it to weekly: `24L * 60L * 60L * 1000L` in `MainActivity` becomes
`7L * 24L * 60L * 60L * 1000L`. Worth remembering the trade-off — a weekly
check also means a bad release can sit on a device for a week, so it should
only happen once releases are rare and well rested.

## Still open from before

- Bulk series assignment, for books whose series metadata is absent or was a
  publisher's collana rather than a narrative series.
- F-Droid: see [FDROID_PLAN.md](FDROID_PLAN.md).
