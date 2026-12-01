# Yantja implementation plan

Last updated: 2026-11-29

Yantja is a free, open-source, offline-first journaling app for Android, in the spirit of Day One. This document is the roadmap: what gets built, in what order, and what "done" means for each step. The companion documents cover how:

| Document | Covers |
| --- | --- |
| [ARCHITECTURE.md](ARCHITECTURE.md) | Layers, package layout, libraries, cross-cutting rules |
| [DATA_MODEL.md](DATA_MODEL.md) | Database schema, media storage, Markdown conventions |
| [EDITOR.md](EDITOR.md) | The WYSIWYG Markdown editor |
| [DAY_ONE_IMPORT.md](DAY_ONE_IMPORT.md) | Day One export format and the importer |
| [EXPORT_AND_BACKUP.md](EXPORT_AND_BACKUP.md) | Yantja's own export formats and backups |
| [DEVELOPMENT.md](DEVELOPMENT.md) | Setup, build, testing, conventions |

## Where the project is today

One Gradle module (`:app`), Kotlin 2.1.20, Jetpack Compose with Material 3, `minSdk` 26, `targetSdk` 35. `MainActivity` shows a single line of text. There is no persistence, navigation, dependency injection, or test setup yet.

## Principles

These settle most design arguments before they start.

1. **The journal belongs to the user.** Everything is stored on the device, in open formats (SQLite, Markdown, ordinary media files). A full, lossless export is always one tap away.
2. **Offline first, no account.** The app is fully usable with no network. Anything that touches the network (map tiles, weather, reverse geocoding) is optional, visible, and off until the user turns it on.
3. **No proprietary dependencies.** No Google Play Services, Firebase, or closed SDKs, so the app can ship on F-Droid.
4. **Markdown is the source of truth** for entry text. The editor is a view over Markdown, never a private rich-text format.
5. **Imports lose nothing.** Fields Yantja doesn't understand yet are kept, not dropped.

## Feature scope

### Day One parity (the features requested)

| Feature | Milestone |
| --- | --- |
| Multiple journals, entries, timeline | M1 |
| Tags, favourites, trash | M1 |
| WYSIWYG Markdown editing | M2 |
| Photos in entries | M2 |
| Day One import (JSON zip) | M3 |
| Calendar view, On This Day | M4 |
| Map view, location on entries | M5 |
| Search and filters | M6 |
| Export and backup | M7 |

### Additional features Yantja needs

Day One users will expect these, or the principles above require them.

| Feature | Why | Milestone |
| --- | --- | --- |
| Autosave and drafts | Nobody should lose an entry to a crash or a phone call | M1 |
| Full-text search | A journal you cannot search is a pile | M6 |
| App lock (biometric / PIN) | Journals are the most private data on a phone | M8 |
| Database encryption at rest | Protects against device extraction; makes backups safe to store | M8 |
| Scheduled automatic backups | With no cloud account, backup is the only safety net | M7 |
| Lossless export in open formats | No lock-in, including out of Yantja | M7 |
| Entry date, time and time zone editing | Needed for backfilling and for travel entries | M1 |
| Video, audio and PDF attachments | Day One exports contain all four; import must have somewhere to put them | M3 (storage), M9 (recording) |
| Share-to-Yantja | Start an entry from a photo, link or text in another app | M9 |
| Reminders | Daily writing prompt notification | M9 |
| Templates | Reusable entry skeletons (gratitude, daily log) | M9 |
| Statistics and streaks | Entry counts, words, days journaled | M9 |
| Home screen widget | Quick entry, On This Day | M9 |
| Weather on entries (Open-Meteo, opt-in) | Day One records it; imported entries already carry it | M9 |
| Material You, dark theme, large-font and TalkBack support | Baseline quality | every milestone |
| Localisation | Strings in resources from day one; translations later | every milestone |
| Sync between devices | See "Later" | after 1.0 |

### Out of scope for 1.0

- A hosted sync service or user accounts.
- iOS, desktop or web clients.
- Printed books, publishing entries to the web, social sharing cards.
- AI features.

## Milestones

Each milestone ends with a usable, releasable app. Do them in order; M3 onward can overlap once M2 is in.

### M0 — Foundations

Set up the things every later milestone leans on.

