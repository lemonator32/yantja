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

**As built.** Export › Day One JSON writes one `<Journal name>.json` per journal and the media under `photos/`, `videos/`, `audios/` and `pdfs/`, named by MD5 (computed at export; Yantja stores SHA-256). `yantja://attachment/<id>` becomes a `dayone-moment` placeholder carrying the attachment's Day One identifier (its `sourceId` when it came from Day One, else its own ID), and `yantja://entry/<id>` becomes `dayone://view?entryId=<id>`. Fields kept in `extrasJson` go back out, except `richText`: it is Day One's copy of the text, would be stale after an edit here, and Day One would prefer it to the Markdown. Drafts and trashed entries are left out. A test exports and imports the result through Yantja's own Day One importer and checks the entries, tags, places, weather and photo come back. Importing into Day One itself still needs a manual check before each release.

### PDF

Render with the platform's `PdfDocument`, one entry flowing after another, with options for page size, whether to include photos, and which metadata to show. Keep it simple; this is for reading, not for round-tripping.

**As built.** Export › PDF renders with `PdfDocument`: A4 or US Letter (defaulting by the device's country), with photos or without, with place and tags or without. Each journal starts on a new page with its name (left off for a single entry). Entries are separated by a rule. The text is laid out from the editor's blocks: headings, emphasis, code, quotes with a bar, nested, numbered and task lists, dividers, and anything else as plain text. Text breaks between pages at line boundaries. A photo is scaled to fit the page width and 60% of its height, never above 96 dpi, decoded at about 150 dpi and turned upright from its EXIF. It moves to the next page whole. Video, audio and PDF attachments show as a labelled line. The document is held in memory until it is written, so a very long journal with many photos is best exported in date ranges. Tests lay out every block kind onto bitmap pages; writing the PDF file itself is checked on a device, because Robolectric's `PdfDocument` cannot make pages.

## Automatic backups

- The user picks a folder once with the system folder picker (`ACTION_OPEN_DOCUMENT_TREE`); Yantja keeps a persistable permission to it. Pointing it at a folder synced by Syncthing or Nextcloud gives off-device backup with no network code in Yantja.
- A periodic WorkManager job (daily or weekly; only while charging by default) writes a Yantja archive there.
- **Media is incremental.** Because media files are named by content hash and never change, the backup folder keeps a shared `media/` directory and each run copies only files that are not there yet. Each run writes a new small metadata archive beside it.
- Keep the last *N* metadata archives (default 7) and delete older ones. Media that no retained archive references is removed.
- Show the last successful backup time in Settings, and raise a notification if backups have failed for a week.

### As built

- **Settings › Backups** picks the folder, turns automatic backups on or off, sets daily or weekly, "only while charging" (on by default; battery-not-low and storage-not-low always apply), and how many archives to keep (3, 7, 14 or 30). "Back up now" runs one at once. Choosing a folder turns backups on. The Settings row shows the last successful backup, or that the last one failed.
- Each run first copies media the folder's `media/` lacks. A file with the same name and size counts as already there; one of a different size is copied again. It then writes `backup-YYYY-MM-DD-HHmmss.yantja.zip`, a metadata-only archive (`mediaIncluded: false`) of everything, drafts and trash included. The archive is built in the app's cache first and copied in at the end, so a failed run never leaves a half-written archive. Media copied before a failure stays, so an interrupted first backup resumes.
- Pruning deletes only `backup-*.yantja.zip` files beyond the newest *N*, and only `<sha256>.<ext>` files in `media/`. Other files the user keeps in the folder are left alone. If any kept archive can't be read in full, no media is deleted in that run.
- A daily maintenance job (WorkManager) checks whether backups are overdue: on, and no success for the chosen interval plus seven days. If they are, it posts a notification on the "Backup problems" channel. The same job also purges trash and collects media garbage.
- Restoring: choose the archive in Settings › Import. For a metadata-only archive, the preview offers the backup folder, already filled in when it is the configured one; its `media/` supplies the photos. Without it, entries restore without photos, and importing again later with the folder fills them in.

## Implementation notes

- Exports run in a foreground WorkManager job with progress, like imports.
- Write to the destination through the Storage Access Framework (`ACTION_CREATE_DOCUMENT`), streaming with `ZipOutputStream`. Store media uncompressed (`STORED`); JPEG, HEIC and video don't compress and trying wastes time.
- Sharing a single entry goes through `FileProvider` with a temporary read grant. Offer to strip location metadata from shared photos.
  - **As built.** An entry's menu → Share… asks for text and photos, or a PDF, with "Leave out the place, and the location in photos" on by default. Copies go to the cache's `share/` folder, cleared on each share; the media store is never exposed. The text is the date, the place unless left out, the Markdown with attachment placeholders removed and entry links reduced to their labels, then the tags. With location left out, JPEG, PNG and WebP copies have every GPS EXIF tag cleared and keep the rest; other formats (HEIC) are re-encoded as an upright JPEG, which drops all metadata. A shared PDF has no place line, and its photos are redrawn from pixels, so they carry no EXIF.
- The round-trip test: generate a database, export a Yantja archive, import into an empty database, and assert that every table matches.
