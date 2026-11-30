# Importing from Day One

How Day One exports journals, and how Yantja reads them. Milestone M3 in [PLAN.md](PLAN.md).

> **Verify before relying on field-level details.** Day One does not publish a specification for its JSON export. The export options and archive layout below come from Day One's [Exporting entries](https://dayoneapp.com/guides/tips-and-tutorials/exporting-entries/) guide. The JSON field names and the `dayone-moment` link forms are recorded from knowledge of real exports and have **not** been checked against a current export file as part of writing this document. The first task of M3 is to make a fresh export, compare it against the [field reference](#field-reference), and correct this document.

## What Day One can export

| Format | Contents | Use to Yantja |
| --- | --- | --- |
| **JSON** (zip) | One `.json` file per journal with every entry and its metadata, plus media folders | **The import format.** The only one that is complete |
| Plain text / Markdown (zip) | One text file with all entries; photos are referenced, not included | Not supported; loses metadata and media |
| PDF | Formatted pages for reading and printing | Not importable |
| CSV (iOS and Android) | Entry text and date only | Not supported |

JSON export is available on every Day One platform: iOS, macOS, Android, web and Windows.

### What to tell users

Put this on the import screen, since a bad export is the commonest cause of a bad import.

- **Export as JSON.** In Day One: *Settings → Import/Export* on iOS, *File → Export* on macOS, *Settings → Export* on Android, *Journal Settings → Export Journal* on web and Windows.
- **Include media.** On web and Windows, choose the option that includes media.
- **On Android, turn off "Optimize Local Media Storage" first** and let sync finish, or the export will contain reduced or missing media.
- **Check for warnings.** Day One reports media it could not download; those files will be absent from the archive. Yantja will list them too.
- **Web and Windows exports sometimes fail** or produce an empty zip. If that happens, try another browser or export from the iOS or macOS app.
- The export can be of one journal or all of them, and on iOS, macOS and Android can be limited to a date range.

## Archive layout

```
Export.zip
├── Journal.json           one file per journal, named after the journal
├── Travel.json
├── photos/
│   └── <md5>.<ext>        e.g. 3f2a…c9.jpeg
├── videos/
│   └── <md5>.<ext>
├── audios/
│   └── <md5>.m4a
└── pdfs/
    └── <md5>.pdf
```

Media files are named by the MD5 hash of their content. The JSON refers to a media item by an `identifier`, and carries its `md5`; the MD5 is the link from JSON to file.

## JSON structure

```json
{
  "metadata": { "version": "1.0" },
  "entries": [
    {
      "uuid": "8A7B6C5D4E3F2A1B0C9D8E7F6A5B4C3D",
      "creationDate": "2023-05-01T08:15:30Z",
      "modifiedDate": "2023-05-02T10:00:00Z",
      "timeZone": "Australia/Adelaide",
      "isAllDay": false,
      "starred": true,
      "isPinned": false,
      "text": "# Morning at the market\n\nBought far too many apples\\.\n\n![](dayone-moment://0F3C2A9E5B7D4E1A9C8B7A6D5E4F3A2B)",
      "richText": "{\"contents\":[…],\"meta\":{…}}",
      "tags": ["food", "weekend"],
      "location": {
        "latitude": -34.9285,
        "longitude": 138.6007,
        "placeName": "Adelaide Central Market",
        "localityName": "Adelaide",
        "administrativeArea": "SA",
        "country": "Australia"
      },
      "weather": {
        "conditionsDescription": "Mostly Sunny",
        "temperatureCelsius": 18,
        "weatherCode": "mostly-sunny"
      },
      "photos": [
        {
          "identifier": "0F3C2A9E5B7D4E1A9C8B7A6D5E4F3A2B",
          "md5": "3f2a…c9",
          "type": "jpeg",
          "orderInEntry": 0,
          "width": 4032,
          "height": 3024,
          "date": "2023-05-01T08:10:02Z"
        }
      ]
    }
  ]
}
```

### Field reference

Every field is optional except `uuid` and `creationDate`. Expect fields not listed here.

