package dev.beehive

import kotlin.math.sqrt

data class VersionMatch(val item: ItemRow, val overlap: Int,
                        val onlyHere: List<String>, val onlyThere: List<String>)

/** OCR-based comparison for a user-selected document. It makes no cleanup decision. */
object DocumentVersions {
    private val token = Regex("""[\p{L}\p{N}]{3,}""")
    private val common = setOf("the", "and", "for", "with", "from", "this", "that", "date",
        "name", "total", "amount", "page", "file", "image", "your", "you", "have", "has")

    private fun words(text: String): Set<String> = token.findAll(text.lowercase())
        .map { it.value }.filter { it !in common && (it.length > 3 || !it.all(Char::isDigit)) }
        .toSet()

    private fun lines(text: String): List<String> = text.lineSequence().map(String::trim)
        .filter { it.length >= 6 }.distinctBy { it.lowercase() }.toList()

    fun find(source: ItemRow, candidates: List<ItemRow>): VersionMatch? {
        if (source.ocrText.length < 80) return null
        val sourceWords = words(source.ocrText)
        if (sourceWords.size < 12) return null
        val sourceLines = lines(source.ocrText)
        val sourceNormalized = sourceLines.mapTo(HashSet()) { it.lowercase() }
        var best: VersionMatch? = null
        for (other in candidates) {
            if (other.id == source.id || !other.available || other.ocrText.length < 80 ||
                (source.hash != null && source.hash == other.hash)) continue
            val otherWords = words(other.ocrText)
            if (otherWords.size < 12) continue
            val shared = sourceWords.intersect(otherWords).size
            if (shared < 10) continue
            val overlap = (100 * shared / sqrt(sourceWords.size.toDouble() * otherWords.size))
                .toInt()
            if (overlap < 72 || overlap <= (best?.overlap ?: 0)) continue
            val otherLines = lines(other.ocrText)
            val otherNormalized = otherLines.mapTo(HashSet()) { it.lowercase() }
            val onlyHere = sourceLines.filter { it.lowercase() !in otherNormalized }.take(4)
            val onlyThere = otherLines.filter { it.lowercase() !in sourceNormalized }.take(4)
            if (onlyHere.isEmpty() && onlyThere.isEmpty()) continue
            best = VersionMatch(other, overlap, onlyHere, onlyThere)
        }
        return best
    }
}
