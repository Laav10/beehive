package dev.beehive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class IntelligenceRulesTest {
    @Test fun faceFeedbackOverridesAutomaticMatches() {
        val face = floatArrayOf(1f, 0f)
        val candidates = FaceMatching.candidates(listOf(face), listOf(
            FaceReference("Asha", floatArrayOf(1f, 0f))))
        assertTrue(candidates.single().confident)
        assertTrue(FaceMatching.resolve(candidates, emptyMap()).protected)
        assertFalse(FaceMatching.resolve(candidates, mapOf("Asha" to "reject")).protected)
        assertTrue(FaceMatching.resolve(emptyList(), mapOf("Asha" to "confirm")).protected)
    }

    @Test fun ambiguousFaceStaysForReviewAndThresholdAdaptsToReferences() {
        val face = floatArrayOf(1f, 0f)
        val candidates = FaceMatching.candidates(listOf(face), listOf(
            FaceReference("Asha", face), FaceReference("Mira", face)))
        assertFalse(candidates.any { it.confident })
        assertTrue(FaceMatching.resolve(candidates, emptyMap()).review)
        assertEquals(0.55, FaceMatching.threshold(listOf(face, face)), 0.0001)
        assertEquals(0.45, FaceMatching.threshold(listOf(face,
            floatArrayOf(0f, 1f))), 0.0001)
    }

    @Test fun similarPixelsOnlySuggestReview() {
        val peers = VisualSimilarity.reviewPeers(listOf(
            VisualCandidate(1, "0:0123456789abcdef", "first"),
            VisualCandidate(2, "0:0123456789abcdee", "second"),
            VisualCandidate(3, "10:0123456789abcdee", "third")
        ))
        assertEquals(1L, peers[2])
        assertFalse(peers.containsKey(3))
        assertTrue(VisualSimilarity.reviewPeers(listOf(
            VisualCandidate(1, "0:0123456789abcdef", "same"),
            VisualCandidate(4, "0:0123456789abcdef", "same")
        )).isEmpty())
    }

    @Test fun textDatesAndReferencesAreExtracted() {
        val text = "Departure 15/12/2026. Booking reference AB12345. Total paid INR 1,250.00"
        assertEquals("Past date: 2026-12-15",
            TextInsights.pastEventHint(text, LocalDate.of(2026, 12, 16)))
        assertTrue(TextInsights.extract(text).any {
            it.label == "Booking references" && "AB12345" in it.values
        })
        assertTrue(TextInsights.extract(text).any {
            it.label == "Amounts" && "INR 1,250.00" in it.values
        })
        assertNull(TextInsights.pastEventHint("Travel date 18 Dec 2026",
            LocalDate.of(2026, 12, 16)))
        assertEquals("Past date: 2026-12-15",
            TextInsights.pastEventHint("Event date 15 Dec 2026", LocalDate.of(2026, 12, 16)))
        assertTrue(TextInsights.extract("Date 31/02/2026").isEmpty())
    }

    @Test fun relatedTextHighlightsChangesWithoutTreatingCopiesAsVersions() {
        val original = """Project launch schedule includes design review and accessibility audit.
            |Engineering team completes prototype testing before final presentation.
            |Travel reimbursement budget approved for 200 rupees per person.
            |Stakeholder feedback informs the December release checklist.""".trimMargin()
        val revision = original.replace("200 rupees", "300 rupees")
        val source = ItemRow(id = 1, uri = "content://one", name = "slide.png",
            mime = "image/png", ocrText = original)
        val changed = ItemRow(id = 2, uri = "content://two", name = "slide-v2.png",
            mime = "image/png", ocrText = revision)
        val match = DocumentVersions.find(source, listOf(changed))
        assertEquals(2L, match?.item?.id)
        assertTrue(match!!.onlyHere.any { "200 rupees" in it })
        assertTrue(match.onlyThere.any { "300 rupees" in it })
        assertNull(DocumentVersions.find(source.copy(hash = "same"),
            listOf(changed.copy(hash = "same"))))
        assertNull(DocumentVersions.find(source, listOf(changed.copy(ocrText = original))))
    }

    @Test fun relatedFilesNeedStrongSharedEvidence() {
        val source = ItemRow(id = 1, uri = "content://one", name = "ticket.jpg",
            mime = "image/jpeg", ocrText = "PNR AB12345")
        val sameBooking = ItemRow(id = 2, uri = "content://two", name = "receipt.jpg",
            mime = "image/jpeg", ocrText = "Booking reference AB12345")
        val sameCollection = ItemRow(id = 3, uri = "content://three", name = "photo.jpg",
            mime = "image/jpeg")
        val sameCategory = ItemRow(id = 4, uri = "content://four", name = "other.jpg",
            mime = "image/jpeg")
        val contexts = listOf(
            RelatedContext(source, mapOf(10L to "Bengaluru Hackathon"), setOf("Tickets")),
            RelatedContext(sameBooking),
            RelatedContext(sameCollection, mapOf(10L to "Bengaluru Hackathon")),
            RelatedContext(sameCategory, categories = setOf("Tickets"))
        )
        val results = RelatedFiles.find(1, contexts)
        assertEquals(listOf(2L, 3L), results.map { it.item.id })
        assertTrue(results.first().reasons.any { "AB12345" in it })
    }
}
