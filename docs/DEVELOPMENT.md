# Development guide

How to build, run, test and contribute to Yantja.

## Requirements

- JDK 17
- Android Studio (a recent stable release) or the Android command-line tools
- Android SDK Platform 35

The Gradle wrapper is checked in; do not install Gradle separately.

## Build and run

```sh
./gradlew assembleDebug        # build a debug APK
./gradlew installDebug         # install on a connected device or emulator
./gradlew test                 # JVM unit tests
./gradlew connectedAndroidTest # instrumented tests (needs a device)
./gradlew lint                 # Android lint
./gradlew ktlintCheck          # Kotlin formatting check (ktlintFormat fixes most issues)
```

On Windows use `gradlew.bat` in place of `./gradlew`.

`local.properties` holds the path to your Android SDK. Android Studio creates it; it is git-ignored and must stay that way.

## Project facts

| | |
| --- | --- |
| Application ID | `com.yantja.app` |
| Minimum Android version | 8.0 (API 26) |
| Target and compile SDK | 35 |
| Language | Kotlin, JVM target 17 |
| UI | Jetpack Compose, Material 3 |

Because `minSdk` is 26, `java.time` is available without desugaring. Use it for all date and time work.

## Where things go

See [ARCHITECTURE.md](ARCHITECTURE.md#package-layout) for the package layout. In short: shared code under `core`, one package per screen or capability under `feature`, and features never import each other.

## Conventions

### Code

- Follow the official Kotlin style guide and the Android Kotlin style guide. Formatting is enforced by ktlint once it is added in M0.
- Composables that render a screen take a `UiState` and event lambdas; the `ViewModel` is obtained only in the top-level route composable. This keeps screens previewable and testable.
- No hard-coded user-visible strings. Everything goes in `res/values/strings.xml`.
- Dates and times: store `Instant` plus `ZoneId`; format with `DateTimeFormatter.ofLocalizedDate/Time`.
- Database access is off the main thread: DAOs are `suspend` functions or return `Flow`.
- Don't add a dependency that requires Google Play Services or is not open source. See the principles in [PLAN.md](PLAN.md#principles).

### Dependencies

All versions live in `gradle/libs.versions.toml` (introduced in M0). Add a dependency there, then reference it as `libs.…` in the build file. Note the licence in the pull request.

### Database changes

Every change to a Room entity needs, in the same pull request: a bumped database version, a `Migration`, the exported schema JSON under `app/schemas/`, and a migration test. See [DATA_MODEL.md](DATA_MODEL.md#migrations).

### Tests

| Kind | Where | Use for |
| --- | --- | --- |
| JVM unit tests | `app/src/test` | Markdown parsing and serializing, Day One conversion and mapping, ViewModels, repositories against in-memory Room (Robolectric) |
| Instrumented tests | `app/src/androidTest` | Compose UI behaviour, the editor, migrations, importer end to end |

Expectations:

- Pure logic (anything in `core.markdown`, the Day One converter and mapper) is test-first; these are the places where a bug silently damages someone's journal.
- A bug fix comes with a test that fails without it.
- Never commit real journal data as a fixture. Write fixtures by hand or generate them.

### Commits and pull requests

- Small, focused pull requests against `main`; CI must pass.
- Commit messages: imperative subject line under about 70 characters, body explaining why when it isn't obvious.
- A change to behaviour described in `docs/` updates the document in the same pull request.

## Working on a milestone

1. Read the milestone in [PLAN.md](PLAN.md#milestones) and the design document it points to.
2. Open an issue per bullet, or per small group of bullets, and link the milestone.
3. If the design document turns out to be wrong — and the Day One format notes in particular may be — fix the document as part of the work.

## Handy things

- **Sample data.** In debug builds, Settings → Debug → *Generate sample entries* adds 1,000 generated entries over five years in three journals named "Sample: …", so that the timeline, calendar and search can be exercised without importing a real journal. Delete the sample journals from Manage journals, then empty the trash, to remove them.
- **Inspecting the database.** Android Studio's App Inspection → Database Inspector works on debug builds until encryption lands in M8; after that, debug builds expose a setting to use an unencrypted database.
- **Day One test archives.** See [DAY_ONE_IMPORT.md](DAY_ONE_IMPORT.md#testing) for what fixtures exist and how to make more.
