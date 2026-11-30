# Export and backup

Milestone M7 in [PLAN.md](PLAN.md). Yantja has no cloud account, so export is both the user's guarantee against lock-in and their only backup.

## Formats

| Format | Purpose | Lossless | Re-importable |
| --- | --- | --- | --- |
| **Yantja archive** (`.yantja.zip`) | Backup, moving to a new phone | Yes | Yes |
| **Markdown folder** (zip) | Reading or using the journal in other tools | Text and media yes; some metadata in front matter only | Not in 1.0 |
| **Day One JSON** (zip) | Moving to Day One or any app that imports its format | No (Yantja-only data is dropped) | Yes, via the Day One importer |
| **PDF** | Reading, printing, sharing | No | No |

All exports can be limited to chosen journals, a date range and tags, and can cover a single entry from the entry's menu.

### Yantja archive

```
backup-2026-11-29.yantja.zip
├── manifest.json          format version, app version, created time, counts
├── journals.json
├── tags.json
├── templates.json
├── entries/
│   └── <journalId>.jsonl  one JSON object per line, one line per entry
└── media/
    └── <sha256>.<ext>
```

- An entry line contains every column of `entry`, its tag IDs and its attachment rows, including `extrasJson`, drafts and trashed entries.
- JSON Lines keeps export and import streaming: neither side ever holds a whole journal in memory.
- `manifest.json` carries a `formatVersion` integer. Import refuses a newer version with a clear message and migrates older ones.
- Import follows the same idempotency rules as the Day One importer ([DAY_ONE_IMPORT.md](DAY_ONE_IMPORT.md#idempotency)) and reuses its two-pass streaming design and report screen.
- **Encryption (M8):** optionally encrypt the archive with a passphrase, using a standard authenticated scheme and a memory-hard key derivation function. The passphrase is never stored; say plainly that a forgotten passphrase means an unrecoverable backup.

### Markdown folder

```
Journal name/
├── 2023/
│   └── 2023-05-01 Morning at the market.md
└── media/
    └── <sha256>.jpeg
```

Each file starts with YAML front matter (`id`, `date`, `timezone`, `tags`, `favorite`, `location`, `weather`) followed by the body. `yantja://attachment/…` references are rewritten to relative paths (`../media/<sha256>.jpeg`) and `yantja://entry/…` links to relative links to the target file. File names are the local date plus the title or first words, sanitised and de-duplicated.

### Day One JSON

Writes the layout in [DAY_ONE_IMPORT.md](DAY_ONE_IMPORT.md#archive-layout), the reverse of the importer's mapping: media files named by MD5, attachment references rewritten to `dayone-moment` links, and `extrasJson` fields from a previous Day One import written back out. The acceptance test is that the result imports into Day One, checked by hand each release since it cannot be automated.

### PDF

Render with the platform's `PdfDocument`, one entry flowing after another, with options for page size, whether to include photos, and which metadata to show. Keep it simple; this is for reading, not for round-tripping.

## Automatic backups

- The user picks a folder once with the system folder picker (`ACTION_OPEN_DOCUMENT_TREE`); Yantja keeps a persistable permission to it. Pointing it at a folder synced by Syncthing or Nextcloud gives off-device backup with no network code in Yantja.
- A periodic WorkManager job (daily or weekly; only while charging by default) writes a Yantja archive there.
- **Media is incremental.** Because media files are named by content hash and never change, the backup folder keeps a shared `media/` directory and each run copies only files that are not there yet. Each run writes a new small metadata archive beside it.
- Keep the last *N* metadata archives (default 7) and delete older ones. Media that no retained archive references is removed.
- Show the last successful backup time in Settings, and raise a notification if backups have failed for a week.

## Implementation notes

- Exports run in a foreground WorkManager job with progress, like imports.
- Write to the destination through the Storage Access Framework (`ACTION_CREATE_DOCUMENT`), streaming with `ZipOutputStream`. Store media uncompressed (`STORED`); JPEG, HEIC and video don't compress and trying wastes time.
- Sharing a single entry goes through `FileProvider` with a temporary read grant. Offer to strip location metadata from shared photos.
- The round-trip test: generate a database, export a Yantja archive, import into an empty database, and assert that every table matches.
