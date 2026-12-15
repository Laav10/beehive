package dev.beehive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognizer
import java.io.IOException

/** OCR for selected PDFs. Pages are rendered one at a time and never copied to storage. */
object PdfText {
    const val MAX_PAGES = 12

    fun read(context: Context, uri: Uri, reader: TextRecognizer): String {
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IOException("The PDF cannot be opened")
        return descriptor.use { file ->
            PdfRenderer(file).use { renderer ->
                val result = StringBuilder()
                var recognised = 0
                for (index in 0 until minOf(renderer.pageCount, MAX_PAGES)) {
                    val page = renderer.openPage(index)
                    try {
                        val scale = minOf(2f, 1600f / maxOf(page.width, page.height))
                        val bitmap = Bitmap.createBitmap(
                            maxOf(1, (page.width * scale).toInt()),
                            maxOf(1, (page.height * scale).toInt()), Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bitmap).drawColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val text = runCatching {
                                Tasks.await(reader.process(InputImage.fromBitmap(bitmap, 0))).text
                            }.getOrNull()
                            if (text != null) {
                                recognised++
                                if (text.isNotBlank()) result.append(text).append('\n')
                            }
                        } finally { bitmap.recycle() }
                    } finally { page.close() }
                }
                if (renderer.pageCount > 0 && recognised == 0)
                    throw IOException("Text recognition failed for this PDF")
                result.toString()
            }
        }
    }
}
