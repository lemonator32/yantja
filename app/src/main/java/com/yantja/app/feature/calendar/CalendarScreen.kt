package com.yantja.app.feature.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yantja.app.R
import com.yantja.app.core.ui.EntrySummaryRow
import com.yantja.app.core.ui.Formatting
import com.yantja.app.core.ui.currentLocale
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Pager pages are months counted from here; the range covers any date an imported journal could hold. */
private val FIRST_MONTH = YearMonth.of(1900, 1)
private val PAGE_COUNT = ChronoUnit.MONTHS.between(FIRST_MONTH, YearMonth.of(2200, 12)).toInt() + 1

private fun YearMonth.page(): Int = ChronoUnit.MONTHS.between(FIRST_MONTH, this).toInt().coerceIn(0, PAGE_COUNT - 1)

private fun monthAt(page: Int): YearMonth = FIRST_MONTH.plusMonths(page.toLong())

@Composable
fun CalendarRoute(
    onOpenEntry: (String) -> Unit,
    onNewEntryOn: (LocalDate) -> Unit,
    viewModel: CalendarViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    CalendarScreen(
        uiState = uiState,
        dayCounts = viewModel::dayCounts,
        onShowMonth = viewModel::showMonth,
        onSelectDay = viewModel::selectDay,
        onOpenEntry = onOpenEntry,
        onNewEntryOn = onNewEntryOn,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(
    uiState: CalendarUiState,
    dayCounts: (YearMonth) -> Flow<Map<LocalDate, Int>>,
    onShowMonth: (YearMonth) -> Unit,
    onSelectDay: (LocalDate?) -> Unit,
    onOpenEntry: (String) -> Unit,
    onNewEntryOn: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = currentLocale()
    val pagerState = rememberPagerState(initialPage = uiState.month.page()) { PAGE_COUNT }
    val scope = rememberCoroutineScope()
    var showPicker by remember { mutableStateOf(false) }

    // Swipes drive the view model; the picker and Today buttons drive the pager.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.distinctUntilChanged().collect { onShowMonth(monthAt(it)) }
    }
    LaunchedEffect(uiState.month) {
        val target = uiState.month.page()
        if (pagerState.settledPage != target && !pagerState.isScrollInProgress) pagerState.scrollToPage(target)
    }

    fun goTo(month: YearMonth) {
        onShowMonth(month)
        scope.launch { pagerState.animateScrollToPage(month.page()) }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clickable(
                                onClickLabel = stringResource(R.string.calendar_choose_month),
                                role = Role.Button,
                            ) { showPicker = true }
                            .padding(vertical = 8.dp),
                    ) {
                        Text(Formatting.monthYear(uiState.month, locale))
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                    }
                },
                actions = {
                    if (uiState.month != YearMonth.from(uiState.today)) {
                        TextButton(onClick = { goTo(YearMonth.from(uiState.today)) }) {
                            Text(stringResource(R.string.calendar_today))
                        }
                    }
                    IconButton(onClick = { goTo(uiState.month.minusMonths(1)) }) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = stringResource(R.string.calendar_previous_month),
                        )
                    }
                    IconButton(onClick = { goTo(uiState.month.plusMonths(1)) }) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = stringResource(R.string.calendar_next_month),
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item(key = "grid", contentType = "grid") {
                MonthPager(
                    pagerState = pagerState,
                    today = uiState.today,
                    selectedDay = uiState.selectedDay,
                    dayCounts = dayCounts,
                    locale = locale,
                    onDayClick = { day, count ->
                        // An empty day has nothing to list, so tapping it starts an entry there.
                        if (count == 0) onNewEntryOn(day) else onSelectDay(day.takeIf { it != uiState.selectedDay })
                    },
                )
            }
            uiState.selectedDay?.let { day ->
                item(key = "day-header", contentType = "day-header") {
                    HorizontalDivider()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
                    ) {
                        Text(
                            Formatting.longDate(day, locale),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        IconButton(onClick = { onNewEntryOn(day) }) {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = stringResource(R.string.calendar_new_entry_on_day),
                            )
                        }
                    }
                }
                if (uiState.dayEntries.isEmpty()) {
                    // The day's last entry was deleted or moved while it was selected.
                    item(key = "day-empty", contentType = "day-empty") {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                stringResource(R.string.calendar_empty_day),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = { onNewEntryOn(day) }) {
                                Text(stringResource(R.string.calendar_new_entry_on_day))
                            }
                        }
                    }
                }
                items(uiState.dayEntries, key = { it.id }, contentType = { "entry" }) { entry ->
                    EntrySummaryRow(entry, onClick = { onOpenEntry(entry.id) })
                }
            }
        }
    }

    if (showPicker) {
        MonthPickerDialog(
            initial = uiState.month,
            years = uiState.years,
            locale = locale,
            onDismiss = { showPicker = false },
            onPick = {
                showPicker = false
                goTo(it)
            },
        )
    }
}

