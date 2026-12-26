package com.example.engine.orchestrator

import com.example.data.db.ApprovalEntity
import com.example.data.db.TaskStatus
import java.math.BigDecimal
import java.security.MessageDigest

/**
 * Explicit finite state machine enforcing legal task lifecycle transitions.
 *
 * M2.1 Security Fix:
 * - Removed direct APPROVED_PENDING_EXECUTION -> COMPLETED transition.
 *   Approval grants permission only; an authorized execution handler must claim
 *   the task (APPROVED_PENDING_EXECUTION -> IN_PROGRESS), execute, verify the
 *   outcome, and only then transition IN_PROGRESS -> COMPLETED.
 */
object TaskStateMachine {

    private val allowedTransitions: Map<TaskStatus, Set<TaskStatus>> = mapOf(
        TaskStatus.CREATED to setOf(
            TaskStatus.QUEUED,
            TaskStatus.ACCEPTED,
            TaskStatus.WAITING_FOR_DEPENDENCY,
            TaskStatus.PAUSED,
            TaskStatus.CANCELLED
        ),
        TaskStatus.QUEUED to setOf(
            TaskStatus.ACCEPTED,
            TaskStatus.WAITING_FOR_DEPENDENCY,
            TaskStatus.IN_PROGRESS,
            TaskStatus.BLOCKED,
            TaskStatus.PAUSED,
            TaskStatus.CANCELLED,
            TaskStatus.FAILED
        ),
        TaskStatus.ACCEPTED to setOf(
            TaskStatus.WAITING_FOR_DEPENDENCY,
            TaskStatus.IN_PROGRESS,
            TaskStatus.BLOCKED,
            TaskStatus.PAUSED,
            TaskStatus.CANCELLED,
            TaskStatus.QUEUED
        ),
        TaskStatus.WAITING_FOR_DEPENDENCY to setOf(
            TaskStatus.QUEUED,
            TaskStatus.BLOCKED,
            TaskStatus.ESCALATED,
            TaskStatus.FAILED,
            TaskStatus.PAUSED,
            TaskStatus.CANCELLED
        ),
        TaskStatus.IN_PROGRESS to setOf(
            TaskStatus.BLOCKED,
            TaskStatus.REVIEW,
            TaskStatus.ESCALATED,
            TaskStatus.WAITING_FOR_APPROVAL,
            TaskStatus.COMPLETED, // ONLY after verified execution inside IN_PROGRESS
            TaskStatus.FAILED,
            TaskStatus.PAUSED,
            TaskStatus.CANCELLED,
            TaskStatus.QUEUED // safe recovery / bounded retry
        ),
        TaskStatus.BLOCKED to setOf(
            TaskStatus.QUEUED,
            TaskStatus.IN_PROGRESS,
            TaskStatus.ESCALATED,
            TaskStatus.PAUSED,
            TaskStatus.CANCELLED,
            TaskStatus.FAILED
        ),
        TaskStatus.REVIEW to setOf(
            TaskStatus.COMPLETED, // ONLY after independent review verification passes
            TaskStatus.REVISION,
            TaskStatus.WAITING_FOR_APPROVAL,
            TaskStatus.ESCALATED,
            TaskStatus.REJECTED,
            TaskStatus.CANCELLED
        ),
        TaskStatus.REVISION to setOf(
            TaskStatus.IN_PROGRESS,
            TaskStatus.QUEUED,
            TaskStatus.BLOCKED,
            TaskStatus.ESCALATED,
            TaskStatus.CANCELLED
        ),
        TaskStatus.ESCALATED to setOf(
            TaskStatus.QUEUED,
            TaskStatus.IN_PROGRESS,
            TaskStatus.WAITING_FOR_APPROVAL,
            TaskStatus.PAUSED,
            TaskStatus.REJECTED,
            TaskStatus.CANCELLED
        ),
        TaskStatus.WAITING_FOR_APPROVAL to setOf(
            TaskStatus.APPROVED_PENDING_EXECUTION,
            TaskStatus.REVISION,
            TaskStatus.QUEUED,     // owner requested changes
            TaskStatus.REJECTED,   // owner rejected
            TaskStatus.CANCELLED,  // owner rejected
            TaskStatus.FAILED,
            TaskStatus.PAUSED
        ),
        TaskStatus.APPROVED_PENDING_EXECUTION to setOf(
            TaskStatus.IN_PROGRESS,          // MUST pass through authorized handler
            TaskStatus.WAITING_FOR_APPROVAL, // if invalidated, revoked, or re-review needed
            TaskStatus.FAILED,
            TaskStatus.CANCELLED,
            TaskStatus.PAUSED
        ),
        TaskStatus.PAUSED to setOf(
            TaskStatus.QUEUED,
            TaskStatus.ACCEPTED,
            TaskStatus.WAITING_FOR_DEPENDENCY,
            TaskStatus.APPROVED_PENDING_EXECUTION,
            TaskStatus.CANCELLED
        ),
        TaskStatus.FAILED to setOf(
            TaskStatus.QUEUED, // explicit bounded retry
            TaskStatus.ESCALATED,
            TaskStatus.CANCELLED
        ),
        TaskStatus.REJECTED to setOf(
            TaskStatus.REVISION,
            TaskStatus.CANCELLED
        ),
        TaskStatus.COMPLETED to emptySet(), // immutable terminal verified state
        TaskStatus.CANCELLED to emptySet()  // immutable terminal cancelled state
    )

