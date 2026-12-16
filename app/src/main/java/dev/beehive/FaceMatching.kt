package dev.beehive

import kotlin.math.max
import kotlin.math.min

data class FaceReference(val person: String, val embedding: FloatArray)
data class PersonCandidate(val person: String, val score: Double,
                           val threshold: Double, val confident: Boolean)
data class FaceOutcome(val protected: Boolean, val review: Boolean)

/** Conservative, per-person matching over SFace embeddings. */
object FaceMatching {
    private const val BASE_THRESHOLD = 0.45
    private const val MAX_THRESHOLD = 0.55
    private const val REVIEW_MARGIN = 0.10
    private const val PERSON_MARGIN = 0.07

    fun similarity(first: FloatArray, second: FloatArray): Double {
        if (first.size != second.size || first.isEmpty()) return Double.NEGATIVE_INFINITY
        return first.indices.sumOf { first[it].toDouble() * second[it] }
    }

    fun threshold(references: List<FloatArray>): Double {
        if (references.size < 2) return BASE_THRESHOLD
        val pairs = ArrayList<Double>()
        for (left in references.indices) for (right in left + 1 until references.size) {
            val score = similarity(references[left], references[right])
            if (score.isFinite()) pairs += score
        }
        if (pairs.isEmpty()) return BASE_THRESHOLD
        pairs.sort()
        val cohesion = pairs[pairs.size / 2]
        return max(BASE_THRESHOLD, min(MAX_THRESHOLD, cohesion - 0.18))
    }

    fun candidates(faces: List<FloatArray>, references: List<FaceReference>): List<PersonCandidate> {
        if (faces.isEmpty() || references.isEmpty()) return emptyList()
        val groups = references.filter { it.person.isNotBlank() }.groupBy { it.person.trim() }
        val limits = groups.mapValues { threshold(it.value.map(FaceReference::embedding)) }
        val strongest = HashMap<String, PersonCandidate>()
        for (face in faces) {
            val scores = groups.mapValues { (_, refs) ->
                refs.maxOf { similarity(face, it.embedding) }
            }.toList().sortedByDescending { it.second }
            for ((index, scored) in scores.withIndex()) {
                val (person, score) = scored
                val limit = limits.getValue(person)
                if (score < limit - REVIEW_MARGIN) continue
                val competing = if (index == 0) scores.getOrNull(1)?.second
                    else scores.firstOrNull()?.second
                val confident = score >= limit &&
                    (competing == null || score - competing >= PERSON_MARGIN)
                val previous = strongest[person]
                if (previous == null || (confident && !previous.confident) ||
                    (confident == previous.confident && score > previous.score)) {
                    strongest[person] = PersonCandidate(person, score, limit, confident)
                }
            }
        }
        return strongest.values.sortedWith(compareByDescending<PersonCandidate> { it.confident }
            .thenByDescending { it.score }.thenBy { it.person })
    }

    fun resolve(candidates: List<PersonCandidate>, decisions: Map<String, String>): FaceOutcome {
        val confirmed = decisions.any { it.value == "confirm" }
        val protected = confirmed || candidates.any {
            it.confident && decisions[it.person] != "reject"
        }
        val review = !protected && candidates.any {
            !it.confident && decisions[it.person] != "reject"
        }
        return FaceOutcome(protected, review)
    }
}
