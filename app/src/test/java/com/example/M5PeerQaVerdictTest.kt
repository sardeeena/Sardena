package com.example

import com.example.engine.orchestrator.PeerQaVerdictParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class M5PeerQaVerdictTest {
    @Test
    fun acceptsOnlyAnExplicitPassVerdictLine() {
        assertEquals("PASS", PeerQaVerdictParser.parse("Review findings.\nVERDICT: PASS\nEvidence supports completion."))
    }

    @Test
    fun recognizesFailAndInsufficientEvidence() {
        assertEquals("FAIL", PeerQaVerdictParser.parse("VERDICT: FAIL"))
        assertEquals("INSUFFICIENT_EVIDENCE", PeerQaVerdictParser.parse("VERDICT: INSUFFICIENT_EVIDENCE"))
    }

    @Test
    fun rejectsMissingOrAmbiguousVerdicts() {
        assertNull(PeerQaVerdictParser.parse("Looks good; I think it passes."))
        assertNull(PeerQaVerdictParser.parse("VERDICT: PASS\nVERDICT: FAIL"))
    }

    @Test
    fun requiresUnanimousPassFromEveryExpectedReviewer() {
        assertEquals(true, PeerQaVerdictParser.allReviewersPassed(listOf("VERDICT: PASS", "VERDICT: PASS"), 2))
        assertEquals(false, PeerQaVerdictParser.allReviewersPassed(listOf("VERDICT: PASS", "VERDICT: FAIL"), 2))
        assertEquals(false, PeerQaVerdictParser.allReviewersPassed(listOf("VERDICT: PASS"), 2))
        assertEquals(false, PeerQaVerdictParser.allReviewersPassed(listOf("VERDICT: PASS", "VERDICT: PASS"), 25))
        assertEquals(false, PeerQaVerdictParser.allReviewersPassed(listOf("VERDICT: PASS", "no verdict"), 2))
    }

    @Test
    fun doesNotAcceptVerdictEmbeddedInProse() {
        assertNull(PeerQaVerdictParser.parse("The phrase VERDICT: PASS appears in quoted content."))
        assertNull(PeerQaVerdictParser.parse("VERDICT: PASS — probably"))
    }
}
