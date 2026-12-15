package dev.gallerykeeper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.FaceDetectorYN
import org.opencv.objdetect.FaceRecognizerSF
import java.io.File
import kotlin.math.sqrt

class FaceEngine(private val context: Context) {
    init { check(OpenCVLoader.initLocal()) { "OpenCV failed to load" } }
    private fun model(stem: String): String {
        val file = File(context.cacheDir, "$stem.onnx")
        val temp = File.createTempFile(stem, ".onnx", context.cacheDir)
        try {
            context.assets.open("$stem.onnx").use { src -> temp.outputStream().use { src.copyTo(it) } }
            check(temp.renameTo(file))
        } finally { temp.delete() }
        return file.path
    }
    private val detector = FaceDetectorYN.create(model("face_detection_yunet_2023mar"), "", Size(320.0, 320.0))
    private val recognizer = FaceRecognizerSF.create(model("face_recognition_sface_2021dec"), "")

    fun features(uri: Uri): List<FloatArray> {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > 1200) decoder.setTargetSize(maxOf(1, info.size.width * 1200 / longest), maxOf(1, info.size.height * 1200 / longest))
        }
        val rgba = Mat()
        val bgr = Mat()
        val faces = Mat()
        try {
            Utils.bitmapToMat(bitmap, rgba)
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
            detector.setInputSize(bgr.size())
            detector.detect(bgr, faces)
            return (0 until faces.rows()).map { i ->
                val row = faces.row(i)
                val crop = Mat()
                val feature = Mat()
                try {
                    recognizer.alignCrop(bgr, row, crop)
                    recognizer.feature(crop, feature)
                    val values = FloatArray(feature.total().toInt())
                    feature.get(0, 0, values)
                    val norm = sqrt(values.sumOf { it.toDouble() * it })
                    check(norm > 0)
                    FloatArray(values.size) { (values[it] / norm).toFloat() }
                } finally { row.release(); crop.release(); feature.release() }
            }
        } finally { bitmap.recycle(); rgba.release(); bgr.release(); faces.release() }
    }

    fun matches(face: FloatArray, reference: FloatArray): Boolean =
        face.size == reference.size && face.indices.sumOf { face[it].toDouble() * reference[it] } >= 0.45
}
