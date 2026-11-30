package com.yantja.app.core.location

import com.yantja.app.core.model.Location
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaceLookupTest {
    @Test
    fun reverse_readsNamesAndCoordinates() {
        val body = """
            {"place_id":1,"lat":"48.2085","lon":"16.3721","name":"Café Central",
             "address":{"amenity":"Café Central","road":"Herrengasse","house_number":"14","city":"Wien",
                        "state":"Wien","country":"Österreich","country_code":"at"}}
        """.trimIndent()

        assertEquals(
            Location(48.2085, 16.3721, "Café Central", "Wien", "Wien", "Österreich"),
            NominatimParser.reverse(body),
        )
    }

    @Test
    fun reverse_fallsBackToStreet_andSkipsANameThatIsTheTown() {
        val body = """
            {"lat":"1.5","lon":"2.5","name":"Smalltown",
             "address":{"road":"High Street","house_number":"3","village":"Smalltown","country":"UK"}}
        """.trimIndent()

        val found = NominatimParser.reverse(body)!!
        assertEquals("High Street 3", found.placeName)
        assertEquals("Smalltown", found.locality)
    }

    @Test
    fun reverse_returnsNullForAnError() {
        assertNull(NominatimParser.reverse("""{"error":"Unable to geocode"}"""))
        assertNull(NominatimParser.reverse("not json"))
    }

    @Test
    fun search_keepsResultsWithCoordinates() {
        val body = """
            [{"lat":"35.0","lon":"135.7","name":"Kyoto","address":{"city":"Kyoto","country":"Japan"}},
             {"name":"Nowhere"}]
        """.trimIndent()

        assertEquals(listOf(Location(35.0, 135.7, null, "Kyoto", null, "Japan")), NominatimParser.search(body))
        assertEquals(emptyList<Location>(), NominatimParser.search("{}"))
    }
}
