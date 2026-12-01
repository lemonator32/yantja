package com.yantja.app.core.archive

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import java.time.LocalDate
import kotlinx.serialization.Serializable

/**
 * Which entries an export covers (docs/EXPORT_AND_BACKUP.md, "Formats"). Empty sets mean "all". Several tags mean
 * "any of them": an export by tags gathers entries, unlike search, which narrows them.
 *
 * Serializable: it travels to the export worker as JSON.
 */
@Serializable
data class ExportScope(
    val journalIds: Set<String> = emptySet(),
    val tagIds: Set<String> = emptySet(),
    /** Inclusive `YYYY-MM-DD` bounds on the entry's own calendar day. */
    val from: String? = null,
    val to: String? = null,
    /** A single entry, from the entry's menu; the other filters are ignored. */
    val entryId: String? = null,
    /**
     * Whether drafts and trashed entries (and trashed journals) are included. Only the Yantja archive includes them:
     * it is a backup. The reading formats leave them out.
     */
    val includeHidden: Boolean = false,
) {
    val isEverything: Boolean
        get() = journalIds.isEmpty() && tagIds.isEmpty() && from == null && to == null && entryId == null

    companion object {
        val Everything = ExportScope(includeHidden = true)

        fun dates(from: LocalDate?, to: LocalDate?) = ExportScope(from = from?.toString(), to = to?.toString())
    }
}

/**
 * SQL for walking the entries of an [ExportScope] in pages, oldest first, by keyset on `(entryAt, id)` so that each
 * page is an index range scan however deep into the journal the export is.
 */
internal object ExportQuery {
    const val PAGE_SIZE = 200

    /** The position after the last row of a page. */
    data class After(val entryAt: Long, val id: String)

    fun page(scope: ExportScope, journalId: String?, after: After?, limit: Int = PAGE_SIZE): SupportSQLiteQuery {
        val (where, args) = conditions(scope, journalId)
        if (after != null) {
            where += "(e.entryAt > ? OR (e.entryAt = ? AND e.id > ?))"
            args += after.entryAt
            args += after.entryAt
            args += after.id
        }
        val sql = "SELECT e.* FROM entry e INNER JOIN journal j ON j.id = e.journalId " +
            "WHERE ${where.joinToString(" AND ")} ORDER BY e.entryAt, e.id LIMIT $limit"
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    fun count(scope: ExportScope, journalId: String?): SupportSQLiteQuery {
        val (where, args) = conditions(scope, journalId)
        val sql = "SELECT COUNT(*) FROM entry e INNER JOIN journal j ON j.id = e.journalId " +
            "WHERE ${where.joinToString(" AND ")}"
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    /** The tags carried by at least one entry in scope. */
    fun tags(scope: ExportScope): SupportSQLiteQuery {
        val (where, args) = conditions(scope, null)
        val sql = "SELECT * FROM tag WHERE id IN (SELECT et.tagId FROM entry_tag et " +
            "INNER JOIN entry e ON e.id = et.entryId INNER JOIN journal j ON j.id = e.journalId " +
            "WHERE ${where.joinToString(" AND ")}) ORDER BY name, id"
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    private fun conditions(scope: ExportScope, journalId: String?): Pair<MutableList<String>, MutableList<Any>> {
        val where = mutableListOf<String>()
        val args = mutableListOf<Any>()
        if (!scope.includeHidden) where += listOf("e.deletedAt IS NULL", "e.isDraft = 0", "j.deletedAt IS NULL")
        if (journalId != null) {
            where += "e.journalId = ?"
            args += journalId
        }
        if (scope.entryId != null) {
            where += "e.id = ?"
            args += scope.entryId
        } else {
            if (scope.journalIds.isNotEmpty()) {
                where += "e.journalId IN (${placeholders(scope.journalIds.size)})"
                args.addAll(scope.journalIds.sorted())
            }
            if (scope.tagIds.isNotEmpty()) {
                where += "EXISTS (SELECT 1 FROM entry_tag et WHERE et.entryId = e.id " +
                    "AND et.tagId IN (${placeholders(scope.tagIds.size)}))"
                args.addAll(scope.tagIds.sorted())
            }
            scope.from?.let {
                where += "e.localDate >= ?"
                args += it
            }
            scope.to?.let {
                where += "e.localDate <= ?"
                args += it
            }
        }
        if (where.isEmpty()) where += "1"
        return where to args
    }

    private fun placeholders(count: Int) = List(count) { "?" }.joinToString(", ")
}
