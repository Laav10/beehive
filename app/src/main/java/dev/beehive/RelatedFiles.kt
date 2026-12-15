package dev.beehive

import java.util.Locale

data class RelatedContext(
    val item: ItemRow,
    val collections: Map<Long, String> = emptyMap(),
    val categories: Set<String> = emptySet()
)

data class RelatedMatch(val item: ItemRow, val score: Int, val reasons: List<String>)

/** Typed, explainable links derived from local metadata and OCR. */
object RelatedFiles {
    private data class Link(val kind: String, val value: String, val label: String, val weight: Int) {
        val key get() = "$kind:$value"
    }

    private fun links(context: RelatedContext): List<Link> {
        val found = ArrayList<Link>()
        for ((id, name) in context.collections) {
            found += Link("collection", id.toString(), "In $name", 4)
        }
        for (category in context.categories) {
            found += Link("category", category.lowercase(Locale.ROOT), "$category category", 1)
        }
        for (signal in TextInsights.extract(context.item.ocrText)) {
            val (kind, weight) = when (signal.label) {
                "Booking references" -> "booking" to 8
                "Email addresses" -> "email" to 5
                "Dates" -> "date" to 2
                else -> continue
            }
            for (value in signal.values) {
                found += Link(kind, value.lowercase(Locale.ROOT),
                    when (kind) {
                        "booking" -> "Booking $value"
                        "email" -> "Email $value"
                        else -> "Date $value"
                    }, weight)
            }
        }
        return found.distinctBy(Link::key)
    }

    fun find(sourceId: Long, contexts: List<RelatedContext>, limit: Int = 6): List<RelatedMatch> {
        val source = contexts.firstOrNull { it.item.id == sourceId } ?: return emptyList()
        val sourceLinks = links(source).associateBy(Link::key)
        if (sourceLinks.isEmpty()) return emptyList()
        val strongValues = sourceLinks.values.filter { it.kind == "booking" || it.kind == "email" }
            .map { it.value }
        if (source.collections.isEmpty() && strongValues.isEmpty()) return emptyList()
        val matches = ArrayList<RelatedMatch>()
        for (other in contexts) {
            if (other.item.id == sourceId || !other.item.available ||
                other.item.cleanupChoice == "trashed") continue
            val sharesCollection = source.collections.keys.any { it in other.collections }
            if (!sharesCollection && strongValues.none {
                other.item.ocrText.contains(it, ignoreCase = true)
            }) continue
            val shared = links(other).mapNotNull { sourceLinks[it.key] }
            val score = shared.sumOf(Link::weight)
            // A category or date by itself is too weak to claim a relationship.
            if (score >= 4) matches += RelatedMatch(other.item, score, shared.map(Link::label))
        }
        return matches.sortedWith(compareByDescending<RelatedMatch> { it.score }
            .thenByDescending { it.item.modified }.thenBy { it.item.name.lowercase(Locale.ROOT) })
            .take(limit.coerceAtLeast(0))
    }
}