    fun canTransition(from: TaskStatus, to: TaskStatus): Boolean {
        if (from == to) return true
        return allowedTransitions[from]?.contains(to) == true
    }

    fun requireTransition(fromRaw: String, to: TaskStatus): TaskStatus {
        val from = TaskStatus.fromLegacy(fromRaw)
        require(canTransition(from, to)) {
            "Illegal task state transition: $from -> $to"
        }
        return to
    }

    fun isTerminal(statusRaw: String): Boolean {
        val st = TaskStatus.fromLegacy(statusRaw)
        return st == TaskStatus.COMPLETED || st == TaskStatus.CANCELLED
    }

    fun allowedSourceStatesFor(target: TaskStatus): List<String> =
        allowedTransitions.entries
            .filter { target in it.value }
            .map { it.key.name }
}

/**
 * Cryptographic binding helper for Owner Approvals with deterministic JSON canonicalization.
 *
 * Approvals are bound to:
 * - actionType
 * - canonicalized JSON parameters (sorted keys, normalized numbers, escaped strings, nested structures)
 * - requestVersion
 * - taskId (associated task)
 * - companyId (company identity)
 */
object ApprovalIntegrity {

    val EXTERNAL_UNIMPLEMENTED_ACTIONS = setOf(
        "EXTERNAL_EMAIL",
        "EXTERNAL_PUBLISH",
        "PUBLISH_CONTENT",
        "FINANCIAL_TX",
        "PURCHASE",
        "EXTERNAL_ACCOUNT_MOD",
        "DESTRUCTIVE_COMMAND"
    )

    /**
     * Produces deterministic canonical JSON using a strict RFC 8259 recursive-descent parser.
     *
     * Strictly rejects:
     * - Trailing garbage after the root value
     * - Duplicate object keys at any depth (including unicode-escaped duplicates)
     * - Trailing commas, single-quoted strings, unquoted keys, and comments
     * - Unescaped control chars, invalid escape sequences, and lone UTF-16 surrogates
     * - Invalid numbers (leading zeros like 01, +1, .5, 5., 1e, NaN, Infinity)
     * - Excessive nesting (> 64 levels) or extreme exponents (|exp| > 10_000)
     *
     * Empty/blank input maps to "{}" for parameterless approvals.
     */
    fun canonicalizeJson(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "{}"
        return StrictJsonCanonicalizer(trimmed).parseAndCanonicalize()
    }

    private class StrictJsonCanonicalizer(private val input: String) {
        private var pos = 0
        private val len = input.length
        private val maxDepth = 64

