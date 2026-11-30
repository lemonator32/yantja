package com.yantja.app.feature.importer.dayone

import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.feature.importer.ImportWarning
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DayOneMapperTest {
    private val now = Instant.parse("2026-11-30T00:00:00Z")

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun map(text: String) = DayOneMapper.map(json(text), "J1", now) { it.uppercase() }

    @Test
    fun fullEntry_mapsEveryField() {
        val mapped = map(
            """
            {
              "uuid": "8a7b6c5d4e3f2a1b0c9d8e7f6a5b4c3d",
              "creationDate": "2023-05-01T08:15:30Z",
              "modifiedDate": "2023-05-02T10:00:00Z",
              "timeZone": "Australia/Adelaide",
              "isAllDay": false,
              "starred": true,
              "isPinned": true,
              "text": "# Market\n\nApples\\.\n\n![](dayone-moment://0F3C)",
              "tags": ["food", "Food", " weekend "],
              "location": {"latitude": -34.9, "longitude": 138.6, "placeName": "Central Market",
                           "localityName": "Adelaide", "administrativeArea": "SA", "country": "Australia"},
              "weather": {"conditionsDescription": "Sunny", "temperatureCelsius": 18},
              "photos": [{"identifier": "0F3C", "md5": "ABCDEF", "type": "jpeg", "orderInEntry": 0,
                          "width": 4032, "height": 3024, "date": "2023-05-01T08:10:02Z"}]
            }
            """,
        )
        val entry = mapped.entry
        assertEquals("8A7B6C5D4E3F2A1B0C9D8E7F6A5B4C3D", entry.id)
        assertEquals("J1", entry.journalId)
        assertEquals(Instant.parse("2023-05-01T08:15:30Z"), entry.entryAt)
        assertEquals(Instant.parse("2023-05-02T10:00:00Z"), entry.modifiedAt)
        assertEquals(ZoneId.of("Australia/Adelaide"), entry.timeZone)
        assertTrue(entry.isFavorite)
        assertTrue(entry.isPinned)
        assertFalse(entry.isAllDay)
        assertEquals("# Market\n\nApples.\n\n![](yantja://attachment/0F3C)", entry.body)
        assertEquals(listOf("food", "weekend"), entry.tags.map { it.name })
        assertEquals("Central Market", entry.location?.placeName)
        assertEquals("Adelaide", entry.location?.locality)
        assertEquals("SA", entry.location?.adminArea)
        assertEquals(-34.9, entry.location?.latitude!!, 0.0)
        assertTrue(entry.weatherJson!!.contains("Sunny"))
        assertEquals("dayone", entry.source)
        assertNull(entry.extrasJson)

        val photo = mapped.attachments.single()
        assertEquals("0F3C", photo.id)
        assertEquals("8A7B6C5D4E3F2A1B0C9D8E7F6A5B4C3D", photo.entryId)
        assertEquals(AttachmentKind.Photo, photo.kind)
        assertNull(photo.media)
        assertEquals("abcdef", photo.sourceMd5)
        assertEquals("0F3C", photo.sourceId)
        assertEquals("image/jpeg", photo.mimeType)
        assertEquals(4032, photo.width)
        assertEquals(Instant.parse("2023-05-01T08:10:02Z"), photo.capturedAt)
        assertEquals(emptyList<ImportWarning>(), mapped.warnings)
    }

    @Test
    fun minimalEntry_usesDefaults() {
        val mapped = map("""{"uuid": "AA", "creationDate": "2020-01-01T00:00:00Z"}""")
        assertEquals("", mapped.entry.body)
        assertEquals(ZoneId.of("UTC"), mapped.entry.timeZone)
        assertEquals(mapped.entry.entryAt, mapped.entry.modifiedAt)
        assertNull(mapped.entry.location)
        assertTrue(mapped.attachments.isEmpty())
    }

    @Test
    fun unknownFields_goToExtras_verbatim() {
        val mapped = map(
            """
            {"uuid": "AA", "creationDate": "2020-01-01T00:00:00Z", "creationDevice": "iPhone",
             "userActivity": {"stepCount": 1234}, "richText": "{\"x\":1}",
             "location": {"latitude": 1, "longitude": 2, "region": {"radius": 75}},
             "photos": [{"identifier": "P", "md5": "aa", "cameraMake": "Apple", "favorite": true,
                         "location": {"latitude": 3, "longitude": 4, "placeName": "Pier"}}]}
            """,
        )
        val extras = json(mapped.entry.extrasJson!!)
        assertEquals("\"iPhone\"", extras["creationDevice"].toString())
        assertEquals("""{"stepCount":1234}""", extras["userActivity"].toString())
        assertTrue("richText" in extras)
        // A location with fields Yantja does not model is kept whole.
        assertTrue(extras["location"].toString().contains("radius"))

        val photo = mapped.attachments.single()
        val photoExtras = json(photo.extrasJson!!)
        assertEquals("\"Apple\"", photoExtras["cameraMake"].toString())
        assertEquals("true", photoExtras["favorite"].toString())
        assertTrue(photoExtras["location"].toString().contains("Pier"))
        assertEquals(3.0, photo.latitude!!, 0.0)
    }

    @Test
    fun everyMediaKind_mapsWithItsKind_inEntryOrder() {
        val mapped = map(
            """
            {"uuid": "AA", "creationDate": "2020-01-01T00:00:00Z",
             "photos": [{"identifier": "P", "orderInEntry": 3, "type": "heic"}],
             "videos": [{"identifier": "V", "orderInEntry": 1, "type": "mov", "duration": 12.5}],
             "audios": [{"identifier": "A", "orderInEntry": 0, "format": "m4a"}],
             "pdfAttachments": [{"identifier": "D", "orderInEntry": 2}]}
            """,
        )
        assertEquals(listOf("A", "V", "D", "P"), mapped.attachments.map { it.id })
        assertEquals(listOf(0, 1, 2, 3), mapped.attachments.map { it.sortOrder })
        assertEquals(
            listOf(AttachmentKind.Audio, AttachmentKind.Video, AttachmentKind.Pdf, AttachmentKind.Photo),
            mapped.attachments.map { it.kind },
        )
        assertEquals(12_500L, mapped.attachments[1].durationMs)
        assertEquals("audio/mp4", mapped.attachments[0].mimeType)
        assertEquals("application/pdf", mapped.attachments[2].mimeType)
        assertEquals("image/heic", mapped.attachments[3].mimeType)
    }

    @Test
    fun unknownTimeZone_fallsBackToUtc_withWarning() {
        val mapped = map("""{"uuid": "AA", "creationDate": "2020-01-01T00:00:00Z", "timeZone": "Mars/Olympus"}""")
        assertEquals(ZoneId.of("UTC"), mapped.entry.timeZone)
        assertEquals(ImportWarning.Kind.UnknownTimeZone, mapped.warnings.single().kind)
        assertEquals("Mars/Olympus", mapped.warnings.single().detail)
    }

    @Test
    fun utcPlus14_nearMidnight_landsOnItsLocalDay() {
        val mapped = map("""{"uuid": "AA", "creationDate": "2023-12-31T10:30:00Z", "timeZone": "Pacific/Kiritimati"}""")
        assertEquals("2024-01-01", mapped.entry.localDate.toString())
    }

    @Test
    fun allDayEntry_keepsFlag() {
        assertTrue(map("""{"uuid": "AA", "creationDate": "2020-01-01T00:00:00Z", "isAllDay": true}""").entry.isAllDay)
    }

    @Test
    fun unresolvedPlaceholder_isWarned() {
        val mapped =
            map("""{"uuid": "AA", "creationDate": "2020-01-01T00:00:00Z", "text": "![](dayone-moment://GONE)"}""")
        assertEquals(ImportWarning.Kind.UnresolvedPlaceholder, mapped.warnings.single().kind)
        assertEquals("![](dayone-moment://GONE)", mapped.entry.body)
    }

    @Test
    fun hyphenatedUuid_isNormalized() {
        assertEquals(
            "8A7B6C5D4E3F2A1B0C9D8E7F6A5B4C3D",
            DayOneMapper.entryId(json("""{"uuid": "8a7b6c5d-4e3f-2a1b-0c9d-8e7f6a5b4c3d"}""")),
        )
    }

    @Test(expected = MalformedEntryException::class)
    fun missingUuid_isMalformed() {
        map("""{"creationDate": "2020-01-01T00:00:00Z"}""")
    }

    @Test(expected = MalformedEntryException::class)
    fun unreadableDate_isMalformed() {
        map("""{"uuid": "AA", "creationDate": "yesterday"}""")
    }

    @Test
    fun duplicateMediaIdentifiers_becomeOneAttachment() {
        val mapped = map(
            """{"uuid": "AA", "creationDate": "2020-01-01T00:00:00Z",
                "photos": [{"identifier": "P"}, {"identifier": "p"}]}""",
        )
        assertEquals(1, mapped.attachments.size)
    }
}
