# Data model

The database schema, how attachment files are stored, and the Markdown conventions that tie them together.

## Conventions

- **IDs** are UUIDs stored as 32-character uppercase hex strings without hyphens. This is the format Day One uses, so imported entries keep their original IDs and links between entries keep working.
- **Timestamps** are UTC epoch milliseconds (`INTEGER`).
- **Deletes are soft.** Rows carry `deletedAt`; queries filter on it. Tombstones are what a future sync will exchange, so nothing user-created is hard-deleted except by "empty trash" purging rows older than the retention period.
- **`modifiedAt`** is updated on every user-visible change. It drives backups, import conflict handling and, later, sync.

## Tables

### `journal`

| Column | Type | Notes |
| --- | --- | --- |
| `id` | TEXT PK | UUID |
| `name` | TEXT | |
| `color` | INTEGER | ARGB |
| `sortOrder` | INTEGER | User-defined order |
| `createdAt`, `modifiedAt` | INTEGER | |
| `deletedAt` | INTEGER NULL | |

### `entry`

| Column | Type | Notes |
| --- | --- | --- |
| `id` | TEXT PK | UUID |
| `journalId` | TEXT FK → journal | Indexed |
| `body` | TEXT | Markdown; see [Markdown conventions](#markdown-conventions) |
| `preview` | TEXT | Plain-text first ~200 characters, derived on save |
| `searchText` | TEXT | The whole body as plain text (Markdown syntax, images and attachment URIs removed), derived on save; what `entry_fts` indexes. Added in version 4 |
| `entryAt` | INTEGER | The moment the entry is *about*; user-editable; indexed |
| `timeZone` | TEXT | IANA zone ID in effect when written, e.g. `Australia/Adelaide` |
| `isAllDay` | INTEGER | Boolean |
| `localDate` | TEXT | `YYYY-MM-DD` of `entryAt` in `timeZone`; derived on save; indexed |
| `isFavorite` | INTEGER | Boolean |
| `isPinned` | INTEGER | Boolean |
| `isDraft` | INTEGER | Boolean; drafts are hidden from the timeline |
| `latitude`, `longitude` | REAL NULL | |
| `placeName`, `locality`, `adminArea`, `country` | TEXT NULL | |
| `weatherJson` | TEXT NULL | Serialized `Weather` |
| `source` | TEXT NULL | `dayone` for imported entries |
| `extrasJson` | TEXT NULL | Imported fields Yantja does not model yet, kept verbatim |
| `createdAt`, `modifiedAt` | INTEGER | Row bookkeeping; distinct from `entryAt` |
| `deletedAt` | INTEGER NULL | |

Why `localDate` is stored: the calendar and On This Day ask "which entries fall on this calendar day?". The answer depends on the entry's own time zone, not the phone's current one — an entry written at 11 pm in Tokyo belongs to that Tokyo date forever. Computing it once on save makes those queries a simple indexed lookup.

On This Day query: `WHERE substr(localDate, 6) = :monthDay AND substr(localDate, 1, 4) < :thisYear`.

### `tag` and `entry_tag`

| `tag` column | Type | Notes |
| --- | --- | --- |
| `id` | TEXT PK | |
| `name` | TEXT | Unique, compared case-insensitively |

`entry_tag(entryId, tagId)` is the join table with a composite primary key and an index on `tagId`.

### `attachment`

| Column | Type | Notes |
| --- | --- | --- |
| `id` | TEXT PK | UUID; this is what Markdown refers to |
| `entryId` | TEXT FK → entry | Indexed |
| `kind` | TEXT | `photo`, `video`, `audio`, `pdf` |
| `sha256` | TEXT NULL | Content hash and file name; NULL when the file is missing |
| `extension` | TEXT | Lowercase, no dot |
| `mimeType` | TEXT | |
| `sizeBytes` | INTEGER | |
| `width`, `height` | INTEGER NULL | Photos and videos |
| `durationMs` | INTEGER NULL | Audio and video |
| `sortOrder` | INTEGER | Order within the entry |
| `capturedAt` | INTEGER NULL | From EXIF or the import |
| `latitude`, `longitude` | REAL NULL | From EXIF or the import |
| `sourceId` | TEXT NULL | Identifier in the source app, for imports |
| `sourceMd5` | TEXT NULL | Day One names media files by MD5; used to match files during import |
| `extrasJson` | TEXT NULL | |
| `createdAt` | INTEGER | |

An attachment row whose `sha256` is NULL is a **missing attachment**: the entry referenced a file that was not in the import. The UI shows a placeholder, and a later import that contains the file fills it in.

### `entry_fts`

An FTS4 virtual table over `entry.searchText`, kept in sync by Room (`@Fts4(contentEntity = …)`) through triggers on `entry`. It stores no text of its own and is keyed by `entry`'s implicit rowid, so anything that runs `VACUUM` must rebuild it afterwards (`INSERT INTO entry_fts(entry_fts) VALUES('rebuild')`). The `unicode61` tokenizer folds case and removes diacritics, so "cafe" finds "Café"; `remove_diacritics=2` is not used because it needs SQLite 3.27, newer than Android 8's. Indexing plain text rather than the Markdown body keeps `yantja://attachment/…` URIs and link targets out of results. Tags, journals, dates, attachments and location are filters on their own columns and join tables, not FTS.

Schema version 4 adds `entry.searchText` and this table (`MIGRATION_3_4`, which fills `searchText` from every body and rebuilds the index).

### `template` (M9)

`id`, `name`, `body`, `defaultTagsJson`, `sortOrder`.

### `import_session` (M3)

Records each import: `id`, `source`, `fileName`, `startedAt`, `finishedAt`, `status` (`running`, `completed`, `failed`, `cancelled`, `interrupted`), counts of entries created/updated/skipped/skipped-because-trashed, media imported/missing, and `warningsJson`, a JSON list of warnings (capped at 2,000). It backs the import report screen and lets an interrupted import be recognised and re-run.

Schema version 3 adds this table and an index on `attachment.sourceMd5`, which the import's media pass looks up once per file (`MIGRATION_2_3`).

## Domain models

`core.model` mirrors the tables with idiomatic types: `Instant`, `ZoneId`, `LocalDate`, a `Location` value class grouping the coordinate and place columns, and `Entry.tags: List<Tag>`. Repositories map between entities and models; UI code never sees an entity.

## Migrations

- Export the Room schema to `app/schemas/` and commit it.
- Every schema change ships with a `Migration` and a migration test. Destructive fallback is never enabled, including in debug builds once M1 is merged.

## Media storage

Attachment files live in app-internal storage, addressed by content hash:

```
files/media/<first two hex chars of sha256>/<sha256>.<extension>
cache/thumbs/<sha256>_<size>.webp
```

- **Writing:** stream the source into a temporary file while hashing it, then atomically rename into place. If the target already exists, discard the temporary file. Identical files are therefore stored once, however many entries use them.
- **Deleting:** removing an attachment deletes its row. A periodic job deletes files that no row references. Never delete a file inline, because another row may share it.
- **Originals are kept untouched.** No re-encoding or EXIF stripping on import. Stripping location metadata is an option at *export/share* time.
- **Thumbnails** are generated on demand and are disposable.
- **Garbage collection** (`MediaFiles.collectGarbage`) deletes files whose hash no attachment row refers to, plus leftover temporary files. It skips files modified in the last hour, because a file is written before the row that refers to it.

The `attachment` table arrived in schema version 2 (`MIGRATION_1_2` in `core/database/Migrations.kt`). `MigrationTest` builds each exported schema from `app/schemas`, fills it, and opens it with the current database so that Room validates the migrated schema.

## Markdown conventions

`entry.body` is CommonMark plus these GitHub-flavoured extensions: strikethrough, task lists, tables, autolinks.

### Title

There is no title column. An entry's title is its first line when that line is a heading; otherwise the entry has no title and lists show the preview. This matches Day One and keeps the body self-contained.

### Attachments

Attachments are referenced inline with standard image syntax and a custom URI scheme:

```markdown
![optional caption](yantja://attachment/0F3C2A9E5B7D4E1A9C8B7A6D5E4F3A2B)
```

The same syntax is used for every kind; the renderer looks up the attachment's `kind` to decide whether to draw a photo, a video player, an audio player or a PDF card. Consecutive photo references with nothing between them render as a gallery.

Attachments that belong to an entry but are not referenced in the body are shown after the text, in `sortOrder`.

### Links between entries

```markdown
[that day in Hahndorf](yantja://entry/8A7B6C5D4E3F2A1B0C9D8E7F6A5B4C3D)
```

### Portability

Because these are ordinary Markdown links and images, an exported entry is readable in any Markdown tool. Exporters rewrite the `yantja://` URIs to relative file paths ([EXPORT_AND_BACKUP.md](EXPORT_AND_BACKUP.md)).
