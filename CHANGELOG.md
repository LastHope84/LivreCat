# Changelog

Notable changes to MyEbookApp, newest first. Versions follow `versionName` in
`version.properties`; stable releases are also tagged `vX.Y.Z` on GitHub.

## [2.3.23]
### Added
- **Thoughts & opinions in the reading journal.** Each journal page now has a separate **Thoughts & opinions** box under **Notes**, for your personal reactions and opinions about a book. It saves automatically, travels in backups, and appears in the CSV and cream/dark keepsake PDF exports alongside the rating, notes and quotes.
- **Journal pages survive book deletion.** Removing a book from the library or deleting its file keeps its journal page as an independent entry, with its own copy of the cover, rating, notes, thoughts, opinions and quotes; the book disappears from library lists and its other library data is removed. Removing a standalone journal page deletes it completely. Books not in the journal are still deleted completely, with backups able to restore them.
### Tests
- Guardrails cover the new journal fields and migrations (app DB v22), independent journal entries, cover preservation, deletion paths, backup round-trip, UI field and export columns; the 523-test Python suite and Android unit tests pass.

## [2.3.22]
### Added
- **Remove from journal** on every journal page. A book added by mistake can be taken out of the journal with a confirmation; its rating, notes and quotes are kept, and it stays in the library. Removing the last page turns back safely to the previous one.
### Tests
- Guardrails cover the remove button, confirmation wording, toast and pager fallback; the 522-test Python suite and Android unit tests pass.

## [2.3.21]
### Changed
- **Journal + Add now takes you to the library.** Tapping **+ Add** in the reading journal returns to All Books with a pick-a-book prompt; tapping a title adds it to the journal and opens its page so you can rate it and save notes. **Cancel** or Back returns to the journal without adding, and the in-journal picker dialog is gone.
### Tests
- Guardrails cover the library pick mode, its cancel/back path and picking a book into the journal; the 522-test Python suite and Android unit tests pass.

## [2.3.20]
### Changed
- **Reading journal is a curated shelf.** Only the books you add appear in the journal. Add a book with **+ Add** inside the journal, tap **Add to Reading journal** in book details (it adds the book and opens its page), or long-press books and choose **Add to reading journal** in **Actions**; **Remove from reading journal** takes them out again. Books that already had a rating, notes or saved quotes are moved into the journal automatically, and journal membership travels in backups.
### Tests
- Guardrails cover the curated journal field and migration, add/remove actions, the journal picker and backup round-trip; the 521-test Python suite and Android unit tests pass.

## [2.3.19]
### Added
- **Reading journal (off by default).** Turn it on under **Settings → Additional features → Reading journal** and a **Reading journal** entry appears in the drawer, plus a journal button in book details. Each book gets a page of its own with its cover, an optional star rating, notes and favorite quotes; swipe to turn the pages or open **Covers** to pick a book. **Export** (and **Journal CSV** / **Journal PDF** / **Journal PDF (dark paper)** in Settings → Library maintenance) saves a CSV for the data or a keepsake PDF on cream or dark paper, one page per book. Ratings and notes travel in backups; while off, nothing is shown and nobody is asked to rate anything.
### Changed
- **Shelf sharing moved to a long press on the shelf itself.** Long-press a shelf in the library menu to share it as a ZIP archive; the share icon has left the library top bar so the header stays clean.
### Tests
- Guardrails cover the journal's opt-in gating, database fields, backups, page and exports, and the shelf-share long-press wiring; the 520-test Python suite and Android unit tests pass.

## [2.3.18]
### Added
- **Keep Original Book Style toggle.** The reader's appearance sheet now has a **Keep Original Book Style** switch. Off (the default) is **Custom style**, where the app's typeface, font size, line spacing and page margins override the EPUB's embedded settings; on keeps the publisher's own typeface and spacing and disables those layout controls. The choice is saved with reader settings, baked into backups, and reloads the page immediately when switched.
### Tests
- Guardrails cover the toggle's persistence and page reload, the disabled layout controls, the unset preferences in original style and the advanced-on gating of the stylesheet overrides; the 516-test Python suite and Android unit tests pass.

## [2.3.17]
### Fixed
- **Layout options now override the EPUB's built-in spacing.** Font size, line spacing and page margins are always sent as the reader's own settings, even when they are still at their defaults, and Readium's advanced overrides stay active. The app now also carries a last-loaded Readium stylesheet copy whose line-height, font-size and page-margin rules use `!important` (with a harmless specificity lift so book ID selectors cannot win), so an EPUB that embeds its own `!important` spacing or inline line-height no longer becomes the baseline. For example, a book with line-height 2 now follows the slider when set to 1.0.
### Tests
- Guardrails cover the always-sent layout preferences, the no-conditional-typography rule and the override stylesheet in every Readium layout variant; the 514-test Python suite and Android unit tests pass.

## [2.3.16]
### Fixed
- **Page-turn volume keys no longer change the device volume.** In both the EPUB and PDF/comic readers, a volume key used to turn a page now has its matching key-up consumed at the Activity level, and a small guard restores the media volume if BOOX firmware changes it on release anyway. Normal volume control and TTS volume keys stay untouched, and the guide and README mention the behavior.
### Tests
- Guardrails cover the volume key helper, the guard's release restoration and its wiring in both readers; the 507-test Python suite and Android unit tests pass.

## [2.3.15]
### Changed
- **Touch lock hold now asks first, both ways.** Holding the center of the page for 3 seconds in the EPUB, PDF or comic reader now opens a confirmation before turning Disable Touch While Reading on or off, instead of locking immediately. The fast center double-tap unlock stays available, and Back/Esc still leaves the book directly. The hints, guide and README describe the confirmation prompt.
### Tests
- Guardrails cover the shared confirmation strings and gesture prompt, the dialog wiring in both readers and the updated guide wording; the 506-test Python suite and Android unit tests pass.

## [2.3.14]
### Added
- **Gesture toggle for touch lock.** With touch unlocked, holding the center of the page for 3 seconds turns Disable Touch While Reading back on in the EPUB, PDF and comic readers, so keys-only reading can be restored without opening the settings or reader menu. The gesture cancels when the finger moves, lifts, or a second finger touches the screen. The unlock hint, guide and README now describe both the hold-to-lock and center double-tap-to-unlock gestures.
### Tests
- Guardrails cover the hold detector, its wiring in both readers, the gesture handler bridge and the updated guide wording; the 506-test Python suite and Android unit tests pass.

## [2.3.13]
### Fixed
- **Touch lock escape when no Back button is reachable.** With Disable Touch While Reading on and the system bars hidden, double-tapping the center of the page in the EPUB, PDF or comic reader now unlocks touch and brings the reader controls back, so Back is available again. Back/Esc still leaves the book directly, and the hint, guide and README now mention the double-tap gesture.
### Tests
- Guardrails cover the shared center double-tap helper, its wiring in both readers and the updated guide wording; the 505-test Python suite and Android unit tests pass.

## [2.3.12]
### Fixed
- **Faster backup restore, especially old backups and re-imports.** Restoring now replaces existing app-stored covers and book files in a single write instead of writing temp and then copying them again when the target already exists. The backup archive is read in fewer passes, and old backups that packed orphaned cover files now skip any cover or book file the backup’s library does not reference. The restore dialog reports file and megabyte progress while unpacking.
### Tests
- Source guardrails cover single-write replacement, skipping unreferenced old-backup covers and restore progress reporting; the 504-test Python suite and Android unit tests pass.

## [2.3.11]
### Added
- **Touch lock and physical-key page turning.** A new **Disable Touch While Reading** switch in Settings → Reading Accessibility (also in the EPUB Aa panel and as Touch lock (keys only) in the PDF/comic ⋮ menu) makes every reader ignore taps, swipes, pinch, zoom, selection and controls, so a stray touch cannot turn a page. **Physical Keys Turn Pages** now works in EPUB, PDF and comics: Volume Down, Page Down, Right, Space or Enter turns forward, and Volume Up, Page Up, Left or Backspace turns back, including Boox side buttons and Bluetooth page turners. One press turns one page. Touch stays locked only while a book is open: Back or Esc leaves the reader and touch works again in the library; turn the switch off in Settings → Reading Accessibility to restore touch in the reader.
### Tests
- Python guardrails cover the new settings, the touch-blocking overlays, key mapping and page-turn wiring in both readers, plus the updated guide wording; the Python suite passes.

## [2.3.10]
### Changed
- **Share shelf as a ZIP archive.** The top-bar Share shelf action now packs every book on the shelf into one ZIP named after the shelf (for example "Sci-Fi.zip") instead of attaching separate files, after confirming the shelf name, archive name and book count. Edited EPUBs and annotated PDFs are included as corrected copies; originals stay untouched.
- **ZIP bundles accept more than EPUBs.** Importing a ZIP containing EPUB, PDF, CBZ, CBR, MOBI, AZW3, AZW or PRC books now extracts them all onto a custom shelf named after the archive, so a shared shelf comes back complete; a ZIP of comic page images is still treated as a comic.
### Tests
- Bundle unit tests and SQLite/source guardrails cover the new book entries, safe archive names, unique entry names, ZIP shelf share wiring and receiving formats; the Python suite passes.

## [2.3.9]
### Added
- **Share a whole shelf.** A share icon in the library top bar shares every book on the current shelf in one request. It works for All Books, Favorites, reading status and format shelves, custom shelves and smart shelves, follows an active search, asks first with the shelf name and count, and reuses the same attachments as book sharing (edited EPUBs and annotated PDFs as corrected copies, originals untouched). Smart-shelf Select all now uses the same filter too.
### Tests
- SQLite tests cover smart shelf ID queries and converted-original visibility; source guardrails cover the share action, confirmation, smart-shelf filtering and guide wording; the Python suite passes.

## [2.3.8]
### Added
- **Edit smart shelves.** Each smart shelf in the library menu now has Edit beside Delete. Edit opens the same dialog prefilled with the shelf's name and filter, and saving updates the shelf in place without changing its position or selection; matching books refresh straight away. + New smart shelf still creates a fresh one.
### Changed
- **Bookmarks in their own menu section.** All bookmarks moved out of Smart shelves into a separate collapsible Bookmarks section in the library menu, so saved filters and bookmarks are no longer mixed together.
### Tests
- Source guardrails cover prefilled smart shelf editing, ID/order preservation, edit wiring and the separated Bookmarks section; the Python suite passes.

## [2.3.7]
### Added
- **Received via LocalSend shelf.** Books, comics, PDFs and converted documents accepted with Receive via LocalSend now appear on an automatic **Received via LocalSend** shelf above the shelf sections, alongside Created. The shelf fills itself as files arrive, works with search, sorting, the A–Z rail and bulk selection like other shelves, and travels in backups. Files imported any other way stay off it.
- **Hotspot note in the guide.** The LocalSend guide now says transfers also work over a phone hotspot or other local network both devices can reach.
### Tests
- SQLite tests cover the new shelf queries and the 17→18 database migration; source guards cover the LocalSend import flag, backup field, drawer placement, empty state and guide wording; the Python suite passes.