- Gradle version catalog (`gradle/libs.versions.toml`); move the existing hard-coded versions into it.
- Add KSP, Hilt, Room, Navigation Compose, kotlinx.serialization, kotlinx.coroutines, Coil.
- Package skeleton from [ARCHITECTURE.md](ARCHITECTURE.md).
- App theme (Material 3, dynamic colour, dark mode), replacing the framework theme in the manifest.
- Navigation shell: bottom bar with Timeline, Calendar, Map, and a Settings screen. Calendar and Map are placeholders.
- Test setup: JUnit, Turbine, Room in-memory tests, one Compose UI test.
- CI on GitHub Actions: `assembleDebug`, `lint`, `test` on every pull request.
- Set `android:allowBackup="false"` (see [ARCHITECTURE.md](ARCHITECTURE.md#security-and-privacy)).

Done when: the app launches to an empty four-destination shell and CI is green.

### M1 — Core journaling

- Room schema from [DATA_MODEL.md](DATA_MODEL.md): journals, entries, tags.
- Journal management: create, rename, recolour, reorder, delete.
- Timeline: entries grouped by month, newest first, paged; filter by journal.
- Entry screen with a **plain** Markdown text field (the real editor lands in M2), autosave, and metadata editing: date, time, time zone, journal, tags, favourite.
- Trash: soft delete, restore, empty; auto-purge after 30 days.

Done when: a user can keep a text-only journal across several journals, and killing the app mid-sentence loses nothing.

### M2 — WYSIWYG Markdown editor and photos

Status: implemented on branch `m2-editor-photos`; see [EDITOR.md](EDITOR.md#as-built-m2). Thumbnails are loaded from the original files by Coil rather than from the `cache/thumbs` WebP files described in [DATA_MODEL.md](DATA_MODEL.md#media-storage); generating those is left for when imports bring large libraries (M3).

- The editor described in [EDITOR.md](EDITOR.md), with its round-trip test suite.
- Formatting toolbar: headings, bold, italic, strikethrough, lists, checklists, quote, code, link, divider.
- Attachment storage ([DATA_MODEL.md](DATA_MODEL.md#media-storage)) and photo insertion from the system photo picker and camera.
- Read-only rendering of entries in the timeline preview (first photo, first lines).
- Full-screen photo viewer.

Done when: every construct in the round-trip suite survives open → edit elsewhere → save unchanged, and photos display inline.

### M3 — Day One import

Status: implemented on branch `m3-dayone-import`; see [DAY_ONE_IMPORT.md](DAY_ONE_IMPORT.md#as-built-m3). Not yet checked against a real export (the "Done when" below still needs one). Video, audio and PDF open in the device's own player or viewer rather than inline players. Thumbnail generation is still deferred.

- The importer described in [DAY_ONE_IMPORT.md](DAY_ONE_IMPORT.md).
- Attachment types for video, audio and PDF, with simple inline players/viewers.
- Import screen: pick file, preview (journals, entry and media counts), choose target journals, progress, final report.

Done when: a real multi-journal Day One export imports completely, importing it twice creates no duplicates, and the report lists every missing media file.

### M4 — Calendar and On This Day

Status: implemented on branch `m4-calendar`. The calendar is a custom Compose grid (no calendar library) in a `HorizontalPager`; each visible month runs one indexed `GROUP BY localDate` query, so swiping cost does not grow with the journal. The calendar shows every journal (no journal filter yet). On This Day appears as a card at the top of the timeline (following its journal filter) and opens a full screen grouped by "N years ago"; on 28 February in non-leap years it also shows 29 February entries. The "Done when" scroll test with ten years of imported entries still needs a device run.

- Month grid with a marker on days that have entries; swipe between months; jump to a year/month.
- Tapping a day lists its entries; tapping an empty day starts an entry dated that day.
- On This Day: entries from the same day in previous years, as a timeline section and a screen.

Done when: scrolling ten years of imported entries in the calendar stays smooth.

### M5 — Map and location

Status: implemented on branch `m5-map`. MapLibre Android 12.3.1 (OpenGL ES; 13.x defaults to Vulkan and needs Kotlin 2.2) with OpenFreeMap's Liberty style; nothing is fetched until the user allows it, on the map's first open or in Settings → Network. Pins cluster in a GeoJSON source fed by an ID-and-coordinates query; tapping a cluster, or pins that still overlap at full zoom, lists the entries. The location picker takes the device position (platform `LocationManager`, permission asked on tap), a search, or the map centre, and the place name is always editable. Place lookup is a separate opt-in: the platform `Geocoder`, falling back to Nominatim when the geocoder is missing or answers nothing. An added photo's EXIF location and date are offered as a suggestion, not applied. Checked on an API 37 emulator with Play Services disabled: location fix, naming, pins, clusters. "Imported Day One locations appear" is covered by the shared query and tests, not yet by a real export.
- Add location to an entry: current location (permission requested at that moment, never at launch), pick on map, or search.
- Map screen with clustered entry pins using MapLibre; tapping a cluster lists entries.
- Place names from reverse geocoding (opt-in; see [ARCHITECTURE.md](ARCHITECTURE.md#maps-and-location)).
- Use photo EXIF location and date as suggestions when a photo is added.

Done when: imported Day One locations appear on the map and new entries can be geotagged with no Google services present.

### M6 — Search and filters

Status: implemented on branch `m6-search`. Search is reached from the timeline's top bar; Tags from Settings, or from the tag filter. Text matching uses an FTS4 index over a plain-text copy of each body (`entry.searchText`). Every word must match as a word prefix, and quoting each word keeps FTS operators inert. Results are newest first, not ranked by relevance, and carry a snippet with the matches highlighted, ignoring case and accents. Filters are plain SQL conditions and combine freely; several tags or attachment kinds mean "all of them". Renaming a tag to an existing name merges the two. The 10,000-entry test runs on the JVM under Robolectric, not on a phone, so the 200 ms target still needs a device check.

- Full-text search over entry text using SQLite FTS, with highlighted results.
- Filters, combinable: journal, tag, favourite, date range, has photo/video/audio/PDF, has location.
- Tag browser with counts; rename and merge tags.

Done when: searching a 10,000-entry database returns results in under 200 ms on a mid-range phone.

### M7 — Export and backup

Status: implemented on branch `m7-export`. Settings → Export writes a Yantja archive, a Markdown folder, Day One JSON or a PDF, scoped by journals, tags (any of them) and dates, as foreground work through the system save dialog; an entry's menu exports or shares just that entry. Settings → Import restores archives as well as Day One exports. Settings → Backups writes metadata-only archives to a folder the user picks, daily or weekly, with media copied incrementally into a shared `media/` folder and old archives pruned; a daily maintenance job also purges the trash and warns when backups are overdue. The round trip (export everything, import into an empty database, compare every table) passes in a JVM test, and a Day One-format export imports back through Yantja's own Day One importer. Still unchecked: importing a Yantja Day One export into Day One itself, a real PDF file and the share sheet on a device (Robolectric can't make PDF pages), and backups to a real synced folder.

- Yantja archive export/import, Markdown export, Day One-compatible JSON export, PDF export — see [EXPORT_AND_BACKUP.md](EXPORT_AND_BACKUP.md).
- Scheduled automatic backups to a user-chosen folder.

Done when: export → wipe app data → import restores the database byte-for-byte equivalent in content, and a Yantja Day One-format export imports into Day One.

### M8 — Privacy and security

- App lock with biometrics and a PIN fallback; lock on background after a configurable delay; hide content in the recents screen.
- Database encryption with SQLCipher, key held in the Android Keystore.
- Optional passphrase encryption of backup archives.

Done when: the database file is unreadable without the device key and the app cannot be opened past the lock screen.

### M9 — Polish

Reminders, templates, statistics and streaks, home screen widget, share-to-Yantja, audio recording, weather, video capture. Each is independent; ship them in whatever order demand suggests.

### 1.0 release

F-Droid metadata and reproducible build, signed GitHub release APK, user-facing help pages, privacy statement.

### Later — sync

The data model is sync-ready from M1 (stable UUIDs, modification timestamps, tombstones instead of hard deletes), but no sync ships in 1.0. The intended first step is **folder sync**: Yantja reads and writes a directory of per-entry files in a user-chosen folder, and the user moves that folder with whatever they already trust (Syncthing, Nextcloud, a USB cable). WebDAV can follow. Design this as its own document when the time comes.

## Risks

| Risk | Mitigation |
| --- | --- |
| The WYSIWYG editor is the hardest piece; Compose rich-text editing is immature | Editor sits behind an interface; a library is evaluated against a round-trip test suite before commitment; the plain Markdown field from M1 remains as a fallback mode ([EDITOR.md](EDITOR.md)) |
| Day One's export format is undocumented and changes | Tolerant parser, unknown fields preserved, fixtures from real exports in the test suite ([DAY_ONE_IMPORT.md](DAY_ONE_IMPORT.md)) |
| Day One exports can be many gigabytes | Streaming import that never extracts the whole archive or holds it in memory |
| Encryption added late forces a data migration | The M8 migration (plain → SQLCipher) is planned and tested as a one-time copy; no schema depends on being unencrypted |
| Map tiles need a network provider | Provider is configurable; the map is the only screen that needs the network, and it says so |

## Decisions for the project owner

Defaults are assumed in these documents; change them here if you disagree.

1. **Android only for 1.0.** Assumed yes. If desktop or iOS matters soon, Kotlin Multiplatform should be chosen in M0, not later.
2. **Distribution.** Assumed F-Droid plus GitHub releases, which is why Google Play Services is excluded.
3. **Encryption default.** Assumed on for everyone from M8, not opt-in.
4. **Sync approach.** Assumed folder sync after 1.0.
5. **Licence.** The repository is MIT. All recommended libraries are Apache-2.0, MIT or BSD compatible; SQLCipher Community Edition is BSD-style.
