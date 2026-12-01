package com.yantja.app.core.data

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import com.yantja.app.core.database.SearchResultRow
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.model.SearchFilters
import com.yantja.app.core.model.SearchResult
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class SearchRepository @Inject constructor(database: YantjaDatabase) {
    private val entryDao = database.entryDao()

    /** Entries matching [filters], newest first, with highlighted snippets. Refreshes when entries change. */
    fun search(filters: SearchFilters): Flow<PagingData<SearchResult>> {
        val tokens = SearchQuery.tokens(filters.text)
        return Pager(PagingConfig(pageSize = PAGE_SIZE, enablePlaceholders = false)) {
            entryDao.search(SearchQuery.build(filters))
        }.flow.map { page -> page.map { it.toResult(tokens) } }
    }

    /** Every match at once. For tests and measurements; the screen pages through [search]. */
    suspend fun searchAll(filters: SearchFilters): List<SearchResult> {
        val tokens = SearchQuery.tokens(filters.text)
        return entryDao.searchOnce(SearchQuery.build(filters)).map { it.toResult(tokens) }
    }

    private fun SearchResultRow.toResult(tokens: List<String>) =
        SearchResult(entry = summary.toModel(), snippet = SearchQuery.snippet(searchText, tokens))

    private companion object {
        const val PAGE_SIZE = 30
    }
}
