package com.example.engine.orchestrator

/**
 * Parses a single explicit verdict line from a peer's final QA response.
 * Missing or multiple verdicts are ambiguous and must fail closed.
 */
internal object PeerQaVerdictParser {
    private val verdictLine = Regex(
        "(?im)^\\s*VERDICT\\s*:\\s*(PASS|FAIL|INSUFFICIENT_EVIDENCE)\\s*$"
    )

    fun parse(response: String): String? {
        val matches = verdictLine.findAll(response).toList()
        if (matches.size != 1) return null
        return matches.single().groupValues[1].uppercase()
    }

    fun allReviewersPassed(responses: List<String>, expectedReviewers: Int): Boolean =
        expectedReviewers in 2..24 &&
            responses.size == expectedReviewers &&
            responses.all { parse(it) == "PASS" }
}
