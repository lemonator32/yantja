package com.yantja.app.feature.export.pdf

import java.util.Locale
import kotlinx.serialization.Serializable

/** Page sizes in PDF points (1/72 inch). */
enum class PdfPageSize(val widthPt: Int, val heightPt: Int) {
    A4(595, 842),
    Letter(612, 792),
    ;

    companion object {
        // Countries that use US Letter paper.
        private val letterCountries = setOf("US", "CA", "MX", "PH", "CL", "CO", "VE", "GT", "CR", "PR", "DO", "SV")

        fun defaultFor(locale: Locale): PdfPageSize = if (locale.country in letterCountries) Letter else A4
    }
}

/** The PDF export's options (docs/EXPORT_AND_BACKUP.md, "PDF"). */
@Serializable
data class PdfOptions(
    val pageSize: PdfPageSize = PdfPageSize.A4,
    val includePhotos: Boolean = true,
    /** Place, tags and favourite under each entry's date. */
    val includeMetadata: Boolean = true,
    /** Off when sharing with the location left out; the tags still show. */
    val includePlace: Boolean = true,
)

/** Words the PDF shows for attachments it cannot draw. */
data class PdfLabels(val video: String, val audio: String, val pdf: String)
