package dev.beehive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Size
import kotlin.math.ln
import kotlin.math.roundToInt

data class VisualCandidate(val id: Long, val fingerprint: String, val exactHash: String?)

/** A small difference hash. It proposes comparisons; it never authorises cleanup. */
object VisualSimilarity {
    private const val DISTANCE_LIMIT = 5
    private const val BUCKET_LIMIT = 64

    fun fingerprint(bitmap: Bitmap): String? {
        if (bitmap.width < 9 || bitmap.height < 8) return null
        val aspect = (ln(bitmap.width.toDouble() / bitmap.height) / ln(2.0) * 12)
            .roundToInt().coerceIn(-100, 100)
        val sample = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
        return try {
            val pixels = IntArray(72)
            sample.getPixels(pixels, 0, 9, 0, 0, 9, 8)
            var bits = 0L
            for (y in 0 until 8) for (x in 0 until 8) {
                val left = pixels[y * 9 + x]
                val right = pixels[y * 9 + x + 1]
                fun luminance(pixel: Int): Int =
                    ((pixel ushr 16) and 255) * 299 +
                    ((pixel ushr 8) and 255) * 587 + (pixel and 255) * 114
                bits = (bits shl 1) or if (luminance(left) > luminance(right)) 1L else 0L
            }
            // Flat images produce unreliable near matches.
            if (java.lang.Long.bitCount(bits) !in 8..56) "flat"
            else "$aspect:${java.lang.Long.toUnsignedString(bits, 16).padStart(16, '0')}"
        } finally {
            if (sample !== bitmap) sample.recycle()
        }
    }

    fun fingerprint(context: Context, uri: Uri): String? {
        val resolver = context.contentResolver
        val bitmap = runCatching { resolver.loadThumbnail(uri, Size(256, 256), null) }.getOrNull()
            ?: runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val edge = maxOf(info.size.width, info.size.height)
                    if (edge > 256) decoder.setTargetSize(
                        maxOf(1, info.size.width * 256 / edge),
                        maxOf(1, info.size.height * 256 / edge))
                }
            }.getOrNull() ?: return null
        return try { fingerprint(bitmap) } finally { bitmap.recycle() }
    }

    private data class Parsed(val id: Long, val aspect: Int, val bits: Long, val exactHash: String?)

    private fun parse(candidate: VisualCandidate): Parsed? {
        val parts = candidate.fingerprint.split(':')
        if (parts.size != 2 || parts[1].length != 16) return null
        val aspect = parts[0].toIntOrNull() ?: return null
        val bits = runCatching { java.lang.Long.parseUnsignedLong(parts[1], 16) }.getOrNull()
            ?: return null
        return Parsed(candidate.id, aspect, bits, candidate.exactHash)
    }

    fun reviewPeers(candidates: List<VisualCandidate>): Map<Long, Long> {
        val buckets = HashMap<Int, MutableList<Parsed>>()
        val peers = HashMap<Long, Long>()
        for (candidate in candidates.sortedBy { it.id }) {
            val current = parse(candidate) ?: continue
            val checked = HashSet<Long>()
            var best: Parsed? = null
            var bestDistance = DISTANCE_LIMIT + 1
            for (aspect in current.aspect - 1..current.aspect + 1) {
                for (part in 0 until 8) {
                    val byte = ((current.bits ushr (part * 8)) and 255).toInt()
                    val key = ((aspect + 128) shl 11) or (part shl 8) or byte
                    for (other in buckets[key].orEmpty()) {
                        if (!checked.add(other.id) ||
                            (current.exactHash != null && current.exactHash == other.exactHash)) continue
                        val distance = java.lang.Long.bitCount(current.bits xor other.bits)
                        if (distance < bestDistance) {
                            best = other
                            bestDistance = distance
                        }
                    }
                }
            }
            if (best != null) peers[current.id] = best.id
            for (part in 0 until 8) {
                val byte = ((current.bits ushr (part * 8)) and 255).toInt()
                val key = ((current.aspect + 128) shl 11) or (part shl 8) or byte
                val bucket = buckets.getOrPut(key) { ArrayList() }
                if (bucket.size < BUCKET_LIMIT) bucket += current
                else bucket[(current.id % BUCKET_LIMIT).toInt()] = current
            }
        }
        return peers
    }
}
