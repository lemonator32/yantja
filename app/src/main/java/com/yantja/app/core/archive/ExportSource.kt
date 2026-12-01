package com.yantja.app.core.archive

import com.yantja.app.core.database.AttachmentEntity
import com.yantja.app.core.database.EntryEntity
import com.yantja.app.core.database.JournalEntity
import com.yantja.app.core.database.TagEntity
import com.yantja.app.core.database.YantjaDatabase

/** One entry as exporters see it: its row, its tags and its attachment rows. */
data class ExportItem(
    val entry: EntryEntity,
    val tags: List<TagEntity>,
    val attachments: List<AttachmentEntity>,
)

/**
 * Reads the entries of an [ExportScope] in pages, journal by journal, so that no export holds a whole journal in
 * memory (docs/EXPORT_AND_BACKUP.md, "Yantja archive").
 */
class ExportSource(database: YantjaDatabase) {
    private val dao = database.exportDao()

    /** The journals that have entries in [scope], in the user's order, with their entry counts. */
    suspend fun journals(scope: ExportScope): List<Pair<JournalEntity, Int>> = dao.allJournals()
        .filter { scope.includeHidden || it.deletedAt == null }
        .map { it to dao.count(ExportQuery.count(scope, it.id)) }
        // A full backup keeps empty journals too; anything narrower lists only journals it has entries from.
        .filter { (_, count) -> count > 0 || (scope.includeHidden && scope.isEverything) }

    /** Every tag for a full backup, which keeps unused tags; otherwise the tags entries in [scope] carry. */
    suspend fun tags(scope: ExportScope): List<TagEntity> =
        if (scope.includeHidden && scope.isEverything) dao.allTags() else dao.tags(ExportQuery.tags(scope))

    /** Calls [block] with each page of [journalId]'s entries in [scope], oldest first. */
    suspend fun forEachPage(scope: ExportScope, journalId: String, block: suspend (List<ExportItem>) -> Unit) {
        val tagsById = dao.allTags().associateBy { it.id }
        var after: ExportQuery.After? = null
        while (true) {
            val entries = dao.entries(ExportQuery.page(scope, journalId, after))
            if (entries.isEmpty()) return
            val ids = entries.map { it.id }
            val links = dao.tagLinks(ids).groupBy({ it.entryId }, { it.tagId })
            val attachments = dao.attachments(ids).groupBy { it.entryId }
            block(
                entries.map { entry ->
                    ExportItem(
                        entry = entry,
                        tags = links[entry.id].orEmpty().mapNotNull(tagsById::get).sortedBy { it.name.lowercase() },
                        attachments = attachments[entry.id].orEmpty(),
                    )
                },
            )
            if (entries.size < ExportQuery.PAGE_SIZE) return
            entries.last().let { after = ExportQuery.After(it.entryAt, it.id) }
        }
    }
}
