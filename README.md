# Yantja

**Y**et **A**nother **N**ote **T**aking **J**ournal **A**pp — a free, open-source journaling app for Android.

Yantja aims to be a private, offline-first journal in the spirit of [Day One](https://dayoneapp.com/): write with rich formatting, add photos and places, and look back through a timeline, calendar and map. Your journal stays on your device in open formats, with no account and no subscription.

> **Status: early development.** The repository currently contains the Android project skeleton. Nothing below is usable yet; see the [plan](docs/PLAN.md) for what is being built and in what order.

## Planned features

- **Journaling** — multiple journals, tags, favourites, autosave
- **WYSIWYG Markdown editor** — formatted editing with plain Markdown stored underneath
- **Photos, video, audio and PDFs** in entries
- **Calendar** and **On This Day**
- **Map** of where entries were written, built on OpenStreetMap data
- **Full-text search** and filters
- **Import from Day One** — bring over journals, media, tags, locations and dates from a Day One JSON export
- **Export and backup** — lossless archives, plain Markdown, Day One-compatible JSON, PDF, and scheduled backups to a folder you choose
- **Privacy** — app lock, encryption at rest, no analytics, no network use unless you turn on a feature that needs it

## Principles

1. Your journal belongs to you: stored locally, in open formats, exportable at any time.
2. Works fully offline, with no account.
3. No proprietary dependencies, so it can be distributed on F-Droid.

## Building

Requires JDK 17 and the Android SDK (platform 35).

```sh
./gradlew assembleDebug
./gradlew installDebug
```

On Windows, use `gradlew.bat`. More in the [development guide](docs/DEVELOPMENT.md).

## Documentation

| Document | Contents |
| --- | --- |
| [Plan](docs/PLAN.md) | Scope, milestones, risks, open decisions |
| [Architecture](docs/ARCHITECTURE.md) | Layers, package layout, libraries, security and privacy |
| [Data model](docs/DATA_MODEL.md) | Database schema, media storage, Markdown conventions |
| [Editor](docs/EDITOR.md) | Design of the WYSIWYG Markdown editor |
| [Day One import](docs/DAY_ONE_IMPORT.md) | Day One's export format and the importer |
| [Export and backup](docs/EXPORT_AND_BACKUP.md) | Yantja's export formats and automatic backups |
| [Development guide](docs/DEVELOPMENT.md) | Setup, conventions, testing |

## Contributing

Contributions are welcome. Start with the [development guide](docs/DEVELOPMENT.md) and pick up an item from the current milestone in the [plan](docs/PLAN.md).

## Licence

[MIT](LICENSE)

Yantja is an independent project and is not affiliated with Day One or Automattic.