| Day One field | Type | Yantja destination |
| --- | --- | --- |
| `uuid` | 32 hex chars | `entry.id` (kept as is) |
| `creationDate` | ISO-8601 UTC | `entry.entryAt` |
| `modifiedDate` | ISO-8601 UTC | `entry.modifiedAt` |
| `timeZone` | IANA zone ID | `entry.timeZone`; fall back to UTC if unparseable and add a warning |
| `isAllDay` | boolean | `entry.isAllDay` |
| `starred` | boolean | `entry.isFavorite` |
| `isPinned` | boolean | `entry.isPinned` |
| `text` | Markdown | `entry.body` after [text conversion](#text-conversion) |
| `richText` | JSON string | Ignored when `text` is present; kept in `extrasJson` |
| `tags` | string array | `tag` + `entry_tag` |
| `location.latitude`, `.longitude` | number | `entry.latitude`, `entry.longitude` |
| `location.placeName`, `.localityName`, `.administrativeArea`, `.country` | string | `entry.placeName`, `locality`, `adminArea`, `country` |
| `weather` | object | `entry.weatherJson` (mapped fields: conditions, temperature, code; the rest preserved) |
| `photos[]`, `videos[]`, `audios[]`, `pdfAttachments[]` | arrays | `attachment` rows; see below |
| `creationDevice`, `creationDeviceType`, `creationOSName`, `creationOSVersion`, `duration`, `editingTime`, `userActivity`, `music`, anything else | various | `entry.extrasJson`, verbatim |

Media item fields:

| Day One field | Yantja destination |
| --- | --- |
| `identifier` | `attachment.sourceId`; also the new `attachment.id` |
| `md5` | `attachment.sourceMd5` |
| `type` (photos, videos) or `format` (audio) | `attachment.extension` |
| `orderInEntry` | `attachment.sortOrder` |
| `width`, `height`, `duration`, `fileSize` | corresponding columns |
| `date` | `attachment.capturedAt` |
| `location` | `attachment.latitude`, `longitude` |
| camera and lens fields, `favorite`, `isSketch`, anything else | `attachment.extrasJson` |

### Text conversion

`text` is Markdown with three Day One peculiarities. Handle them in this order.

1. **Media placeholders.** Media appears as an image whose URL uses the `dayone-moment` scheme. Rewrite each to Yantja's form, `![](yantja://attachment/<id>)`:

   | Day One | Kind |
   | --- | --- |
   | `![](dayone-moment://<identifier>)` | photo |
   | `![](dayone-moment:/video/<identifier>)` | video |
   | `![](dayone-moment:/audio/<identifier>)` | audio |
   | `![](dayone-moment:/pdfAttachment/<identifier>)` | PDF |

   Match the scheme loosely (`dayone-moment:` followed by any path, identifier last) so that a variant this table missed still resolves. A placeholder whose identifier matches no media item is left in the text untouched and reported as a warning.

2. **Backslash escapes.** Day One escapes punctuation heavily, producing text like `10\.30am \- coffee\!`. These are valid Markdown escapes and render correctly, but they make the source ugly. Remove a backslash only where doing so cannot change meaning — the escaped character would not start or continue any Markdown construct at that position. When unsure, keep the escape. Put this in its own function with its own tests; it is the likeliest source of subtle corruption.

3. **Links to other entries.** Rewrite `dayone://view?entryId=<uuid>` (and the older `dayone2://` form) to `yantja://entry/<uuid>`. Because UUIDs are preserved, the links resolve whenever the target entry is also imported.

Media listed in the entry's arrays but never referenced in `text` still become attachments; they display after the body ([DATA_MODEL.md](DATA_MODEL.md#attachments)).

Leave everything else alone. The editor's raw-block handling ([EDITOR.md](EDITOR.md)) takes care of constructs Yantja does not understand.

## Importer design

### Constraints

- An export can be tens of gigabytes. The app may not have room for the zip *and* an extracted copy *and* the imported media, so the archive is **never extracted to disk**.
- The file arrives as a `content://` URI from the system file picker (`ACTION_OPEN_DOCUMENT`), which gives a stream, not random access.
- Zip entries come in arbitrary order; a journal's JSON may come after its media.
- The import must survive the app being backgrounded, and must be safe to run again after an interruption.

### Two passes over the stream

Open the URI twice with `ZipInputStream`.

**Pass 1 — metadata.** Read only the top-level `*.json` entries and skip everything else. For each journal file, parse `entries` **as a stream**, one entry at a time, rather than loading the document: a long-lived journal's JSON can exceed 100 MB. For each entry, in one database transaction: convert the text, upsert the entry and tags, and create attachment rows with `sourceMd5` set and `sha256` NULL. After this pass every entry exists and every expected media file is a "missing attachment" row.

**Pass 2 — media.** Read the archive again, this time taking only entries under `photos/`, `videos/`, `audios/` and `pdfs/`. For each, take the MD5 from the file name, look up attachment rows waiting for it, stream the bytes into the media store (hashing as it goes; see [DATA_MODEL.md](DATA_MODEL.md#media-storage)), and fill in `sha256` and size on those rows. Skip files nothing is waiting for.

Whatever still has a NULL `sha256` at the end is reported as missing.

The preview shown before importing is pass 1 run in a counting-only mode.

### Structure

```
feature/importer/dayone
├── DayOneModels.kt        @Serializable classes for the JSON; all fields nullable
├── DayOneArchive.kt       Opens the URI; exposes journals() and media() as sequences
├── DayOneTextConverter.kt Pure function: Day One text + media map → Yantja Markdown
├── DayOneMapper.kt        Pure functions: Day One models → domain models
├── DayOneImporter.kt      Orchestrates the two passes; emits progress
└── DayOneImportWorker.kt  WorkManager foreground worker
```

`DayOneTextConverter` and `DayOneMapper` have no Android dependencies and carry most of the tests.

### Parsing rules

- Configure JSON with `ignoreUnknownKeys = true`, `isLenient = true`, `coerceInputValues = true`. Every model field is nullable with a default.
- To preserve unknown fields, decode each entry first as a `JsonObject`, build the typed model from it, and write the keys the model did not consume to `extrasJson`.
- One malformed entry must not abort the import. Catch per entry, record a warning with the entry's UUID and date if readable, and continue.
- Treat everything in the archive as untrusted input: never use a zip entry's name as a file path (media goes to a hash-derived path, so path traversal is impossible by construction); cap the size of any single JSON entry held in memory; check free space before pass 2 and stop cleanly with a clear message if it runs out.

### Journals

By default each `<Name>.json` becomes a journal called `<Name>`, reusing an existing journal with that name. The preview screen lets the user remap each to another journal or skip it.

### Idempotency

Entries keep their Day One UUID as their ID, so a repeated import finds them.

| Situation | Action |
| --- | --- |
| Entry ID not in the database | Insert |
| Present, and the import's `modifiedDate` is newer than `entry.modifiedAt` | Update from the import |
| Present, and not newer | Skip — this protects edits made in Yantja |
| Present but in the trash | Skip, and count it in the report |
| Attachment row exists with a file | Skip the media file |
| Attachment row exists without a file | Fill it in |

This makes three things work without special code: resuming an interrupted import, importing a newer export of the same journal later, and repairing missing media by importing an archive that contains it.

### Import report

Stored in `import_session` and shown at the end: entries created, updated and skipped; media imported and missing; and each warning with a link to the affected entry. Missing media stays visible on its entry as a placeholder so the user can find and fix it.

## Testing

- **Fixtures.** Build small Day One-format archives in `app/src/test/resources/dayone/`: a minimal journal; one entry of every media kind; unreferenced media; a missing media file; an unknown top-level field and unknown media field; a malformed entry between two good ones; an entry with every escape character; cross-entry links; an all-day entry; an entry in a UTC+14 zone near midnight.
- **Real exports.** Compare against at least one real export from each of iOS/macOS, Android and web, since they are produced by different code. Keep these out of the repository; they are someone's diary. Derive anonymised fixtures from anything they reveal.
- **Properties.** Importing twice changes nothing the second time. Importing, editing in Yantja, and re-importing keeps the edit. Interrupting pass 2 and re-running completes the import.
- **Scale.** A generated archive of 20,000 entries and 20 GB imports within the memory limits of a 4 GB device.

## As built (M3)

Where the implementation differs from or adds to the design above.

- **Package.** `feature/importer` holds the source-neutral pieces (`ImportModels`, `ImportRepository`, `DayOneImportWorker`, the screen); `feature/importer/dayone` holds `DayOneArchive`, `DayOneTextConverter`, `DayOneMapper` and `DayOneImporter`. There are no `@Serializable` Day One models: each entry is read into a `JsonObject` (by `android.util.JsonReader`, streaming over the `entries` array) and the mapper picks fields out of it, so unknown keys go to `extrasJson` without a second decode.
- **Entry cap.** A single entry larger than 64 M characters ends its journal file with an `UnreadableJournal` warning.
- **Unreferenced media and media-only entries.** Media the text does not mention is appended to the body as `![](yantja://attachment/<id>)` references, so it shows after the text, and an entry with only media is not a hidden draft.
- **Attachment IDs.** An attachment keeps its Day One identifier as its ID, unless that ID belongs to another entry's attachment, in which case it gets a new ID. On re-import, the existing row with the same `sourceId` on that entry is reused.
- **Updates.** An update from a newer export keeps the entry's current journal (the user may have moved it) and its `createdAt`.
- **Escapes.** `removeRedundantEscapes` leaves alone lines inside or opening fenced code, indented code, and any line with a backtick or `<`. It keeps an escape when only indentation or block markers precede it on the line. It keeps `!` before `[`, parentheses on a line with brackets, `.` that could form a domain name, and closing heading `#`s. A test renders a generated corpus with the app's commonmark configuration before and after, and requires identical HTML.
- **Space.** Before each media file, free space must exceed the file's size plus 50 MB; otherwise the import stops with status `failed` and an `out-of-space` warning.
- **Sessions.** `import_session` (schema version 3) stores counts, status and up to 2,000 warnings as JSON. At startup, sessions left `running` become `interrupted`; WorkManager reruns the worker, which marks its session running again.
- **Background.** The import runs as an expedited `CoroutineWorker` in the foreground with a `dataSync` notification. The file's read permission is made persistent so that a restarted worker can reopen it. Cancelling marks the session `cancelled`; importing the same file again carries on.
- **Viewing media.** Video, audio and PDF attachments render as cards that open the file in another app through the FileProvider (`files/media/`, read-only, per file). Inline players are left for later.
- **Not yet verified against a real export.** The field names above still need checking against current exports from iOS/macOS, Android and web.

## Later: other sources

The importer package is laid out so that other sources (a folder of Markdown files, Journey, Diarium) can sit beside `dayone` and share the media store, progress reporting, `import_session` and report screen. Do not generalise until the second importer is actually being written.
