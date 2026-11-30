package com.yantja.app.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.os.ConfigurationCompat
import com.yantja.app.core.model.Location
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

/** Date and time formatting that follows the device locale, as docs/ARCHITECTURE.md requires. */
object Formatting {
    fun monthYear(month: YearMonth, locale: Locale): String =
        DateTimeFormatter.ofPattern("LLLL yyyy", locale).format(month)

    fun longDate(date: LocalDate, locale: Locale): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale).format(date)

    fun mediumDate(date: LocalDate, locale: Locale): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(date)

    fun shortTime(instant: Instant, zone: ZoneId, locale: Locale): String =
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(instant.atZone(zone))

    fun shortWeekday(date: LocalDate, locale: Locale): String = date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)

    /** e.g. "Australia/Adelaide (GMT+10:30)"; the offset is the one in force at [at]. */
    fun timeZone(zone: ZoneId, at: Instant, locale: Locale): String {
        val offset = zone.rules.getOffset(at)
        val gmt = if (offset.totalSeconds == 0) "GMT" else "GMT${offset.id}"
        return "${zone.id.replace('_', ' ')} ($gmt)"
    }

    /**
     * A short name for [location]: "Café Central, Vienna", "Vienna, Austria", or coordinates when nothing names it.
     * Null when it has neither names nor coordinates.
     */
    fun place(location: Location, locale: Locale): String? {
        val area = location.locality ?: location.adminArea
        // A country only when there is room for it: "Café Central, Vienna" says enough.
        val country = location.country.takeIf { area == null || location.placeName == null }
        val names = listOfNotNull(location.placeName, area, country).distinct().take(2)
        if (names.isNotEmpty()) return names.joinToString(", ")
        return coordinates(location.latitude ?: return null, location.longitude ?: return null, locale)
    }

    /** e.g. "48.2082° N, 16.3738° E". */
    fun coordinates(latitude: Double, longitude: Double, locale: Locale): String {
        val ns = if (latitude >= 0) "N" else "S"
        val ew = if (longitude >= 0) "E" else "W"
        return String.format(locale, "%.4f° %s, %.4f° %s", abs(latitude), ns, abs(longitude), ew)
    }
}

@Composable
@ReadOnlyComposable
fun currentLocale(): Locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.getDefault()
