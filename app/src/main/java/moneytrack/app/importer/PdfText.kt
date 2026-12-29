package moneytrack.app.importer

import android.annotation.SuppressLint
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions

/**
 * Reads the text of a PDF with Android's own renderer. Text reading arrived with Android 15 and was
 * brought back to Android 11 through system updates, which is why the app needs Android 11.
 */
object PdfText {
    fun isPdf(bytes: ByteArray): Boolean = bytes.size > 4 && String(bytes, 0, 5, Charsets.ISO_8859_1) == "%PDF-"

    val available: Boolean get() = SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 13

    /** One string per page. The descriptor must be seekable, as the file picker's are. */
    @SuppressLint("NewApi")
    fun pages(file: ParcelFileDescriptor): List<String> {
        if (!available) throw UnsupportedStatement("This phone cannot read PDF text yet. Install the latest system updates, or import the Paytm Excel file.")
        return PdfRenderer(file).use { renderer ->
            (0 until renderer.pageCount).map { i ->
                renderer.openPage(i).use { page -> page.textContents.joinToString("\n") { it.text } }
            }
        }
    }
}
