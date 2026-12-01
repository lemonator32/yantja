# Architecture

How Yantja is put together. Read [PLAN.md](PLAN.md) first for what is being built and when.

## Overview

Yantja is a single-activity Android app written in Kotlin with Jetpack Compose. It follows the standard Android layering, with one-way data flow:

```
UI (Compose screens)  ──events──▶  ViewModel  ──calls──▶  Repository  ──▶  Room / files
        ▲                              │                       │
        └────────── UiState (StateFlow) ◀──── Flow ◀───────────┘
```

- **UI** renders a `UiState` and sends events. It holds no business logic.
- **ViewModels** turn repository flows into `UiState` and handle events.
- **Repositories** are the only way to reach data. They expose domain models, never Room entities.
- **Data sources** are Room (structured data), the media store (attachment files) and DataStore (settings).

The database is the single source of truth. Screens observe it with `Flow`; nothing caches entries in memory across screens.

## Package layout

Start with the one `:app` module. Split into Gradle modules only when build times or boundaries demand it; the packages below are drawn so that the split is mechanical.

```
com.yantja.app
├── YantjaApp.kt            Application class (Hilt entry point)
├── MainActivity.kt
├── core
│   ├── model               Domain models: Entry, Journal, Tag, Attachment, Location…
│   ├── database            Room database, entities, DAOs, migrations, converters
│   ├── media               MediaStore: content-addressed attachment files, thumbnails
│   ├── markdown            Parser, serializer, attachment-reference helpers
│   ├── data                Repositories and their implementations
│   ├── settings            DataStore-backed preferences
│   └── ui                  Theme, shared composables
├── feature
│   ├── timeline
│   ├── entry               Entry viewer/editor screen and metadata sheets
│   ├── editor              The WYSIWYG Markdown editor component
│   ├── calendar
│   ├── map
│   ├── search
│   ├── journals
│   ├── settings
│   ├── importer
│   │   └── dayone          Day One format models, parser, mapper
│   ├── export
│   └── lock                App lock
└── navigation              Routes and the NavHost
```

Rules:

- `feature.*` packages depend on `core.*`, never on each other. Cross-feature navigation goes through `navigation`. The one exception is `feature.editor`, a component rather than a screen: `feature.entry` hosts it.
- `core.model` has no Android or Room imports.
- `feature.importer.dayone` models exist only to read Day One's JSON; they are mapped to `core.model` and never leave that package.

## Libraries

Chosen to be open source and free of Google Play Services. Pin versions in `gradle/libs.versions.toml` at the latest stable release when each is first added.

| Concern | Library | Notes |
| --- | --- | --- |
| UI | Jetpack Compose, Material 3 | Already in the project |
| Navigation | Navigation Compose | Type-safe routes with `@Serializable` route classes |
| Dependency injection | Hilt (via KSP) | |
| Database | Room (via KSP) | FTS for search; SQLCipher added in M8 |
| Settings | DataStore Preferences | |
| Async | kotlinx.coroutines, Flow | |
| JSON | kotlinx.serialization | Lenient configuration for imports |
| Background work | WorkManager | Imports, exports, backups, reminders |
| Images | Coil 3 | Thumbnails and inline images |
| Paging | Paging 3 | Timeline and search results |
| Markdown parsing | commonmark-java with the autolink, strikethrough, tables and task-list extensions | Chosen in M2 for its per-node source spans; see [EDITOR.md](EDITOR.md) |
| Photo metadata | `androidx.exifinterface` | Dimensions, capture time and location of added photos |
| Calendar | Custom Compose grid, or `com.kizitonwose.calendar:compose` | Use the library unless it gets in the way |
| Map | MapLibre Native for Android | No API key needed for the library itself |
| Video/audio playback | Media3 ExoPlayer | |
| Biometrics | `androidx.biometric` | |
| Encryption | SQLCipher for Android, Android Keystore | |
| Testing | JUnit, Turbine, Robolectric, Compose UI Test | |

## State and navigation

- Each screen has one `ViewModel` exposing one `StateFlow<UiState>`, collected with `collectAsStateWithLifecycle()`.
- `UiState` is an immutable data class (or a sealed interface when a screen has distinct loading/empty/content states).
- One-off effects (navigate, show snackbar) are modelled as state that the UI consumes and acknowledges, not as channels.
- Top-level destinations: Timeline, Calendar, Map. Search and Settings are reached from the top bar. The entry screen is a full-screen destination taking an entry ID, or `null` plus optional presets (date, journal, shared content) for a new entry.