        fun parseAndCanonicalize(): String {
            skipWhitespace()
            val canonical = parseValue(depth = 0)
            skipWhitespace()
            if (pos != len) {
                throw IllegalArgumentException("Trailing unexpected character '${input[pos]}' at index $pos.")
            }
            return canonical
        }

        private fun skipWhitespace() {
            while (pos < len) {
                when (input[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        private fun parseValue(depth: Int): String {
            if (depth > maxDepth) {
                throw IllegalArgumentException("JSON nesting depth exceeds maximum ($maxDepth).")
            }
            if (pos >= len) {
                throw IllegalArgumentException("Unexpected end of JSON input at index $pos.")
            }
            return when (input[pos]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> quoteJsonString(parseString())
                't' -> parseLiteral("true")
                'f' -> parseLiteral("false")
                'n' -> parseLiteral("null")
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Invalid JSON token starting with '${input[pos]}' at index $pos.")
            }
        }

        private fun parseObject(depth: Int): String {
            expect('{')
            skipWhitespace()
            if (pos < len && input[pos] == '}') {
                pos++
                return "{}"
            }
            val entries = sortedMapOf<String, String>()
            while (true) {
                skipWhitespace()
                if (pos >= len || input[pos] != '"') {
                    throw IllegalArgumentException("Expected quoted object key at index $pos.")
                }
                val key = parseString()
                if (entries.containsKey(key)) {
                    throw IllegalArgumentException("Duplicate JSON object key '$key' rejected.")
                }
                skipWhitespace()
                expect(':')
                skipWhitespace()
                entries[key] = parseValue(depth)
                skipWhitespace()
                when {
                    pos < len && input[pos] == ',' -> {
                        pos++
                        skipWhitespace()
                        if (pos < len && input[pos] == '}') {
                            throw IllegalArgumentException("Trailing comma in JSON object at index $pos.")
                        }
                    }
                    pos < len && input[pos] == '}' -> {
                        pos++
                        break
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' in JSON object at index $pos.")
                }
            }
            return entries.entries.joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
                "${quoteJsonString(k)}:$v"
            }
        }

        private fun parseArray(depth: Int): String {
            expect('[')
            skipWhitespace()
            if (pos < len && input[pos] == ']') {
                pos++
                return "[]"
            }
            val items = mutableListOf<String>()
            while (true) {
                skipWhitespace()
                items.add(parseValue(depth))
                skipWhitespace()
                when {
                    pos < len && input[pos] == ',' -> {
                        pos++
                        skipWhitespace()
                        if (pos < len && input[pos] == ']') {
                            throw IllegalArgumentException("Trailing comma in JSON array at index $pos.")
                        }
                    }
                    pos < len && input[pos] == ']' -> {
                        pos++
                        break
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' in JSON array at index $pos.")
                }
            }
            return items.joinToString(prefix = "[", postfix = "]", separator = ",")
        }

        private fun parseString(): String {
            expect('"')
            val out = StringBuilder()
            while (pos < len) {
                val ch = input[pos++]
                when {
                    ch == '"' -> return out.toString()
                    ch.code < 0x20 -> throw IllegalArgumentException("Unescaped control character in JSON string at index ${pos - 1}.")
                    ch == '\\' -> {
                        if (pos >= len) throw IllegalArgumentException("Unterminated escape sequence at index $pos.")
                        when (val esc = input[pos++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                val codeUnit = parseHex4()
                                if (codeUnit in 0xD800..0xDBFF) {
                                    // High surrogate MUST be followed by a valid low surrogate escape
                                    if (pos + 2 > len || input[pos] != '\\' || input[pos + 1] != 'u') {
                                        throw IllegalArgumentException("Unpaired high UTF-16 surrogate at index $pos.")
                                    }
                                    pos += 2
                                    val low = parseHex4()
                                    if (low !in 0xDC00..0xDFFF) {
                                        throw IllegalArgumentException("Invalid low UTF-16 surrogate at index $pos.")
                                    }
                                    out.append(codeUnit.toChar())
                                    out.append(low.toChar())
                                } else if (codeUnit in 0xDC00..0xDFFF) {
                                    throw IllegalArgumentException("Unpaired low UTF-16 surrogate at index $pos.")
                                } else {
                                    out.append(codeUnit.toChar())
                                }
                            }
                            else -> throw IllegalArgumentException("Invalid escape sequence '\\$esc' at index ${pos - 1}.")
                        }
                    }
                    ch.isHighSurrogate() -> {
                        if (pos >= len || !input[pos].isLowSurrogate()) {
                            throw IllegalArgumentException("Unpaired high UTF-16 surrogate at index ${pos - 1}.")
                        }
                        out.append(ch)
                        out.append(input[pos++])
                    }
                    ch.isLowSurrogate() -> throw IllegalArgumentException("Unpaired low UTF-16 surrogate at index ${pos - 1}.")
                    else -> out.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string.")
        }

        private fun parseHex4(): Int {
            if (pos + 4 > len) {
                throw IllegalArgumentException("Incomplete unicode escape sequence at index $pos.")
            }
            var value = 0
            repeat(4) {
                val c = input[pos++]
                val digit = when (c) {
                    in '0'..'9' -> c - '0'
                    in 'a'..'f' -> c - 'a' + 10
                    in 'A'..'F' -> c - 'A' + 10
                    else -> throw IllegalArgumentException("Invalid hex digit '$c' in unicode escape at index ${pos - 1}.")
                }
                value = (value shl 4) or digit
            }
            return value
        }

        private fun parseNumber(): String {
            val start = pos
            if (input[pos] == '-') pos++
            if (pos >= len) throw IllegalArgumentException("Incomplete number at index $start.")

            when (input[pos]) {
                '0' -> {
                    pos++
                    if (pos < len && input[pos] in '0'..'9') {
                        throw IllegalArgumentException("Leading zero in JSON number at index $start.")
                    }
                }
                in '1'..'9' -> {
                    while (pos < len && input[pos] in '0'..'9') pos++
                }
                else -> throw IllegalArgumentException("Invalid JSON number at index $start.")
            }

            if (pos < len && input[pos] == '.') {
                pos++
                val fracStart = pos
                while (pos < len && input[pos] in '0'..'9') pos++
                if (pos == fracStart) {
                    throw IllegalArgumentException("Missing fractional digits in JSON number at index $start.")
                }
            }

            if (pos < len && (input[pos] == 'e' || input[pos] == 'E')) {
                pos++
                if (pos < len && (input[pos] == '+' || input[pos] == '-')) pos++
                val expStart = pos
                while (pos < len && input[pos] in '0'..'9') pos++
                if (pos == expStart) {
                    throw IllegalArgumentException("Missing exponent digits in JSON number at index $start.")
                }
                val expText = input.substring(expStart, pos).trimStart('0').ifEmpty { "0" }
                if (expText.length > 5 || expText.toInt() > 10_000) {
                    throw IllegalArgumentException("JSON number exponent out of safe canonical bounds at index $start.")
                }
            }

            val rawNum = input.substring(start, pos)
            val bd = runCatching { BigDecimal(rawNum) }.getOrElse {
                throw IllegalArgumentException("Invalid numeric representation '$rawNum' at index $start.", it)
            }
            return normalizeDecimal(bd)
        }

        private fun parseLiteral(expected: String): String {
            if (!input.startsWith(expected, startIndex = pos)) {
                throw IllegalArgumentException("Invalid JSON literal at index $pos; expected '$expected'.")
            }
            pos += expected.length
            return expected
        }

        private fun expect(ch: Char) {
            if (pos >= len || input[pos] != ch) {
                throw IllegalArgumentException("Expected '$ch' at index $pos.")
            }
            pos++
        }
    }

    private fun normalizeDecimal(bd: BigDecimal): String {
        val stripped = bd.stripTrailingZeros()
        return if (stripped.compareTo(BigDecimal.ZERO) == 0) "0" else stripped.toPlainString()
    }

    private fun quoteJsonString(s: String): String = buildString(s.length + 2) {
        append('"')
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        append("\\u%04x".format(ch.code))
                    } else {
                        append(ch)
                    }
                }
            }
        }
        append('"')
    }

    /**
     * Computes SHA-256 over canonical representation bound to actionType, canonical JSON payload,
     * requestVersion, taskId, and companyId.
     */
    fun computePayloadHash(
        actionType: String,
        payloadJson: String,
        requestVersion: Int,
        taskId: String = "",
        companyId: String = ""
    ): String {
        val canonicalPayload = canonicalizeJson(payloadJson)
        val canonicalEnvelope = buildString {
            append("company=").append(companyId.trim())
            append("|task=").append(taskId.trim())
            append("|action=").append(actionType.trim())
            append("|v=").append(requestVersion)
            append("|payload=").append(canonicalPayload)
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(canonicalEnvelope.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun verifyApprovalForExecution(
        approval: ApprovalEntity,
        currentActionType: String,
        currentPayloadJson: String,
        currentVersion: Int,
        currentTaskId: String = approval.relatedTaskId.orEmpty(),
        currentCompanyId: String = approval.companyId,
        nowMs: Long = System.currentTimeMillis()
    ): ApprovalVerificationResult {
        if (approval.status == "REVOKED" || approval.revokedAt != null) {
            return ApprovalVerificationResult.Invalid("Approval has been revoked by the Owner.")
        }
        if (approval.status == "REJECTED") {
            return ApprovalVerificationResult.Invalid("Approval was rejected by the Owner.")
        }
        if (approval.status == "CHANGES_REQUESTED") {
            return ApprovalVerificationResult.Invalid("Owner requested changes; submit a revised draft.")
        }
        if (approval.status != "APPROVED") {
            return ApprovalVerificationResult.Invalid("Approval is not granted (status: ${approval.status}).")
        }
        if (approval.executionStatus == "EXECUTED" || approval.executedAt != null) {
            return ApprovalVerificationResult.Invalid("Approval was already executed (replay prevented).")
        }
        if (approval.executionStatus == "INVALIDATED") {
            return ApprovalVerificationResult.Invalid("Approval was previously invalidated.")
        }
        if (approval.expiresAt != null && nowMs > approval.expiresAt) {
            return ApprovalVerificationResult.Invalid("Approval has expired; request fresh Owner sign-off.")
        }
        if (approval.companyId != currentCompanyId) {
            return ApprovalVerificationResult.Invalid("Company identity mismatch for approval.")
        }
        if (!approval.relatedTaskId.isNullOrBlank() && approval.relatedTaskId != currentTaskId) {
            return ApprovalVerificationResult.Invalid("Task identity mismatch for approval.")
        }
        if (approval.actionType != currentActionType || approval.requestVersion != currentVersion) {
            return ApprovalVerificationResult.Invalid("Action type or version changed after approval.")
        }
        val expectedHash = try {
            computePayloadHash(
                actionType = currentActionType,
                payloadJson = currentPayloadJson,
                requestVersion = currentVersion,
                taskId = currentTaskId,
                companyId = currentCompanyId
            )
        } catch (e: IllegalArgumentException) {
            return ApprovalVerificationResult.Invalid("Invalid action payload JSON: ${e.message}")
        }
        val matches = MessageDigest.isEqual(
            expectedHash.toByteArray(Charsets.UTF_8),
            approval.actionPayloadHash.toByteArray(Charsets.UTF_8)
        )
        if (!matches) {
            return ApprovalVerificationResult.Invalid("Action parameters changed after approval (canonical hash mismatch).")
        }
        return ApprovalVerificationResult.Valid(
            isDraftOnly = currentActionType in EXTERNAL_UNIMPLEMENTED_ACTIONS
        )
    }
}

sealed class ApprovalVerificationResult {
    data class Valid(val isDraftOnly: Boolean) : ApprovalVerificationResult()
    data class Invalid(val reason: String) : ApprovalVerificationResult()
}