## [2.3.6]
### Added
- **Opt-in experimental updates.** In Settings → Updates, a new **Include experimental builds** switch (off by default) lets the update check also offer the newest experimental pre-release from GitHub, alongside the stable release. When on, it compares both channels and offers whichever is newer; when off, only stable releases are offered. The download button still names GitHub as the source.
### Tests
- JVM tests cover experimental version ordering, choosing between stable and experimental releases, and version-code tie-breaking; Python guardrails cover the opt-in preference, settings switch, experimental metadata file and workflow publishing; the 480-test Python suite passes.

## [2.3.5]
### Added
- **Palm protection while annotating with a stylus.** On a tablet with an S Pen or other stylus, resting fingers and your palm are now ignored while the pen is pressed, hovering, or has only just lifted, so a hand resting on the page cannot leave stray marks, move text boxes, erase annotations or pinch-zoom the page. A palm left on the screen also no longer blocks the next pen stroke: a custom pointer loop tracks the stylus through palm contacts, and Android touch cancellations discard an in-progress stroke instead of committing it. Finger drawing, text, erasing and pinch zoom still work normally once the stylus leaves the page.
### Tests
- Python guardrails cover stylus pointer types, hover/pressed tracking, palm-blocked zoom, cancellation handling and the updated toolbar/guide wording; the 480-test Python suite passes.

## [2.3.4]
### Added
- **Move text boxes in PDF annotations.** With the Text tool, drag an existing text box to reposition it anywhere on the page; a live preview follows your finger and Undo reverses the move. Tapping text still opens the edit dialog.
### Fixed
- **Zoom while annotating PDFs.** Pinch with two fingers to zoom in and out (and drag with two fingers to pan) without leaving annotation mode, so small details can be marked precisely. Touches are mapped through the zoom, keeping pen strokes, shapes, erasers and text boxes exactly where you draw them.
### Tests
- New JVM test covers moving text boxes, preserving text/rotation/id and clamping to the page; Python guardrails check the zoom gesture, text-drag wiring, toolbar hint and guide wording; the 480-test Python suite passes.

## [2.3.3]
### Fixed
- **LocalSend discovery on real Wi-Fi networks.** LivreCat now opens one multicast socket per network interface and pins each to that interface, like the official LocalSend app, so announcements actually leave through Wi-Fi instead of whichever route the system picks. If nothing answers within 1.5 seconds — including networks or firewalls that drop multicast — it also probes the local subnet with short register requests, which both finds the other LocalSend device and announces LivreCat to it; **Scan again** repeats both. This applies to sending and receiving.

## [2.3.2]
### Fixed
- **LocalSend could not start (“already bound”).** The discovery socket was created already bound to an ephemeral UDP port and then tried to bind the LocalSend discovery port 53317, so both **Send via LocalSend** and **Receive via LocalSend** failed with “Could not start LocalSend: already bound.” The socket is now created unbound, binds the LocalSend discovery port normally, and falls back to a free port if another LocalSend app already holds it so announcements and device registration still work. Also makes the 2.3.1 annotated-PDF LocalSend transfer usable end to end.

## [2.3.1]
### Fixed
- **LocalSend sends annotated PDFs.** Sending a PDF through **Send via LocalSend** now writes its annotations into a copy before transfer, just like Share and Send to Kindle, so the receiver gets the annotated PDF while the library file and original stay untouched. If the annotated copy cannot be prepared, the original PDF is sent instead. Edited EPUBs were already sent with their edits.

## [2.3.0]
### Added
- **PDF annotations.** A new pencil button in the PDF reader opens an annotation toolbar: freehand Pen (finger or stylus), broad translucent Marker, Text boxes (tap to place, tap existing text to edit or delete), Box, Oval and Arrow shapes drawn by dragging, and an Eraser that removes whichever annotation you tap. Pick from seven colours and S/M/L for stroke or text size; Undo reverses the last change and ‹ › turn pages without leaving the tool. Annotations are stored per book and page in the library, follow the page's Rotate page 90° setting, stay visible and editable when the PDF is reopened, and travel in backups.
- **Annotated PDF sharing and Kindle export.** Sharing a PDF or sending it to Kindle now writes the annotations into a copy of the PDF using PDFBox (ink, highlighter, shapes and text appended as vector content, with page rotation and crop boxes handled), so other viewers show them while the library file and original stay untouched. If the export cannot be prepared, the original PDF is shared instead.
### Changed
- The PDF top bar gains the annotate pencil alongside Find and read-aloud; the PDF reader opens annotation mode without page-turn or text-selection gestures interfering, and the annotation toolbar replaces the page slider while it is open.
### Tests
- New JVM tests cover the annotation encoding/decoding, rotation-aware coordinate transforms and hit testing; new Python guardrails cover the 16→17 database migration, DAO and backup wiring, export pipeline, reader toolbar/dialog/gestures and guide wording; the Python suite passes.

## [2.2.2]
### Fixed
- **Large ZIP bundles of EPUBs now import.** The bundle extractor had a fixed 512 MB total and 128 MB per-EPUB cap, so a 700+ MB archive of EPUBs with subfolders was refused with “This ZIP archive is too large to extract.” Extraction now streams entries and checks the phone's free space (keeping a small reserve), with only a 4 GB per-EPUB / 16 GB total safety ceiling. If space runs out, it reports how to fix it instead of failing mid-write. Subfolders, custom shelf names and Downloads/MyEbookApp copies are unchanged.
- **Large EPUBs open without a second cache copy.** The EPUB reader used to copy the whole book into its cache before opening it even when the book was already an app-stored file; large books could run out of space. It now opens app-stored and created EPUBs directly and clears any old cached copy, while content-URI books keep the safe cache path.
### Tests
- New JVM tests cover the extraction space/ceiling helper; Python guardrails check the streaming path, free-space check, reader direct-open path and guide wording; the 472-test Python suite passes.

## [2.2.1]
### Added
- **Created shelf and folder for new EPUBs.** Books made with New & import → New EPUB file now get a dedicated **Created** shelf above the library shelf sections, shown as soon as one exists, and their Downloads copy goes to **Downloads/MyEbookApp/Created** instead of mixing with other imports. They remain ordinary EPUBs, so they still appear under EPUB, All Books and search, and Created sorts, searches and supports the A–Z rail like other shelves.
### Changed
- **Existing created books join Created automatically.** The database upgrade records books stored in the app's `created_epubs` folder and backups made before this build are recognised on restore. Include book files now also saves created EPUBs, and created books offer Delete file from device.
### Tests
- New JVM and Python checks cover the Created shelf, the Downloads/MyEbookApp/Created path, the 15→16 migration, backup/restore handling and guide wording; the Python suite passes.

## [2.2.0]
### Added
- **LocalSend support (off by default).** Turn it on in Settings → Additional features → Enable LocalSend; New & import then gains **Receive via LocalSend** and book details gain **Send via LocalSend**. Receive opens a temporary LocalSend v2.2 HTTPS endpoint and announces LivreCat on the local Wi-Fi: open LocalSend on a PC or phone, pick LivreCat, accept the prompt in LivreCat (sender, file names and sizes are shown), and the books are imported through the normal pipeline (TXT/HTML/FB2/DOC/DOCX/RTF/ODT still convert to EPUB; temporary copies are removed). Send discovers LocalSend devices on the same Wi-Fi, sends the selected book over the LocalSend protocol, handles a receiver PIN prompt, and exports in-app edited EPUBs with those edits. The app generates and keeps a local RSA-2048 self-signed identity, uses LocalSend's certificate fingerprint identity with mutual TLS, pins the receiver's certificate, verifies uploads by size and SHA-256, allows one transfer at a time, and never listens, announces or contacts the internet except while a LocalSend screen is open. Works with current LocalSend releases; guest Wi-Fi or client isolation can block discovery. No account, no background service.
### Tests
- New JVM tests cover protocol messages, filename/MIME helpers, certificate generation and persistence, and an end-to-end register + prepare-upload + upload transfer over mutual TLS between the app's own LocalSend server and client; new Python guardrails cover the off-by-default gate, permissions, endpoints, verification and guide wording; the 464-test Python suite passes.

## [2.1.2]
### Changed
- **New & import section in the library menu.** Creating and importing new books now has its own collapsible section, expanded by default, separate from folder scanning: **New EPUB file** (the book editor), **Article import** (one web article, recipe or Wikimedia page) and **RSS feed** (an RSS/Atom feed). Article import and RSS feed appear when Article → EPUB is enabled in Settings; **Add & scan** keeps Add folder, Add file, Manage folders and Rescan folders. Article import and RSS feed now open their own titled screens and point out when the pasted link is the other kind (a web page in RSS feed, or a feed in Article import); sharing a web link still chooses the right screen automatically.

## [2.1.1]
### Changed
- **Two-page first-run welcome.** The welcome shown once on a fresh install is now split into two pages instead of one long scroll. Page 1, Welcome to LivreCat, explains adding books and how restoring a backup works (where the `.zip` comes from, what Restore replaces, that original book files are untouched, re-adding folders on a new phone, and the Include book files option), with the Add Folder, Add File and Restore a backup buttons. Next opens page 2, Reader basics, covering opening a book, tapping the middle or edges, the top and bottom controls, the bookmark ribbon and ⋮ menu, pinch and double-tap zoom on PDFs/comics, and selecting books in the library. Skip/Back/Got it navigate the pages, and the tour stays replayable from Settings under Show welcome tour. The Add & scan drawer section now starts expanded, so Add Folder, Add File and Create a new EPUB are visible as soon as the library menu opens; the welcome also points to Create a new EPUB for writing a book yourself.

