package com.yantja.app.core.model

import java.time.LocalDate

/**
 * What to search for. Every part narrows the results: an entry must match the text, be in one of [journalIds]
 * (any journal when empty), carry every tag in [tagIds], have at least one attachment of each kind in
 * [attachmentKinds], and so on.
 */
data class SearchFilters(
    val text: String = "",
    val journalIds: Set<String> = emptySet(),
    val tagIds: Set<String> = emptySet(),
    val favoritesOnly: Boolean = false,
    /** Inclusive, on the entry's own calendar day. */
    val from: LocalDate? = null,
    /** Inclusive, on the entry's own calendar day. */
    val to: LocalDate? = null,
    val attachmentKinds: Set<AttachmentKind> = emptySet(),
    val hasLocation: Boolean = false,
) {
    /** True when anything other than the text narrows the search. */
    val hasFilters: Boolean
        get() = journalIds.isNotEmpty() || tagIds.isNotEmpty() || favoritesOnly || from != null || to != null ||
            attachmentKinds.isNotEmpty() || hasLocation

    /** True when there is nothing to search for, so the screen shows a prompt instead of every entry. */
    val isEmpty: Boolean get() = text.isBlank() && !hasFilters
}

/** A piece of an entry's text with the parts that matched the search marked. */
data class Snippet(
    val text: String,
    /** Ranges of [text] to highlight, in order and not overlapping. */
    val highlights: List<IntRange> = emptyList(),
)

data class SearchResult(val entry: EntrySummary, val snippet: Snippet)

/** A tag and the number of entries that carry it. */
data class TagCount(val tag: Tag, val count: Int)
