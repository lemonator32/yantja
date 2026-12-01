package com.yantja.app.navigation

import kotlinx.serialization.Serializable

@Serializable
data object TimelineRoute

@Serializable
data object CalendarRoute

@Serializable
data object MapRoute

@Serializable
data object SettingsRoute

/**
 * The entry screen. An [entryId] opens that entry; `null` starts a new one, optionally in [journalId].
 * A new entry is not written to the database until it has content. [date] (`YYYY-MM-DD`) presets a new entry's
 * day, keeping the current time of day; the calendar uses it when an empty day is tapped.
 */
@Serializable
data class EntryRoute(val entryId: String? = null, val journalId: String? = null, val date: String? = null)

@Serializable
data object JournalsRoute

@Serializable
data object TrashRoute

@Serializable
data object ImportRoute

/** Search and filters. [tagId] opens it already filtered to that tag, as the tag browser does. */
@Serializable
data class SearchRoute(val tagId: String? = null)

/** Every tag with its entry count; rename and merge. */
@Serializable
data object TagsRoute

/** Export: the whole journal or a chosen part of it, or one entry when [entryId] is set (from the entry's menu). */
@Serializable
data class ExportRoute(val entryId: String? = null)

@Serializable
object BackupRoute

/** The share options for one entry, shown as a dialog over it. */
@Serializable
data class ShareRoute(val entryId: String)

/** Entries from today's date in earlier years. */
@Serializable
data object OnThisDayRoute