## [2.1.0]
### Added
- **Create a new EPUB.** Write a book inside LivreCat: title, author, language, an optional cover from your images, and chapters with + Add chapter, ↑/↓ reorder and Remove. The body uses a small familiar formatting set (blank-line paragraphs, **bold**, *italic*, # headings, > quotes, - and 1. lists, links); the Stylesheet section can be edited before saving or changed later from Edit file → Stylesheets. Save builds a real EPUB, adds it to the library, saves a Downloads/MyEbookApp copy and makes it an ordinary book for reading, editing, sharing and backups.
- **Article → EPUB (off by default).** Turn it on in Settings → Additional features to get **Article to EPUB** under Add & scan, and share a web link into LivreCat to open it. Paste one link and fetch it: Wikipedia, Wikivoyage, Wikibooks and Wikisource pages come through their public API with section images and an attribution line; ordinary articles and recipe pages use readable main-content extraction with embedded images; RSS and Atom feeds are detected and let you fetch the latest 1–20 articles as one issue/book or as separate books, skipping articles already saved by feed ID/link. Local declarative site recipes (URL wildcard, title/author/date/body CSS selectors and cleanup selectors; no executable code) can be added, edited and removed, and a recipe that stops matching reports it instead of saving a broken book. Fetches are user-initiated, one link or feed at a time, with no crawling, login, paywall or anti-bot bypass; while the switch is off the menu entry is hidden and no network requests are made.
- **Double-page zoom guard.** On a two-page spread in the PDF and comic readers, double-tap zoom is now off by default so a double tap cannot zoom one half of the spread by accident; pinch zoom still works. A **Double-tap zoom** switch beside Double page in the reader menu turns it back on and is remembered. Single-page reading is unchanged.
- **First-run welcome and onboarding.** A short, skippable welcome shown once explains what LivreCat is (offline, no account) and offers real Add Folder, Add File and Restore a backup buttons, plus the reading basics. Until books arrive, the empty library shows a dismissible starter card and a one-time tip points out long-press selection. The welcome is always replayable from Settings under Show welcome tour.
### Tests
- New JVM tests for BookCreator (validation, safe Markdown conversion, EPUB with chapters/cover/CSS) and ArticleToEpub (link parsing, recipes, readable extraction and sanitisation, feed parsing, EPUB building with embedded images, Wikimedia targets); new Python source-level checks for onboarding, the book creator, Article → EPUB's off-by-default gate, recipe/feed options and guide wording; the 453-test Python suite passes.

## [2.0.8]
### Stable release
- **LivreCat 2.0.8**, the stable release that gathers the 2.0.1–2.0.8 fixes after 2.0.0: folder/subfolder removal across overlapping roots, Copy in the EPUB selection menu, Share from the reader menus and after Check book fixes, steadier text selection in TXT-converted EPUBs, source-format shelves for TXT/HTML/FB2/DOC/DOCX/RTF/ODT (new imports; re-import old converted books to sort them), repeat ZIP imports reusing their shelf and folder, swipe-back inside Settings sub-pages returning to Settings, and the slimmed Library maintenance buttons.
### Fixed
- **Library maintenance buttons stay one line tall.** Clean Duplicates and Clean Cache & Covers shared a half-width row, and the longer label wrapped onto a second line, stretching both buttons much taller than the rest. Their side padding is now compact, so the labels fit on one line and the row matches the other buttons.
### Tests
- Source-level check for the compact button padding in both maintenance buttons; the 432-test Python suite passes.

## [2.0.7]
### Fixed
- **Swipe-back inside Settings sub-pages returns to Settings.** From Library maintenance or Additional features, the phone's back gesture used to dismiss the whole Settings sheet and drop you in the library. System Back and the swipe-back gesture now close only the sub-page, returning to Settings where you left it; `< Back` and Done keep their behaviour.
### Tests
- New source-level check that the Settings sub-page dialog handles dismiss by closing only the sub-page; the 431-test Python suite passes.

## [2.0.6]
### Fixed
- **Importing the same ZIP archive twice reuses its shelf and folder.** When a second download of the same archive was renamed with Android's ` (1)` suffix, the importer treated it as a new archive and created a second custom shelf, extracted folder and duplicate book entries. It now matches the original shelf by the name without the duplicate suffix, reuses that shelf and its archive folder, and lets the existing books be reused. The convenience copies in Downloads/MyEbookApp are also skipped when the same file is already there. Existing duplicate shelves and copies are left for you to delete.
### Tests
- New JVM test for duplicate-download shelf names and source guardrails for shelf/folder reuse and Downloads deduplication; the 430-test Python suite passes.

## [2.0.5]
### Added
- **Format shelves for the new file types.** Books converted on import from TXT, HTML, FB2, DOC, DOCX, RTF or ODT now remember their original format and get their own shelf under Formats (TXT, HTML, FB2, DOC, DOCX, RTF, ODT) as soon as one is in the library; empty shelves stay hidden. They remain ordinary EPUBs and still appear under EPUB too, and the shelves sort, search, count and support the A–Z rail like the others. Books converted before this build have no recorded source format, so remove and re-import their original files to place them. Backup/restore and Split book keep the source format.
### Tests
- New SQLite and source-level tests cover the source-format column and 14→15 migration, grouped counts, shelf/search/rail queries, import tracking, backup/split preservation and guide wording; the 429-test Python suite passes.

## [2.0.4]
### Fixed
- **TXT-converted books keep steady text selection.** Converting a TXT file used `<br>` line breaks inside paragraphs, and Android WebView's selection misbehaves across `<br>` elements: selecting text could grab neighbouring parts and flash, while ordinary EPUBs were unaffected. Each TXT line is now its own block paragraph with the same spacing, so selection behaves like any other EPUB. Already-converted TXT books need to be removed and re-imported from the original file to be rebuilt in the new form.
### Tests
- New JVM test converts a multi-line TXT and checks the chapter uses paragraph blocks instead of `<br>`, plus source guardrails for the generated CSS; the 421-test Python suite passes.

## [2.0.3]
### Added
- **Share from the reader.** The EPUB, PDF and comic reader menus now have a Share entry next to Bookmarks and Highlights. It prepares the file on disk as an attachment through the same share sheet as the library, so a book repaired with Fix text, Check book or another edit can be shared straight away with those fixes in it. After Check book fixes dead spine links, its dialog also offers Share directly.
### Tests
- New source-level checks for the Share menu entries, the share icon, FileOpener wiring and the post-fix Share button, plus guide wording; the 420-test Python suite passes.

## [2.0.2]
### Added
- **Copy selected text in the EPUB reader.** The EPUB selection menu now offers Copy alongside Define and Highlight, putting the selected passage on the clipboard and showing a short "Copied" confirmation. The PDF reader already had it.
### Tests
- New source-level checks for the Copy menu entry, clipboard write and stale-selection guard, plus guide wording; the 416-test Python suite passes.

## [2.0.1]
### Fixed
- **Removing a folder or subfolder removes everything inside it, including overlapping roots.** Previously a book was deleted only when the root that first discovered it was the one being removed, so with both a parent folder and a subfolder added, removing the parent could leave books from the subfolder behind, and removing the subfolder could report 0 entries. Removal now walks the folder tree, collects every document ID inside it, and deletes every matching library entry whatever root added it. Saved roots inside the removed folder are removed too, and any still-saved parent root is told to skip the removed folder so a later Rescan Folders does not bring it back until Include again. Source ebook files are still never touched, and progress/edits for removed entries are still lost as before.
### Tests
- New JVM tests for document-ID folder containment (path-style, storage root and opaque IDs) plus source guardrails for tree-walking removal, URI deletion and ancestor skip state; the 413-test Python suite passes.
## [2.0.0]
### Stable release
- **LivreCat 2.0.0**, the first stable release after on-device testing of the 1.37.x line. Everything below is stable and included; the 1.37 changelog entries keep the details.
- **Library curation:** author pages, series order and missing-number notes, smart shelves, global bookmarks, bulk metadata editing, writing metadata and covers into EPUB files.
- **Book repair and polish:** Check book, regex find/replace with preview, Fix text, Chapters, Stylesheets, Split book, and Merge into one book.
- **Formats and sharing:** TXT, HTML/XHTML, FB2, Word (DOC/DOCX), RTF and ODT converted to EPUB on import; ZIP archives of EPUBs unpacked onto a named shelf; ZIP/RAR comics; Markdown exports for highlights/notes and bookmarks; Android share sheet/Open with for any shared file with format detection by extension, MIME or content; external links show their address before opening.
- **Reliability and polish:** interrupted scans keep their counters (including older checkpoints); the A–Z rail highlights the current section and shows its bubble only while touched; the launcher icon has a transparent cat foreground on the artwork's full charcoal background.
### Tests
- All JVM unit tests and the 410-test Python suite pass on the v2.0.0 tag.
## [1.37.15]
### Fixed
- **Launcher icon background fills the whole adaptive icon.** The cat artwork came with an opaque charcoal tile baked into the foreground layer, so launchers cropped the layer and showed a hard rectangle around the cat. The foreground is now transparent line art, the adaptive background is the artwork's own charcoal (#252525), and the Android 13 monochrome layer is regenerated from the same alpha mask. No rectangle, full background, same cat in the same place.
### Tests
- Icon guardrails now check the transparent RGBA foreground, the full-bleed background colour and the artwork bounds; the 410-test Python suite passes.
## [1.37.14]
### Fixed
- **External links in EPUBs now work and show where they go first.** Tapping a link to another site opens a confirmation dialog with the full address (selectable and copyable) and Open / Cancel. Open hands only http, https and mailto addresses to the browser or mail app; anything else is refused with a message instead of failing silently. Internal links, contents entries and footnotes keep navigating inside the book as before. Readium 3.1 leaves external links to the host app, so the reader now supplies the missing listener.
### Tests
- New source-level guardrails for the link listener, confirmation dialog, allowed schemes and guide wording; the 410-test Python suite passes.
## [1.37.13]
### Fixed
- **Sharing downloads from Chrome (and other apps that hide the file name's extension).** LivreCat now declares itself as a share target for any shared file type (`*/*`), so HTML pages and other downloads from Chrome's Downloads screen appear in the share sheet instead of being unavailable. When a shared URI arrives without a usable extension, the importer now identifies the format from a known extension, then the MIME type, then the file's own header (EPUB/PDF/ZIP/DOCX/ODT/RAR/RTF/FB2/HTML/image magic), and gives the working copy the right extension. This fixes the "file type is not supported" message when sharing an FB2 (or other book) whose display name had lost its extension. The file picker and Open with paths use the same detection.
### Tests
- Updated share-sheet manifest guardrails for the any-file share filter and added source-level checks for extension/MIME/content sniffing; the 407-test Python suite passes.
## [1.37.12]
### Added
- **A ZIP of EPUBs becomes a shelf.** Adding or opening a ZIP that contains EPUB books now treats it as a book bundle: every EPUB is extracted, added to the library as an ordinary book with its metadata and cover, and placed on a custom shelf named after the archive (reusing it if it already exists). The shelf behaves like a subfolder; the books also appear in All Books, search, reading, editing, backups and every other feature. Copies of the extracted EPUBs are saved in Downloads/MyEbookApp/<archive name>/ and keep any nested folders from inside the ZIP. Paths inside the archive are sanitized, hidden/macOS metadata entries and traversal paths are skipped, and extraction has size caps. A ZIP of images is still treated as a comic, and a ZIP with neither EPUBs nor comic pages is refused with a clear message.
### Tests
- New JVM tests for bundle entry detection, safe relative paths, archive/shelf names and nested Downloads folders; source-level guardrails for batch imports, shelf creation and folder copies; the 405-test Python suite passes.
## [1.37.11]
### Added
- **Word, RTF and OpenDocument files convert to EPUB on import.** Add File, Open from another app and the Android Share menu now accept DOC and DOCX (Word), RTF and ODT (OpenDocument Text) files and turn them into ordinary EPUBs automatically, the same way TXT, HTML and FB2 already did. DOCX and ODT keep their title, author and language, split chapters at Heading 1/2, and preserve bold/italic/underline/strikethrough, superscript/subscript, links, lists, tables and embedded images. RTF keeps its \info title and author, heading styles, character formatting, Unicode and Windows codepage accents (caf\'e8 and \u232 are read correctly) and tables are flattened to text. DOC reads Word 97-2003 text through the OLE compound file and piece table (the format Word itself uses), resolving field results and keeping paragraphs and line breaks; no external converter is needed. A .doc that is really RTF or DOCX is detected and handled as such. The converted EPUB opens immediately and a copy is saved in Downloads/MyEbookApp; the source file is kept. Plain .zip and .rar archives are also accepted by Add File and Open with when they contain comic page images, and open as CBZ/CBR comics; other archives are refused.
- **Share sheet and Open with widened for the new formats.** The manifest now declares Word, WordprocessingML, RTF and OpenDocument MIME types plus .doc/.docx/.rtf/.odt path patterns, so file managers and browsers offer LivreCat for them.
### Tests
- New JVM tests build real DOCX, ODT, RTF and Word 97 OLE .doc samples and check metadata, chapter splitting, formatting, tables, lists, image resources and piece-table text extraction; guide/README/manifest guardrails updated; the 400-test Python suite passes.
## [1.37.10]
### Added
- **LivreCat in Android's share sheet and "Open with" menu.** It now registers for TXT, HTML/XHTML and FB2 (including generic `application/octet-stream` and XML types that file managers report for them), so sharing or opening these files from a browser, file manager or other app offers LivreCat; they are converted into EPUB on arrival. Sharing plain text with no file creates a small book from the first line's words as its title. Multiple files shared at once are all added; a single share still opens immediately, as before.
### Tests
- New manifest and intent-wiring checks; the 394-test suite passes.
## [1.37.9]
### Note
- Batch C of the Calibreification pass is complete: formats and sharing. The deferred OPDS catalogue remains the only roadmap item left for later; with this batch tested, the way is clear for v2.0.0.
### Added
- **TXT, HTML and FB2 convert to EPUB on import.** Add File and Open from another app now accept TXT/text, HTML/XHTML and FictionBook FB2 files and convert them automatically into proper EPUBs with metadata, chapters, a table of contents and (for FB2) the cover. TXT splits on chapter headings, form feeds or long paragraph chunks; HTML is cleaned to safe XHTML and split on h1/h2 headings; FB2 keeps its metadata, sections, formatting and embedded cover. The converted EPUB opens immediately and a copy is saved in Downloads/MyEbookApp.
- **Export highlights and notes.** The Highlights sheet has an Export button that builds a Markdown file with the book's highlights, notes, chapter labels and dates, saves a copy in Downloads/MyEbookApp and opens the share sheet. Settings, Library Maintenance, Export Highlights does every book in one document grouped by title.
- **Export and share bookmarks.** The Bookmarks sheet, the All bookmarks sheet and Settings, Library Maintenance, Export Bookmarks write a Markdown list of bookmarks (book, chapter label and date) and share it the same way.
### Tests
- New JVM tests build real EPUBs from TXT, HTML and FB2 samples and check metadata, chapters, escaping, sanitising, cover bytes and XML validity; Markdown export formatting is unit-tested; the 389-test Python suite passes.
## [1.37.8]
### Note
- Batch A of the Calibreification pass is complete: library curation tools. Batch B shipped in 1.37.6; Batch C (formats and sharing) is next.
### Added
- **Author pages.** Browse by author joins series, tags and publishers in the sort menu: pick an author to see their books grouped by series in series order with the series number beside each title. In the Series page, books without a series number now say "no series number" instead of hiding the gap.
- **Smart shelves.** A new Smart shelves section in the library menu saves a filter (reading status, format, exact series, tag and words in title or author) as a shelf shown with its summary, without moving any book. Tap one to show matching books, sorted like any shelf, or Delete to remove it; a saved filter can be combined with the library search field.
- **All bookmarks.** The library menu now opens every bookmark across all books in one sheet, showing the book, chapter label and date, with Open (jumps straight to the bookmark) and Delete.
- **Bulk metadata editing.** Select several books, open Actions and choose Edit metadata for N books. Tick the fields to change (title, author, series, series number, tags, language); unticked fields keep each book's own value, and blanks clear optional fields.
- **Write metadata into EPUB files (polish books).** With two or more EPUBs selected, Actions can write the library's title, author, series, tags, language, date, publisher and cover into the selected files themselves. Read-only files are reported and left unchanged. Tags are now also written as dc:subject entries when a single book is edited.
### Tests
- New JVM tests for bulk metadata edits and source-level wiring tests for author pages, smart shelves, global bookmarks and bulk metadata/embed; the 381-test suite passes.
## [1.37.7]
### Changed
- **The book editor is out of the experimental woods.** The reader's ⋮ menu now simply says "Edit file…" instead of "Edit file (experimental)…", and the Fix text dialog no longer opens with an "Experimental." warning — only the practical reminder that words change while styles, images and chapters stay put.
### Tests
- Updated the menu and dialog wording checks; the 371-test suite passes.
## [1.37.6]
### Note
- Last step of Batch B of the Calibreification pass: **Split book** and **Merge into one book**. Batch B is now complete.
### Added
- **Split book.** In the reader's Edit file (experimental) menu, Split book lists the book's chapters with checkboxes; tick any chapter after the first to begin a new part there. Each part is saved as a new EPUB in the library with a title like "Book (Part 1 of 2)"; the original stays untouched. Every part keeps all styles, images and the cover so nothing breaks, and its reading order and contents list keep only its chapters. Highlights, bookmarks and the reading position are copied to the part containing their chapter, and parts join the original's custom shelves.
- **Merge into one book.** In the library, select two or more EPUBs, open Actions and choose Merge into one book. A dialog shows the books in merge order (with ↑/↓ to adjust), and Title and Author fields to confirm. The merged omnibus contains every book under its own folder inside the EPUB so relative links and styles keep working, with one reading order, a grouped table of contents, and the first available cover. The original books stay in the library; highlights and bookmarks are copied over with their locator paths rewritten to the new chapter files, custom shelves are shared, and the most recently read source's position becomes the omnibus's starting progress.
### Tests
- New JVM tests build real small EPUBs and verify split spine/contents/resources/identifiers and merged manifest/spine/navigation/cover/locator maps; new source-level wiring tests cover both dialogs and the editor menu; the 371-test suite passes.
## [1.37.5]
### Fixed
- **The A–Z bubble only appears while you touch the rail.** In 1.37.4 it stayed on screen beside the rail at all times. Now the current section is simply highlighted in the rail as you scroll, and the letter-and-count bubble appears beside your finger while you tap or drag.
### Tests
- Updated the rail tests for the touch-only bubble; the 363-test suite passes.
## [1.37.4]
### Fixed
- **The A–Z rail now moves with the shelf and jumps reliably.** The bubble beside the rail shows the section currently at the top of the list and moves as you scroll, and it follows your finger when you tap or drag a letter. Tapping or dragging now scrolls through the paged library properly (instead of only requesting a position that Paging never loaded), so jumping to a far letter like S really lands on S. The list view also reserves the same margin as the grid so the bubble does not cover book titles.
### Tests
- Unit tests for mapping list positions back to rail letters (including reversed order, accents and numbers/symbols) plus source-level rail wiring tests; the 363-test suite passes.
## [1.37.3]
### Fixed
- **Interrupted scans saved by an older version also show their progress.** A checkpoint written before 1.37.2 has no saved counters, so it still displayed zeros after updating. When those counters are missing, they are rebuilt from the library itself (books present, details already read, details still pending), and the message names the interrupted stage. Existing in-progress checkpoints start working without resuming first.
### Tests
- The scan-progress tests now cover the legacy-checkpoint fallback; the 358-test suite passes.
## [1.37.2]
### Fixed
- **An interrupted scan remembers how far it got.** The books-added, details-read and pending counters now live in the scan checkpoint, not only in memory, so closing and reopening the app on an interrupted scan still shows the real figures instead of zeros. The message also says which stage was interrupted: scanning folders or reading book details. Resuming continues from the same numbers, and starting a fresh scan or stopping one clears them.
### Tests
- New source-level tests for scan progress persistence; the 357-test suite passes.
## [1.37.1]
### Fixed
- **Check book no longer mentions a Fix button that is not there.** When a book has only informational notes (like a harmless file not listed in the manifest) and no dead reading-order entries, the dialog now says so plainly: "Checking only reads the file — nothing has been changed. No automatic fix is needed for these notes." The Fix button appears only when there really are dead spine links to remove.
## [1.37.0]
### Note
- First step of the Calibreification pass: **Check book** and **regular-expression find & replace with preview**. Both live in the reader's experimental Book editor menu, next to Fix text, Chapters and Stylesheets.
### Added
- **Check book.** Under Edit file (experimental) → Check book, the open EPUB is inspected without changing it: missing manifest files, reading-order entries that point at nothing, broken internal links, files not listed in the manifest, missing title, author, language, identifier or cover, and a missing mimetype or package file. The report counts errors and warnings, lists details, and offers one safe automatic repair: **Fix dead spine links**, which removes reading-order entries whose manifest item does not exist (and says so clearly if the book is read-only). A successful fix offers to reopen the book.
- **Regular expressions and preview in Fix text.** The Fix text dialog now has a Regular expression checkbox (Java-style patterns, `$1` for captured groups in the replacement) and a Preview button that counts matches per chapter and shows up to three short snippets before anything is written. Plain-text behaviour is unchanged.
### Tests
- New source-level tests for the health check contract (read-only scan, ordered report, dead-spine-only repair, reader wiring) and for regex/preview wiring; existing 351-test suite passes.
## [1.36.9]
### Note
- This is the stable release. It carries the reader-theme and e-ink work from the 1.36.7 and 1.36.8 tests, and fixes three problems found while reviewing the experimental code before promoting it: a scope that could cancel the reader's own lifecycle, bars that did not sit on the reader's own tones, and the accent colour surviving on an E-Ink page.
### Fixed
- **A theme change now genuinely reaches the page.** The first attempt in 1.36.7 scrolled the open page to its start and back, which does nothing: Readium's `go()` on a loaded page only scrolls it, and the page's CSS variables are written once, when the document is served. An appearance change now rebuilds the navigator at the current locator, so the open page and its pager neighbours are all served afresh with the new theme, in both directions. The reader's chrome follows the reader's theme throughout: the top bar, bottom slider, appearance sheet, table of contents, search, dictionary, quotes, bookmarks, the finished card and the bookmark ribbon all draw the page theme's own tones, sepia around a sepia page and black-and-white around an E-Ink one. (From 1.36.7 and 1.36.8.)
- **E-ink mode reaches everything that turns a page.** Edge taps, quote jumps and bookmark jumps turn without animation on e-ink; the bars drop their shadows and slide animation, and the accent colour gives way to flat black and white. (From 1.36.7.)
- **The theme-change rebuild cannot cancel the reader's lifecycle.** The per-navigator scope was created from `lifecycleScope.coroutineContext`, which keeps the activity's own Job, so the rebuild's cancel() cancelled `lifecycleScope` itself for the rest of the reading session — search, quotes, bookmarks and translation launched from it would never run. The scope is now a SupervisorJob parented to the activity's job. (Found in review, fixed in 1.36.9.)
- **The reader bars sit on the reader's tones.** The two bar surfaces used the library scheme's surface colour; they now take the page theme's chrome colour directly. (Found in review, fixed in 1.36.9.)
- **The guides align with the reorganised shelves** (1.36.6), and the update check reads a release that exists (1.36.5).

## [1.36.8]
### Note
- Experimental test build, superseded by 1.36.9. Its theme-change behaviour is carried forward; the review fixes above are new in 1.36.9.
### Fixed
- **A theme change now genuinely reaches the page.** The first attempt in 1.36.7 scrolled the open page to its start and back, which does nothing: Readium's `go()` on a loaded page only scrolls it, and the page's CSS variables are written once, when the document is served. So the text kept the old theme while the window, bars and warm tint had already changed — warm tint over a dark page, the well-done turkey, still served. An appearance change now rebuilds the navigator at the current locator, so the open page and its pager neighbours are all served afresh with the new theme, in both directions. The bars and menus keep the reader's own tones meanwhile, so there is no flash of the library theme.
- **The reader's chrome follows the reader's theme.** (Carried from 1.36.7.)

## [1.36.7]
### Fixed
- **A theme change now reaches the page.** Readium applies a new theme only when a page loads, and updates an open page in place only for the font size. So the bars, the window and the warm tint changed at once while the text stayed on the previous theme until the chapter was turned — and warm tint over a dark page is the well-done turkey. Every appearance change now reloads the current page with the new theme, in both directions, without moving the reader. Every theme also names its page and text colours outright, because Readium keeps whatever an update leaves unset; that is how E-Ink's white-on-black survived a switch back to Light. (Superseded by 1.36.8: the reload scrolled the page instead of re-serving it.)
- **The reader's own interface follows the reader's theme.** The top bar, bottom slider, appearance sheet, table of contents, search, dictionary, quotes, bookmarks, the finished card and the bookmark ribbon draw the page theme's own tones: sepia around a sepia page, white and black around an E-Ink page. Before, the reader chrome borrowed the library's light or dark scheme with your accent colour, so a sepia page sat in a near-white frame and the bookmark ribbon stayed Material purple in every theme. The reader also stops repainting the window from each overlay, so the system bars keep the page colour instead of being overwritten by the library's background.
- **E-ink mode now reaches everything that turns a page.** Edge taps, quote jumps and bookmark jumps still animated on e-ink because they used Readium's defaults; they now turn instantly. The bars drop their shadows and their slide animation on e-ink, where both smear into grey.

## [1.36.6]
### Note
- Prepared and tagged only as an experimental test build; never released stable. Its guide alignment is carried by 1.36.9.
### Fixed
- **The guides now describe the current shelves.** The menu sections are Reading status, Formats, Custom shelves and Add & scan. EPUB has its own format shelf beside PDF, Comics and To Convert; in Custom shelves, + Create shelf comes first and Not in a custom shelf is last.

## [1.36.5]
### Note
- The stable release before 1.36.9. It carries the 1.36.4 update-check fix and returns Credits to Settings instead of dropping the reader into the guide's topic list.
### Fixed
- **Credits now goes back to Settings.** The Credits button opens the Licenses and Credits page inside the user guide, and its two-level Back first showed the whole guide. Because it was reached from Settings, Back now reopens Settings directly; topics opened by hand from the guide still return to the topic list as before.
- **Settings remembers its scroll position.** Opening a submenu such as Additional features removed the main settings sheet from composition and discarded its scroll state, so Back always landed at the top. The main sheet and each submenu now keep their own scroll position while Settings remains open.
- **Manage folders returns to the side menu.** It was opened from the drawer, but closing it merely returned to the library. Its Back action now reopens the drawer that launched it.
- **Temp-cache and unused-cover cleanup are one action now.** “Clean Cache & Covers” clears temporary working, share and reader copies and deletes cover images no book references, instead of asking the reader to run two nearby cleanup buttons.
- **Custom shelves start with creation and end with the unfiled.** “+ Create shelf” is now the first entry in that section, followed by the reader’s shelves and finally Not in a custom shelf.

## [1.36.4]
### Note
- Superseded by 1.36.5 before it was tagged stable, so both fixes ship together.
### Fixed
- **The update check timed out because it asked a sleeping server.** The version check read `update.json` from the project server, which naps when idle, so most checks failed with an error that looked like a broken update path. The check now reads the file committed to the repository itself, which is awake around the clock; the server still serves the APK as a mirror, and the download button is unchanged.

## [1.36.3]
### Note
- The stable release before 1.36.4. It carries what 1.36.0 to 1.36.2 fixed — taps that turn instantly instead of sliding, a page slider that behaves like a scrollbar (a tap is one page, a drag seeks, the page follows the thumb, the bar stays while it is used), neighbouring pages decoded ahead of time — and stops the controls from closing the moment a slider move settles.
### Fixed
- **The controls hid the moment you let go of the slider.** The page the slider brought you to counted as a page turn, and a page turn is what puts the bars away — so they vanished as soon as the finger lifted. Page changes made through the slider, or by jumping from search or a bookmark, now keep the controls up, and a move restarts the clock that closes them, so a tap on the track gets the same full four seconds a drag does.

## [1.36.2]
### Fixed
- **The slider disappeared while it was being dragged.** Dragging changes pages, and a page change is what normally puts the controls away — so the bar closed under the reader's finger and the drag stopped. The controls now stay for as long as the slider is in use.

## [1.36.1]
### Fixed
- **Dragging the page slider did nothing until you let go**: the page only changed on release, so the drag was silent between the page it started on and the page it ended on. The page now follows the thumb, which is also how you feel how sensitive the slider is. Each new position cancels the previous one instead of queueing behind it.

## [1.36.0]
### Changed
- **Tapping a PDF page turns to the next page instead of sliding to it.** The animation is what made turning feel unresponsive; swiping still moves smoothly.
- **The page slider works like a scrollbar.** A tap on the track turns one page in that direction; dragging is what moves through the book, with the page following your finger. In a long book, touching the middle of the track no longer throws you to page 450 by accident. The EPUB reader's position slider behaves the same way.
- The pages either side of the one on screen are decoded ahead of time, so a swipe shows a page rather than an empty frame.

## [1.35.3]
### Fixed
- **The guides still promised a bookmark icon in the top bar**, which the ribbon replaced, and described the PDF ribbon as visible only with the controls. Both the in-app guide and `docs/USER_GUIDE.md` are corrected, and a test now fails if either drifts from the reader again.

## [1.35.2]
### Note
- This is the stable release. It gathers the menu pass built as 1.34.0 to 1.35.1: the book editor under **Edit file**, **Orientation** as one nested door, the drawer's **Add & scan** section, sorting and browsing in one control with tap-to-reverse, Settings and User Guide level with the section titles and a size larger, and the corner ribbon as the single way to bookmark in both readers — plus the two fixes that came out of using it.
### Fixed
- **A PDF page could not be bookmarked without showing the controls first**, because the ribbon only appeared with them. The ribbon is always there now: faint on an unmarked page, solid once marked.
- **The EPUB ribbon lagged behind the tap.** It waited for the database to confirm the write; it now flips the moment you tap and settles when the write lands. Moving to another page clears the pending state, so it never follows you.

## [1.35.1]
### Changed
- **The corner ribbon is the bookmark control, in both readers.** In an EPUB it sits in the top-right corner of the page; in a PDF, on the page's own corner. Faint while the page is unmarked and the controls are up, solid once marked, and tapping it again removes the bookmark. The separate bookmark icons in the top bars are gone: one control per action.

## [1.35.0]
### Changed
- **The corner ribbon is the bookmark control, in both readers.** In an EPUB it sits in the top-right corner of the page; in a PDF, on the page's own corner. Faint while the page is unmarked and the controls are up, solid once marked, and tapping it again removes the bookmark. The separate bookmark icons in the top bars are gone: one control per action.

## [1.34.9]
### Fixed
- **The EPUB bookmark icon only ever added.** A second tap put a second bookmark on the same page, and there was no way to take one back from the reader. One tap marks the page, the next removes it, and the icon takes the accent colour while the page is marked — the same as the PDF reader.

## [1.34.8]
### Changed
- **The user guide matches the app again**, in both the in-app guide and `docs/USER_GUIDE.md`: the drawer's sections, the sort button that reverses when you tap the active mode, Browse by moving into that menu, the bookmark icon in the top bar, Orientation in the ⋮ menu, double page for PDF and EPUB, page rotation, the speech engine choice, and the book editor's three tools.
- In the EPUB reader the corner bookmark is now an **indicator** rather than a button: the icon in the top bar adds and removes the bookmark, and the ribbon shows whether the page is marked — the same arrangement as the PDF reader, instead of two controls for one action.

## [1.34.7]
### Note
- This is the stable release. It gathers the menu pass built as 1.34.0 to 1.34.6: the book editor's tools under **Edit file**, **Orientation** as one nested door, the library drawer's **Add & scan** section, sorting and browsing merged into one control with tap-to-reverse, Settings and User Guide aligned with the section titles, and bookmarks that show on the page.
### Changed
- The drawer's section titles and top-level entries — Settings, User Guide, Custom shelves, Add & scan — are one size step larger, so they read as the headings they are next to the smaller items inside each section.

## [1.34.6]
### Fixed
- **Settings and User Guide sat at the deeper indent used for items inside a section**, instead of lining up with the section titles they are the same rank as. They share that left edge now, so the drawer reads as a list of groups rather than a list with two strays.

## [1.34.5]
### Changed
- **Tapping the sort mode that is already active turns the order around.** The arrow on that line shows which way it is going, so the separate Ascending/Descending entry is gone — the same choice, one line instead of two.

## [1.34.4]
### Changed
- **Screen orientation is one nested door in the reader's menu**: Orientation ▸ Auto / Portrait / Landscape, with a tick on the current choice. The three flat "Screen: …" lines are gone, and so are the matching chips in the **Aa** panel — the same setting should not have two doors.

## [1.34.3]
### Changed
- **The library drawer has an "Add & scan" section** holding Add folder, Add file, Manage folders and Rescan folders, instead of four separate lines among the settings entries.
- **Sorting and browsing are one control.** The top bar's sort button now opens a menu with what to sort by, which way, and what to browse by — series, tags or publishers — each with a tick showing the current choice. The separate arrow button is gone, and "Browse by" has left the drawer.
- The EPUB reader's menu no longer offers screen orientation: it lives in the **Aa** panel with the theme, font and margins, and one setting behind two doors is how menus get messy.

## [1.34.2]
### Changed
- The PDF reader's menu no longer repeats **Add bookmark**: the icon in the top bar already does it, and the menu keeps the list.

## [1.34.1]
### Fixed
- **Table of contents and Bookmarks had the same glyph** in the reader menu — both drew the generic list icon, so two different things looked identical. Bookmarks now use the ribbon, in both readers.

## [1.34.0]
### Changed
- **The reader menus are sorted by what they are about.** Bookmarks, highlights and the table of contents are about the book; rotation, orientation and double page are about the screen. The screen choices now sit together, under a rule, and the book editor's tools keep their own group under **Edit file**. Both readers now look the same in the hand: a bookmark icon in the top bar for one-tap marking, and the menu for the lists.
- The EPUB reader offers **Screen: Auto / Portrait / Landscape** like the PDF reader, instead of a single Rotate toggle that flipped between two.

## [1.33.8]
### Note
- This is the stable release. It gathers everything built as 1.33.0 to 1.33.7: double page for PDF and EPUB, per-book page rotation, screen orientation in the PDF reader, a chosen speech engine, the stylesheet editor with its generic repair, visible bookmarks, reader controls that behave, and the book editor's tools grouped under **Edit file**.
### Changed
- The grouped book editor entry is called **Edit file**, which says what it does: those tools change the book itself, not just how it is displayed.

## [1.33.7]
### Changed
- The book editor's tools sit under one **Edit** entry in the reader's menu — Fix text, Chapters and Stylesheets — instead of three separate lines. It opens in place, with an arrow that shows whether it is open, and the entries inside are indented so it is clear where they belong.

## [1.33.6]
### Note
- This is the stable release. Everything built as 1.32.0 to 1.33.5, released as experimental builds, ships here together: a chosen speech engine (SherpaTTS and others), the theme's on-colours following the accent, double page for PDF and EPUB, per-book page rotation, screen orientation in the PDF reader, the stylesheet editor with its generic repair, visible bookmarks, and a string of fixes found by daily use.
### Fixed
- **The bookmark ribbon sat above the page instead of on it.** A page is fitted inside its slot, so on a screen whose shape differs from the page's there are margins — and the ribbon was pinned to the slot, leaving it floating in the empty space. It is pinned to the page's own top corner now, and moves with the page when zoomed.

## [1.33.5]
### Added
- **A bookmarked PDF page now shows it.** A ribbon appears on the page itself, at its top corner, and the bookmark icon in the top bar takes the accent colour. Tapping the icon again removes the bookmark, with a short confirmation either way — before this, the icon looked the same whether the page was marked or not, and there was no way to take a bookmark back from the page.

## [1.33.4]
### Added
- **A generic stylesheet, the way Sigil and Calibre offer one.** In the stylesheet editor, "Add a generic stylesheet" writes a plain readable baseline into the book — spacing and alignment only, leaving fonts and colours to the reader — declares it in the package, and links it into every chapter, because a stylesheet nobody links changes nothing. Existing links are left alone and an existing file is never overwritten.
- Inside the editor, **Fill with generic CSS** puts that same baseline into the field, so a stylesheet that will not parse can be repaired in place without losing its link.
### Fixed
- **Tapping the middle of an EPUB page stopped opening the controls.** Readium reports a tap in pixels, not as a fraction of the page, so every tap looked like an edge tap and was left to turn the page. The position is now measured against the view's width.

## [1.33.3]
### Added
- **A stylesheet editor**, in the book editor module (Settings → Additional features → Enable book editor). The reader's menu lists the book's own CSS files with their sizes; open one, edit it in a monospace field, and save it into the book. Before writing anything it counts the braces the way CSS counts them — ignoring comments and quoted values — and refuses a stylesheet that would not parse, because that kind of mistake leaves a book that will not read. Saving asks first, since there is no undo, and offers to reopen the book.
- A one-tap **bookmark icon** in the PDF reader's top bar, instead of only in the ⋮ menu.
### Fixed
- **The PDF reader's controls never went away.** They now leave on their own after four seconds, and immediately when a page turns.
- **The EPUB reader's controls came back on every tap-turned page.** An edge tap is a page turn, but it was also being handled as "show the controls", so the bars flashed up each time. Only a tap in the middle of the page toggles them now.

## [1.33.2]
### Fixed
- **The themed icon was an older cat.** Android 13 and later can tint an app's icon with the wallpaper, drawing the icon's monochrome layer instead of its colours — and that layer was still the line-art cat from before the artwork changed, so the icon both looked old and changed colour with the wallpaper. The silhouette is now generated from the real artwork, so the two cannot drift apart again.

## [1.33.1]
### Fixed
- **Double-page PDFs could not be left at the ends.** A spread holding one page — the cover, or an odd last page — had no outer edge to tap, so the first page would not turn forward and the last would not turn back.
- **A pinch of two percent counted as a zoom, and a zoomed page turns neither by tap nor by swipe.** The zoom was invisible and there was no obvious way out of it. Small pinches now snap back to no zoom.
- Turning EPUB **Double page** off left the two columns in place: Readium merges preferences, so "no opinion" kept what was already set. It now asks for automatic columns explicitly.

## [1.33.0]
### Added
- **Double page, for screens wide enough to hold two pages.** In the PDF reader, the ⋮ menu turns it on: the first page stands alone as a cover does, and every later pair faces each other. Both pages can be selected from, highlights and search marks stay where they belong, and the page counter names the pair ("12–13 / 300"). Switching between one and two pages keeps your place.
- The same menu turns a page a quarter at a time, for scans that arrived sideways. The picture and its words turn together, so selection, highlights and search still land on the right words. The rotation is remembered for that book only.
- **Screen orientation in the PDF reader**: Auto (follows the phone), Portrait or Landscape, matching what the EPUB reader already offers.
- EPUBs get **Double page** too, in the reader's own settings: two facing columns, laid out by Readium. It waits while scrolling is on, because scrolling reads as one column.
### Note
- Read aloud in a two-page PDF reads in reading order: the facing page first, then the next spread, even though the screen does not move.

## [1.32.0]
### Added
- **Read aloud can use a different speech engine.** Settings → Read aloud → **Speech engine** lists the engines installed on the phone, including SherpaTTS, Piper-based engines and Google's, and remembers the one you pick. Until now the app used whatever Android called the system default, so the only way to read with another engine was to make it the default for every app on the phone.
- Engines that offer **languages instead of voices** now work. SherpaTTS is one: it never reports a voice list to other apps, so the voice picker showed nothing to choose. The picker now asks the engine which languages it accepts and lists those, and says plainly that the voice itself — the model — is chosen inside the engine's own app.
### Fixed
- **An engine that accepts text and then stays silent no longer hangs read aloud forever.** If nothing has been spoken fifteen seconds after the first passage is sent, the reader says which engine did not start and stops, instead of waiting on progress that never comes. SherpaTTS does exactly this until a language model is chosen inside its app.
- A speech engine that refuses a language no longer stops the reading. The engine keeps its own language and carries on, which is nearly always what the reader wants.
- Failure messages name the engine in use, instead of claiming text-to-speech is unavailable on the phone.
- **The switch dot now changes colour with the theme.** Only the accent colours were set, so everything Material paints *on* an accent — a switch's thumb, a filled button's label, a selected chip's text — kept Material's baseline purple whatever accent was chosen. Those are now taken from the accent itself, and deepened or lightened only as far as readability needs.

## [1.31.13]
### Fixed
- **The gaps between Settings sections were wrong.** Every rule between sections was drawn twice, and the one above **Updates** had gone missing, so sections that should have been apart sat crowded together while others had a doubled line. Each section is separated by exactly one rule again.

## [1.31.12]
### Note
- This is the stable release. Everything from 1.30.1 to 1.31.11, developed as experimental builds, ships here together.
### Changed
- The app is called **LivreCat**. Only the name under the icon changed: the package stays `io.github.LastHope1984.myebookapp`, so this installs over the existing app like any update, with the library, progress and settings untouched. The drawer header, the backup file name, the read-aloud media session and the guide's credits follow the new name; the `Downloads/MyEbookApp` folder keeps its old name so files already saved there are still found.
- In Settings, **Backup & Restore** now sits above **Updates**.

## [1.31.11]
### Changed (experimental build)
- **Library maintenance** is its own page too, alongside Additional features. Both open full screen with their own title and a way back, instead of rising as a sheet with the library still showing above them. The everyday sheet keeps appearance, reading behaviour, storage, updates and backup.

## [1.31.10]
### Fixed (experimental build)
- The first pass at splitting Settings dropped the rules between sections and left the order arbitrary. The everyday sheet is grouped now: appearance, then reading behaviour, then what the library keeps, then the **Additional features** door, then updates and backup. The sub-screen lists read aloud, offline translation, book editor, PDF details and Send to Kindle, with its rules back.

## [1.31.9]
### Changed (experimental build)
- Settings is two levels now. The everyday sheet keeps what a reader touches — appearance, reading behaviour, storage, library maintenance, updates, backup — and everything else lives behind **Additional features**: read aloud, offline translation, the book editor, PDF details and the Send to Kindle address. Nothing was removed; it moved one tap further away, and the sub-screen has its own header with a way back.

## [1.31.8]
### Fixed (experimental build)
- **A zoomed page could not start a selection at all.** While zoomed, the pan gesture consumed every touch, so the long press that begins a selection never fired. One finger now pans only when there is nothing to select with it, and only once it has actually moved; a selection, once begun, keeps one-finger drags for itself, and two fingers still pan and zoom.
- **The handles were in the wrong place.** Both hit areas were computed from the right-hand edge of their word, so the left handle sat inside the selection instead of at its end — one worked, the other grabbed the wrong thing. Each handle is now at its own end, and its reach is measured in screen pixels and grows with the zoom, rather than in the page's own units.

## [1.31.7]
### Fixed (experimental build)
- **The selection handles now work as handles.** Dragging the round handle at either end moves that end and leaves the other alone; dragging anywhere else still grows the selection from the word originally pressed. Before this the handles were decoration, and dragging one re-anchored from the first long press, which made the range jump to the wrong side.
- **Stretching works while the page is zoomed.** It was explicitly disabled above 1x zoom, which left no way to select text on a page you had pinched in. The touch is mapped back through the zoom and pan, so the word under your finger is found either way.

## [1.31.6]
### Changed (experimental build)
- The switch is called **Enable book editor**, under a **Book editor** heading, instead of "Edit books themselves" under "Advanced book editing". Same behaviour, plainer words.

## [1.31.5]
### Added (experimental build)
- **Advanced book editing** is now a module rather than a permanent menu: Settings, Advanced book editing reveals **Fix text** and **Chapters** in the reader, and hides them again when switched off. It is off by default, because these tools rewrite the book file itself and most readers will never want them. The setting explains what it exposes and that there is no undo.

## [1.31.4]
### Added (experimental build)
- Edits made in a book's details are written **into the EPUB file** when you save, instead of only living on the shelf and needing an export to reach the file: title, author, date, publisher, language, series and the cover. The app says which happened — "Saved in the app and inside the book" — and a read-only file is reported rather than implied.
- A value the shelf only knows as "Unknown" is never written into a book: the book keeps its own title, author, date and language rather than being given a placeholder.

## [1.31.3]
### Fixed (experimental build)
- Editing a book's cover changed only the shelf: the cover parameters were accepted by the EPUB writer and quietly dropped, and the repack could only copy files the book already had. The cover is now written into the book itself — its image file, its manifest item and the EPUB 2 metadata pointer — and a book with no cover at all gets one added instead of skipped.
- Changing the cover writes **only** the cover. The book's own title, author and the rest are left as its publisher made them, rather than being replaced with whatever the shelf happens to say.
- If the book is read-only the app says so, instead of implying the cover went in.

## [1.31.2]
### Added (experimental build)
- **Move a chapter.** Up and down buttons in the Chapters panel change the reading order. No file is renamed or moved — only the spine order changes — so moving a chapter back puts the book exactly as it was. When the book's contents list is a simple flat list of the same documents it is reordered to match; when it is nested, or does not mention the chapter, it is left untouched and the panel says so, because guessing at a nested structure would flatten it.

## [1.31.1]
### Added (experimental build)
- **Remove a chapter.** In the Chapters panel each document has a Remove action, confirmed by a dialog that names it. Removal takes everything together: the spine entry (reading order), the manifest entry, the file inside the book, and its entry in the table of contents — because any one left behind breaks something. A book with a single document is refused rather than emptied. Stylesheets or images the chapter used are left in place, unused, rather than guessed at; there is no undo, so a backup is the way back.
### Changed (experimental build)
- The EPUB writing code now lives in one place (`EpubArchive`) shared by text correction and chapter removal, so the mimetype rule and the read-only behaviour cannot drift apart.

## [1.31.0]
### Added (first step, read-only)
- **Chapters** in the reader menu: the book's spine in reading order, each document with the title its own table of contents gives it, and marked when it is not in the contents at all. This is how a stray advertising page gives itself away before anything is allowed to change it. Reordering and removal come next; nothing in this build modifies the book.

## [1.30.3]
### Note
- In-book text correction, added across 1.30.0 to 1.30.3, is now the stable release.
### Added
- After a correction is written, the dialog offers **Reopen the book**: the reader holds the text it parsed when the book was opened, so an edited chapter stays as it was on screen until the publication is read again. Reopening restores the saved position.

## [1.30.2]
### Fixed
- Apply could be greyed out with nothing saying why, which made the feature look broken. It is always tappable now and explains what is missing — "Type the text to correct in the first field", or that both fields say the same thing. The first field is named **Text to correct** rather than "Incorrect text", since it is also the field to type into when the selection could not be read.

## [1.30.1]
### Fixed
- Choosing **Fix text…** from a selection opened the dialog with an empty field, so Apply stayed disabled and there was no way to save. Android dismisses the action mode — and the WebView selection with it — as soon as a menu item is tapped, so reading the selection afterwards could come back empty. The selected text is now copied while the action mode appears, and the freshly read one is used when it is available. If the selection still cannot be read, the dialog says so instead of leaving the field blank and silent.
### Added
- Leaving **Replace with** empty deletes the text, with an option to close up the double space a deletion leaves behind.

## [1.30.0]
### Added (experimental, not the stable release)
- **Fix text in a book.** In an EPUB, correct the words themselves: select a passage and choose **Fix text…**, or open the ⋮ menu and choose **Fix text in this book (experimental)…** for a find-and-replace across every chapter. Only text nodes are rewritten — styles, images, chapters and the spine are untouched, so the book looks and navigates exactly as before. A phrase split by italics is not found and is reported rather than half-replaced. The book's text-search index entry is dropped after an edit, since it no longer matches the file.
- Books are edited in place, so a backup before trying this is a good idea.

## [1.29.2]
### Fixed
- Highlights in a two-column PDF jumped into the other column. PDFBox sorts a page by height and then width, so the page arrives row by row — the end of the left column is followed by the start of the right one at the same height — and a selection is a range of words in that order. Words are now put back into reading order, one column at a time, before anything uses them. Column gutters are found from the words themselves; a title spanning both columns is ignored while looking and is placed by its left edge, so it still comes first. A page where no clean gutter exists is left exactly as it was.

## [1.29.1]
### Fixed
- The Highlights button in a book's details wrapped its label, leaving a lone "s" on a second line and making the button taller than Share and Marks. Each action is now a single line at any system font size, and the counts are shown only when the row has room for them.

## [1.29.0]
### Added
- Stretch a PDF selection: long press a word, then drag in either direction and the selection grows word by word from where it started, with a round handle at each end to show it can be moved. Before this, a long press took exactly one word and there was no way to take a phrase.
### Changed
- The save action is called **Highlight** throughout, instead of Quote in the PDF action bar and Save quote in the EPUB menu. The list is **Highlights**, and the maintenance action is **Remove Duplicate Highlights**. Nothing about how passages are stored or backed up changed.

## [1.28.3]
### Fixed
- PDF word selection, properly this time. The report from the device showed a 6.32-high line with every gap between 0.01 and 0.15: the file's spaces are real glyphs carrying their own width, so the gaps between words are almost zero and no threshold could ever find them. PDFBox never splits on a space character either, only on its own gap guess, which is why the whole line arrived as one word. The reader now splits on the space glyphs themselves, exactly, including the non-breaking spaces Java does not count as whitespace, and only falls back to measuring gaps when a run has no space glyphs at all.
### Changed
- The installed version is shown at the bottom of the side menu, where it is looked for, instead of at the end of Settings.

## [1.28.2]
### Fixed
- PDF word selection on a file whose text layer draws whole lines and spaces its letters widely: the gap ladder stopped at a threshold above those word gaps, so a line still arrived as one selection. Every threshold from a twelfth of the text height down to a fortieth is now tried, widest first, and the first one whose pieces look like words is kept.
### Added
- If a long press still selects more than a word, the gap measurements for that run are written to the Activity Log, so a problem like this can be reported from the device without sharing the book.

## [1.28.1]
### Fixed
- PDF word selection still caught whole phrases on some files. The split measured gaps against the font's declared space width, and a PDF may declare any width for it — or none, which PDFBox replaces with half a character — so the bar sat above a real word gap and nothing split. The threshold is now a fraction of the text height, with two narrower fallbacks for tightly justified text, and a run that would break into single letters is left whole instead.

## [1.28.0]
### Added
- **Use PDF titles** (Settings, off by default): read the title and author a PDF carries in its own document information, so `9788834901234.pdf` can appear as the book it actually is. Values that are only a file name, a `Documento1`-style placeholder or a program's name are ignored, and a field with nothing usable keeps the file name. Books whose details you edited by hand are never overwritten.
- **Re-read PDFs already in the library** applies it to PDFs already imported, without waiting for a new import.

## [1.27.0]
### Added
- Go to page in the PDF reader: tap the page counter in the bottom bar and type a page number, or the label the book prints (`A98`, `xii`), to jump straight there instead of dragging the slider through a long book.
### Fixed
- PDF word selection on files that store a whole line as a single run with no space characters. PDFBox already guesses where the missing spaces go, comparing the gap between letters with the font's space width, but on some tightly spaced files that guess fails and the whole line arrives as one enormous "word": a long press then selected the line instead of the word under your finger, and a single-word quote was impossible. A second, stricter pass now splits those runs by the gaps between letters, and is a no-op wherever PDFBox already got it right; it only applies when the glyphs spell what the file reports, so odd encodings keep the old behaviour.

## [1.26.2]
### Fixed
- Duplicate quotes were still possible: the same passage can produce a slightly different stored locator each time, so comparing the raw locator missed it. Passages are now matched by their chapter, their text and their approximate position.
### Added
- Settings, Library Maintenance, Remove Duplicate Quotes cleans up the copies earlier builds created, keeping the one with a note or a chosen colour.

## [1.26.1]
### Added
- Choosing a colour happens straight after selecting a passage, before the quote is saved.
### Fixed
- Saving the same passage twice no longer creates a duplicate quote; the existing one is reused, and picking a colour updates it.

## [1.26.0]
### Added
- Highlight colours: each saved passage carries its own colour, chosen from a row of swatches in the Quotes sheet. Yellow, green, blue, pink and orange, drawn in both EPUBs and PDFs, and carried in backups.

## [1.25.0]
### Added
- Saved EPUB passages are now drawn in the page text, using Readium decorations. The highlight comes from the position recorded when the quote was made, so a quote whose stored position is not precise enough simply draws nothing rather than the wrong place.

## [1.24.0]
### Added
- PDF page labels: when a PDF names its own pages ("A98", "xii"), the reader shows that label beside the page count, so it matches the printed page.
- Saved PDF passages are now drawn on the page as highlights, so a quote you kept is visible where you read it. Quotes saved before this version keep their text and page but have no range to draw.

## [1.23.4]
### Changed
- The user guide, in the app and in docs/USER_GUIDE.md, now covers bookmarks, notes on passages, series/tag/publisher browsing, search inside books and reading statistics, and no longer says updates come from this project's own server.

## [1.23.3]
### Changed
- The Cursive typeface is gone from the reader's font list. A handwriting face was never a real reading option, and anyone who had it selected falls back to the default.

## [1.23.2]
### Changed
- The update button now names where the download comes from ("Download from GitHub") instead of opening an unexplained link, and the update file points at the GitHub release rather than this project's own server.

## [1.23.1]
### Changed
- No functional change. This release exists to exercise the in-app update check end to end: a device on 1.23.0 should see it offered, and open its download page.

## [1.23.0]
### Added
- Reading statistics: the menu shows time read all time and over the last seven days, how many books have been opened, and the books you have spent longest in. Counting happens while a book is open, stays on the device, and ignores sessions under half a minute.
- Reading sessions travel in backups.
- Search inside books: an on-demand full text index of every EPUB and PDF, built from Settings and deleted the same way. The drawer gains "Search inside books", which shows the matching passages with the book they came from.
- Saved passages can carry a note of your own, written from the Quotes sheet and shown under the passage. Notes travel in backups with the quotes.

## [1.22.0]
### Added
- Bookmarks: mark your place from the reader menu, in EPUB, PDF and comics. They are separate from quotes, listed per book, and reopen exactly where they were made.
- Series browsing: the menu lists every series with its book count, and opens the books in series order.
- Tag and publisher browsing: the menu lists the tags and publishers in the library, with counts, and opens the matching books.
- Bookmarks travel in backups and are restored with the library.
- The OPAC SBN catalogue was returning nothing because the app read the wrong JSON field; Italian records, and the author and publisher that come with them, now appear.
- Auto-fetch can now fill the series field when Open Library has one; it is the only catalogue that publishes series data, so it is always consulted.
- EPUB3 collections are read properly: only collections typed "series" are treated as series, each index follows its own collection through refines, and an untyped collection counts only when it is the only one (a "collana" is a publisher's imprint, not a series).


## [1.21.0]
### Added
- Backups record which offline translation language packs were installed, and the restore dialog says how many the backup expects.
- After a restore, the app reports any packs the device does not have, instead of leaving translation quietly broken.
- Settings → Language packs names the packs installed on this device ("Installed: English → Italian"), both in the collapsed header and as a list when expanded.
### Fixed
- Backups no longer re-compress EPUB, CBZ, CBR, PDF, MOBI and cover images, which are already compressed: those entries are stored as-is, so a large library no longer spends minutes deflating them.
- Backups pack only the covers and book files the library still references. Orphaned covers (one per past URI, one per cover edit) are no longer copied, which turned a 113-book backup into a 20,000-file walk.
- Settings → Library Maintenance gains "Clean Unused Covers", which deletes cover files no book points at and reports how many and how much space.
- The backup dialog now reports progress ("Backing up covers… 120 files") instead of showing an unchanging message.

### Changed
- Language pack files are still never included in a backup: they are device state, not library data.

## [1.20.1]
### Changed
- The launcher icon is Rhea's own cat artwork, scaled to the adaptive safe zone instead of redrawn, so nothing of it is cropped by the launcher mask. The Android 13 monochrome layer stays as a drawing.

## [1.20.0]
### Added
- Settings → Updates: a "Check for updates" switch (on by default) that asks this project's server once a day for `update.json`, shows whether a newer build exists, and opens its download page. Nothing about the library is sent.
- A "Check now" button, and the app never checks while the library is still loading.

## [1.19.7]
### Added
- Backups now carry the list of removed books, and restore rewrites the app's own file paths to the current package, so a rescan after a package rename brings nothing back unexpectedly and imported books and covers survive.
### Changed
- Restoring clears the removed-books list from the backup instead of leaving the old one in place.

## [1.19.6]
### Changed
- New launcher icon: the cat face from Rhea's artwork, redrawn as a vector so it stays crisp, cream on charcoal, with a monochrome layer for Android 13 themed icons.

## [1.19.5]
### Fixed
- AMOLED mode is now truly black in the drawer and the bottom sheets too (material3 1.4.0 pinned directly, Compose core 1.8).
- The settings sheet no longer closes when you swipe down while reading it; use Done, Back or a tap outside instead.
### Changed
- Compose is pinned by version instead of the 2025.01.00 BOM so material3 1.4.0 can be used.

## [1.19.4]
### Added
- The read-aloud notification and the lock-screen media controls show the book's cover, its title and the author instead of the app name.

## [1.19.3]
### Changed
- Library covers reuse one remembered image request instead of rebuilding it on every recomposition.
### Added
- The activity log records when the library screen first appears, next to the database and first-page timings.

## [1.19.2]
### Changed
- Published builds are now the release variant signed with the project key: not debuggable, which was a large part of the 3.7 s cold start.
- The search index is optimised after scans instead of on every launch, where it competed with the library's first queries.
### Added
- The activity log records how long the database takes to answer one query, next to the total time to the first page.

## [1.19.1]
### Changed
- Book details calls the shelf selector Change status instead of Reading shelf.

## [1.19.0]
### Added
- The activity log records how long the library takes to become ready, to chase startup lag.
### Changed
- The EPUB reader top bar is tidier: Find stays, and Table of contents, Rotate and Quotes moved into a ⋮ menu. The PDF reader keeps Find and puts Quotes in its ⋮ menu.
- Book details uses fewer full-width rows: Edit, Share and Quotes share one row, and Mark as read sits beside Send to Kindle. The shelf explanation line is gone.
- The read-aloud notification shows the cat mark instead of a speaker icon.
- The reader's Rotate button has a rotation icon instead of the refresh arrow.
### Fixed
- Volume keys change the volume again while read-aloud is active, instead of turning pages.
- The daily background scan starts after the library has drawn.

## [1.18.5]
### Changed
- The reader controls stay on screen for 6 seconds instead of 4; using them restarts the timer.

## [1.18.4]
### Fixed
- Tapping the reader's progress slider no longer snaps the thumb back to the old position; the EPUB and PDF bars hold the chosen spot until the reader confirms it.

## [1.18.3]
### Added
- A book on the Finished shelf is shown as 100% read in the grid, list and details; its saved position is untouched.

## [1.18.2]
### Fixed
- The A–Z rail now hides and returns instantly when selection starts or ends (the index is cached and the grid no longer re-lays-out).

## [1.18.1]
### Added
- Remove from library in the selection Actions menu, with a confirmation and the same undo as the single-book removal.

## [1.18.0]
### Added
- Removed books stay removed: folder scans skip them, and Settings → Removed books restores one or all.
- A ❝ button in both readers opens the book's saved quotes without leaving it.
### Changed
- Clean Duplicates now remembers its removals too.
- Database version 10 (`removed_books`).

## [1.17.0]
### Added
- Saved quotes: select a passage in an EPUB or PDF and keep it with its chapter or page and date.
- Book details gains a Quotes sheet with copy, share, reopen and delete; quotes are included in backups.
- Database version 9 (`quotes`).

## [1.16.0]
### Added
- A–Z index rail for shelves with 100 or more books in Title or Author order: tap or drag a letter, a bubble follows your finger with the letter and count, `#` for numbers and symbols.
- TalkBack users get jump actions on a single index node.
- The JVM unit tests now run in CI before the APK build.

## [1.15.5]
### Added
- The select-all icon toggles back to the previous selection when tapped again.

## [1.15.4]
### Added
- Mark as read in book details (sets Finished without moving your position).
### Changed
- The bulk Convert action appears only when the selection includes MOBI/AZW3 books.
- The selection bar's All button became a checklist icon with a spinner.

## [1.15.3]
### Changed
- The bulk action "Move to reading shelf" is now "Change reading status".

## [1.15.2]
### Changed
- The bulk action "Manage custom shelves" is now "Move to custom shelf".

## [1.15.1]
### Fixed
- A file sent from another app is imported once per launch; rotation no longer re-imports it.
- Reopen Last Book works after a previous open-with session.

## [1.15.0]
### Added
- Sort direction: an arrow beside the sort label flips A–Z / Z–A and newest / oldest.
- Collapsible drawer sections for reading status, formats and custom shelves.

## [1.14.1]
### Changed
- The built-in "Documents (PDF)" shelf is now "PDF".

## [1.14.0]
### Added
- Files added with Add File or open-with are also saved as a visible copy in `Downloads/MyEbookApp`.

## [1.13.7]
### Added
- Author credit in the credits: "built with Claude (Anthropic)".

## [1.13.6]
### Added
- In-app Credits from Settings, naming every third-party component and font.

## [1.13.5]
### Fixed
- The Recent drawer badge counts the books the Recent shelf actually shows.

## [1.13.4]
### Added
- The app's own code is licensed under GPL-3.0-or-later, with a section-7 permission for junrar/UnRAR.
- CI publishes every main build to a rolling `latest` release and tags create versioned releases.

## [1.13.3]
### Changed
- README rewritten; third-party notices and full licence texts added; in-app guide and docs expanded.
- Python regression tests repaired.

## [1.13.2]
### Changed
- Activity log and Converted original visibility moved from the drawer into Settings.

## [1.13.1]
### Changed
- The format badge sits bottom-left on covers; every cover shows its reading percent.

## [1.13.0]
### Added
- Built-in shelves: Comics (CBZ/CBR), PDF and Not in a custom shelf.

## [1.12.3]
### Changed
- Search debounces typing, needs at least 2 letters, and the FTS index is optimised on open and after scans.

## [1.12.2]
### Fixed
- Settings no longer loads the language-pack catalogue on open.

## [1.12.1]
### Changed
- System Back leaves a custom shelf for All Books; Settings' Done only closes the sheet.

## [1.12.0]
### Added
- Backup and restore to a `.zip` from Settings, optionally including the app's book files.

## [1.11.1]
### Fixed
- The Reopen Last Book switch moves immediately when tapped.

## [1.11.0]
### Added
- Reopen Last Book on Launch, a converted-EPUB folder picker, and Clean Duplicates are now wired.

## [1.10.1]
### Fixed
- PDF selection highlights align with the text baseline.

## [1.10.0]
### Added
- CBR comics through junrar (ZIP-based CBR uses the CBZ path).
- Delete file from device for the app's own copies; a Licences guide topic.

## [1.9.0]
### Added
- PDF text layer: word selection with Copy, Define, Translate and Speak; whole-PDF search; page read-aloud.

## [1.8.0]
### Added
- PDF reading, open-with from other apps, and Add File.

## [1.7.0]
### Added
- CBZ comics with ComicInfo.xml metadata, first-page covers and an LTR/RTL reader.

## [1.6.5]
### Fixed
- The Aa preview uses the real bundled fonts.

## [1.6.4]
### Added
- Live appearance preview in the Aa sheet.

## [1.6.3]
### Fixed
- AMOLED mode is truly pitch black; shelf dialogs separate Done with a divider.

## [1.6.1]
### Added
- A remembered grid/list toggle.

## [1.5.3]
### Changed
- Done is right-aligned in both shelf dialogs.

## [1.5.2]
### Changed
- The Create shelf drawer entry aligns with the others.

## [1.5.1]
### Fixed
- A single cream-on-charcoal cat icon replaces the runtime icon switcher, which crashed on MIUI.

## [1.5.0]
### Added
- Four selectable icon colourways (withdrawn in 1.5.1).

## [1.4.3]
### Changed
- Newly converted EPUBs appear in Recent at their conversion time.

## [1.4.2]
### Changed
- Recent shows recently opened books, newest first, including finished ones.

## [1.4.1]
### Changed
- The third sort option is now Recently opened.

## [1.4.0]
### Added
- Shelf sorting, opt-in auto-scan once a day on open, and a finished card at the end of a book.

## [1.3.1]
### Changed
- Reader top bar uses icons for Find, TOC and Rotate.

## [1.3.0]
### Fixed
- Page sync for read-aloud: a small script reports the text at the page's bottom edge, so pages turn when the voice reaches that line.

## [1.2.9]
### Changed
- Page-follow aims about 250 characters behind the voice and updates every 1%.

## [1.2.8]
### Fixed
- Read-aloud no longer repeats a chapter title; the spoken sentence is highlighted.

## [1.2.7]
### Fixed
- Page-follow reports the end of a finished sentence, so pages no longer turn early.

## [1.2.6]
### Fixed
- Audio focus is requested once; denial no longer blocks speech.

## [1.2.5]
### Fixed
- Page-follow locators no longer carry a guessed book-wide percentage.

## [1.2.4]
### Added
- Activity log is always available from the library menu.

## [1.2.3]
### Fixed
- Read-aloud ignores duplicate speaks and never reloads a chapter that is already playing.

## [1.2.2]
### Fixed
- Read-aloud repeats, queueing and text-position navigation.

## [1.2.1]
### Added
- A media session and notification with Play/Pause/Stop for read-aloud.

## [1.2.0]
### Added
- Read aloud with the phone's TTS engine: play/pause in the reader, chapter advance and a voice picker in Settings.

## [1.1.9]
### Added
- The heart on a library cover toggles the favourite directly.

## [1.1.8]
### Changed
- Custom shelves buttons stay hidden until at least one shelf exists.

## [1.1.7]
### Changed
- The favourite action shows only the fitting option: Add, Remove, or both for a mixed selection.

## [1.1.6]
### Changed
- Separate Add to favorites and Remove from favorites actions.

## [1.1.5]
### Added
- A small heart marker on favourited covers.

## [1.1.4]
### Changed
- The favourite heart moved onto the cover's top-right corner.

## [1.1.3]
### Changed
- The favourite button on book details became a heart icon.

## [1.1.2]
### Changed
- Online cover fetch asks for larger images; library thumbnails are 420px.

## [1.1.1]
### Changed
- Exported files are named "Title - Author"; only a cover you replaced is rewritten.

## [1.1.0]
### Added
- Sharing or sending an edited EPUB exports a copy with the corrected metadata and cover; the original stays untouched.

## [1.0.2]
### Fixed
- Removed subfolders are remembered and skipped by later scans; Include again undoes it.

## [1.0.1]
### Fixed
- Rescans backfill folder provenance for books added before the field existed.

## [1.0] — 2026-11-23
### Added
- First release: folder library with search, favourites, reading shelves and custom shelves; EPUB reader with themes and read-aloud; MOBI/AZW3 to EPUB conversion; metadata editing and covers.