@Composable
private fun MonthPager(
    pagerState: PagerState,
    today: LocalDate,
    selectedDay: LocalDate?,
    dayCounts: (YearMonth) -> Flow<Map<LocalDate, Int>>,
    locale: Locale,
    onDayClick: (LocalDate, Int) -> Unit,
) {
    val firstDayOfWeek = remember(locale) { WeekFields.of(locale).firstDayOfWeek }
    Column(Modifier.padding(horizontal = 8.dp)) {
        WeekdayHeader(firstDayOfWeek, locale)
        // Neighbouring months stay composed so a swipe shows their markers immediately.
        HorizontalPager(state = pagerState, beyondViewportPageCount = 1, key = { it }) { page ->
            val month = monthAt(page)
            val counts by remember(month) { dayCounts(month) }.collectAsStateWithLifecycle(emptyMap())
            MonthGrid(month, firstDayOfWeek, today, selectedDay, counts, locale, onDayClick)
        }
    }
}

@Composable
private fun WeekdayHeader(firstDayOfWeek: DayOfWeek, locale: Locale) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        repeat(7) { i ->
            val day = firstDayOfWeek.plus(i.toLong())
            Text(
                day.getDisplayName(TextStyle.NARROW, locale),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                // The full name is read instead of a single letter.
                modifier = Modifier
                    .weight(1f)
                    .semantics { contentDescription = day.getDisplayName(TextStyle.FULL, locale) },
            )
        }
    }
}

@Composable
private fun MonthGrid(
    month: YearMonth,
    firstDayOfWeek: DayOfWeek,
    today: LocalDate,
    selectedDay: LocalDate?,
    counts: Map<LocalDate, Int>,
    locale: Locale,
    onDayClick: (LocalDate, Int) -> Unit,
) {
    val leading = (month.atDay(1).dayOfWeek.value - firstDayOfWeek.value + 7) % 7
    // Always six rows, so the grid does not change height as months are swiped.
    Column {
        repeat(6) { week ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { column ->
                    val dayOfMonth = week * 7 + column - leading + 1
                    Box(
                        Modifier.weight(1f).aspectRatio(1f).heightIn(min = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (dayOfMonth in 1..month.lengthOfMonth()) {
                            val day = month.atDay(dayOfMonth)
                            DayCell(
                                day = day,
                                count = counts[day] ?: 0,
                                isToday = day == today,
                                isSelected = day == selectedDay,
                                locale = locale,
                                onClick = { onDayClick(day, counts[day] ?: 0) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    day: LocalDate,
    count: Int,
    isToday: Boolean,
    isSelected: Boolean,
    locale: Locale,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background = when {
        isSelected -> colors.primary
        count > 0 -> colors.secondaryContainer
        else -> colors.surface
    }
    val content = when {
        isSelected -> colors.onPrimary
        count > 0 -> colors.onSecondaryContainer
        else -> colors.onSurface
    }
    val description =
        pluralStringResource(R.plurals.calendar_day_description, count, Formatting.longDate(day, locale), count)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .padding(3.dp)
            .background(background, CircleShape)
            .then(if (isToday && !isSelected) Modifier.border(2.dp, colors.primary, CircleShape) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                selected = isSelected
            },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                day.dayOfMonth.toString(),
                color = content,
                fontWeight = if (count > 0 || isToday) FontWeight.SemiBold else FontWeight.Normal,
                style = MaterialTheme.typography.bodyLarge,
            )
            if (count > 0) {
                // A second marker for busy days; the exact count is in the content description.
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(minOf(count, 3)) {
                        Box(Modifier.size(4.dp).background(content, CircleShape))
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthPickerDialog(
    initial: YearMonth,
    years: IntRange,
    locale: Locale,
    onDismiss: () -> Unit,
    onPick: (YearMonth) -> Unit,
) {
    var year by remember { mutableIntStateOf(initial.year.coerceIn(years)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.calendar_cancel)) } },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { year-- }, enabled = year > years.first) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.calendar_previous_year),
                    )
                }
                Text(year.toString(), textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                IconButton(onClick = { year++ }, enabled = year < years.last) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.calendar_next_year),
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Month.entries.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { month ->
                            val isCurrent = year == initial.year && month == initial.month
                            val label = month.getDisplayName(TextStyle.SHORT_STANDALONE, locale)
                            if (isCurrent) {
                                OutlinedButton(onClick = { onPick(YearMonth.of(year, month)) }, Modifier.weight(1f)) {
                                    Text(label, maxLines = 1)
                                }
                            } else {
                                TextButton(onClick = { onPick(YearMonth.of(year, month)) }, Modifier.weight(1f)) {
                                    Text(label, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}
