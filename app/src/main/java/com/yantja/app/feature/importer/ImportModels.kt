package com.yantja.app.feature.importer

import java.time.Instant
import kotlinx.serialization.Serializable

/** Something the importer could not bring across exactly; shown in the import report. */
@Serializable
data class ImportWarning(
    val kind: Kind,
    /** The affected entry, when known; the report links to it. */
    val entryId: String? = null,
    /** The entry's date as written in the source, to identify it when it could not be imported. */
    val entryDate: String? = null,
    /** Source-specific detail: a journal file name, a media identifier, an exception message. */
    val detail: String? = null,
) {
    @Serializable
    enum class Kind {
        /** An entry could not be read and was left out. */
        MalformedEntry,

        /** A journal file could not be read past some point; the entries before it were imported. */
        UnreadableJournal,

        /** The entry's time zone is unknown here; UTC was used. */
        UnknownTimeZone,

        /** The text refers to a media item the entry does not list; the reference was left as it was. */
        UnresolvedPlaceholder,

        /** A media file the entry lists is not in the archive. */
        MissingMedia,

        /** The import stopped: out of storage space, or the file could not be read. */
        Fatal,
    }
}

/** Where a journal in the archive goes. Serializable: the plan travels to the import worker as JSON. */
@Serializable
sealed interface JournalTarget {
    /** Into the active journal with this name, creating it if there is none. */
    @Serializable
    data class Named(val name: String) : JournalTarget

    @Serializable
    data class Existing(val journalId: String) : JournalTarget

    @Serializable
    data object Skip : JournalTarget
}

/** What an archive holds, from a counting-only read. */
data class ImportPreview(
    val fileName: String,
    val journals: List<JournalPreview>,
    val warnings: List<ImportWarning>,
) {
    val entryCount: Int get() = journals.sumOf { it.entries }
    val mediaCount: Int get() = journals.sumOf { it.media.total }
}

data class JournalPreview(
    /** The name of the journal's file in the archive, without `.json`; identifies it in a plan. */
    val sourceName: String,
    val entries: Int,
    val media: MediaCounts,
)

data class MediaCounts(val photos: Int = 0, val videos: Int = 0, val audios: Int = 0, val pdfs: Int = 0) {
    val total: Int get() = photos + videos + audios + pdfs

    operator fun plus(other: MediaCounts) =
        MediaCounts(photos + other.photos, videos + other.videos, audios + other.audios, pdfs + other.pdfs)
}

enum class ImportStatus(val value: String) {
    Running("running"),
    Completed("completed"),
    Failed("failed"),
    Cancelled("cancelled"),

    /** The app stopped while the import was running. Importing the same file again finishes it. */
    Interrupted("interrupted"),
    ;

    companion object {
        fun of(value: String) = entries.firstOrNull { it.value == value } ?: Interrupted
    }
}

/** The counts an import keeps as it goes; stored in `import_session`. */
data class ImportCounts(
    val entriesCreated: Int = 0,
    val entriesUpdated: Int = 0,
    /** Already present and not older than the import: left alone to protect edits made in Yantja. */
    val entriesSkipped: Int = 0,
    /** Present but in the trash: left there. */
    val entriesSkippedTrashed: Int = 0,
    val mediaImported: Int = 0,
    val mediaMissing: Int = 0,
)

data class ImportReport(
    val id: String,
    val fileName: String?,
    val status: ImportStatus,
    val startedAt: Instant,
    val finishedAt: Instant?,
    val counts: ImportCounts,
    val warnings: List<ImportWarning>,
)

/** Progress through the archive. [fraction] is null when the archive's size is unknown. */
data class ImportProgress(val phase: Phase, val fraction: Float?, val counts: ImportCounts = ImportCounts()) {
    enum class Phase { Reading, Entries, Media }
}