## Saving entries

Autosave is a correctness feature, not a convenience.

- The entry is created in the database when the first character is typed, flagged as a draft until it has content.
- Edits are debounced (about 500 ms) and written on a scope that outlives the screen, so a save finishes even if the user leaves immediately.
- Saves also flush on `onStop`.
- An empty draft is deleted when the screen closes.
- There is no Save button. There is undo within the editing session.
- An existing entry the user empties goes to the trash when the screen closes, rather than being deleted.

- Attachments are added to the database as soon as they are picked, creating the entry if needed. When the screen closes, attachments the body referred to during the session but no longer does are deleted; until then, undo can bring them back. Their files are removed later by the media garbage collection (see [DATA_MODEL.md](DATA_MODEL.md#media-storage)), which runs at app start after the trash purge.

The implementation is `feature.entry.Autosaver` on the `@ApplicationScope` coroutine scope; `EntryViewModelTest` covers each rule above.

## Trash

Deleting a journal or an entry sets `deletedAt`. A journal and the entries in it are trashed with one shared timestamp, so restoring the journal brings back exactly those entries and not ones the user had trashed separately before; restoring an entry whose journal is in the trash restores the journal too. Items older than 30 days are purged by a daily WorkManager maintenance job, which also deletes media no row refers to and checks that backups are not overdue, and "Empty trash" purges everything at once.

## Background work

Imports, exports and backups run in WorkManager as foreground, long-running work with a progress notification, because they can take minutes and must survive the app being backgrounded. Each exposes progress through `WorkInfo` so the UI can show it. They are written to be resumable or safely re-runnable; see [DAY_ONE_IMPORT.md](DAY_ONE_IMPORT.md#idempotency).

## Maps and location

- **Rendering:** MapLibre Native. The tile style URL is a setting. Ship with an OpenStreetMap-based provider whose terms allow app use (OpenFreeMap is the working assumption; confirm its terms before release) and show the attribution the provider requires.
- **Privacy:** map tiles are the one feature that needs the network. Requesting tiles reveals the viewed area to the provider. The first time the map opens, say so and let the user choose.
- **Getting location:** `LocationManager` from the platform, not the fused provider from Play Services. Ask for permission only when the user taps "add location".
- **Reverse geocoding:** opt-in ("Place names" in Settings → Network). `android.location.Geocoder` first; when it is missing or answers nothing (common without Play Services, even though `Geocoder.isPresent()` says true), Nominatim within its usage policy (identifies the app, at most one request per second, answers cached). Without either, coordinates are stored and the user types a place name.
- **Clustering:** MapLibre's GeoJSON source clustering, fed by a query that returns only ID and coordinates. Cluster labels use a font the style itself names: a glyph server serves only its own fonts, and a missing one stalls the whole source.
- **Settings:** network choices live in DataStore (`core.settings.SettingsRepository`); every feature that touches the network is listed under Settings → Network and starts off.

## Security and privacy

- **No network by default.** The manifest gets `INTERNET` only when the map lands (M5). Every network feature is opt-in and listed in one Settings screen.
- **No analytics, no crash reporting service.** Crashes can be exported by the user as a text file to attach to an issue.
- **Platform backup off.** `android:allowBackup` is currently `true` in the manifest; set it to `false` in M0. Otherwise the journal is copied to the user's Google account outside Yantja's control and, after M8, without Yantja's encryption. Yantja's own backup feature replaces it.
- **App lock (M8):** `BiometricPrompt` with a PIN fallback; `FLAG_SECURE` while locked and, as a setting, always.
- **Encryption at rest (M8):** SQLCipher database with a random key wrapped by an Android Keystore key. Media files are encrypted with a per-file stream cipher keyed from the same master key. Details are designed in M8; nothing earlier may assume files are readable by other apps.
- **Attachments are private.** Media lives in app-internal storage and is shared outward only through a `FileProvider` with temporary grants.

## Performance targets

- Cold start to a populated timeline in under one second on a mid-range device.
- Timeline and calendar never load full entry bodies; they query a lightweight projection (ID, date, preview text, first attachment).
- Target data size: 20,000 entries and 50 GB of media. Tests include a generated database at that entry count.

## Accessibility and localisation

- All user-visible strings live in `strings.xml` from the first commit; no hard-coded text in composables.
- Every interactive element has a content description and a 48 dp touch target.
- Layouts are tested at 200% font scale and with TalkBack.
- Dates, times and first day of week follow the device locale; never format dates by hand.
