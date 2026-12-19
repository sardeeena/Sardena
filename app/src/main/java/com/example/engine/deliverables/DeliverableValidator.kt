package com.example.engine.deliverables

import com.example.data.db.DeliverableEntity
import com.example.data.db.DeliverableVersionEntity
import com.example.engine.orchestrator.ApprovalIntegrity
import java.io.File
import java.util.UUID

data class DeliverableValidationResult(
    val status: String, // VALID, INVALID
    val passed: Boolean,
    val notes: String,
    val qualityScore: Int
)

/**
 * Validates deliverable artifacts before a task may be marked COMPLETED.
 * - JSON: strict RFC 8259 validation via StrictJsonCanonicalizer (no trailing garbage or duplicate keys).
 * - CSV: requires header row, >= 1 data row, and consistent column counts across all rows.
 * - MD / TXT / HTML: non-empty, minimum meaningful length, optional required-field headings.
 * - PDF: non-zero size and `%PDF-` header signature.
 * - XLSX: non-zero size and ZIP `PK` magic bytes.
 */
object DeliverableValidator {

    fun validateFile(
        deliverable: DeliverableEntity,
        requiredFields: List<String> = emptyList()
    ): DeliverableValidationResult {
        val file = File(deliverable.filePath)
        if (!file.exists() || !file.isFile) {
            return DeliverableValidationResult("INVALID", false, "Deliverable file missing on disk.", 0)
        }
        val bytes = runCatching { file.readBytes() }.getOrElse {
            return DeliverableValidationResult("INVALID", false, "Could not read deliverable file: ${it.message}", 0)
        }
        if (bytes.isEmpty()) {
            return DeliverableValidationResult("INVALID", false, "Deliverable file is empty (0 bytes).", 0)
        }

        val format = deliverable.format.uppercase()
        return when (format) {
            "JSON" -> validateJson(String(bytes, Charsets.UTF_8), requiredFields)
            "CSV" -> validateCsv(String(bytes, Charsets.UTF_8), requiredFields)
            "PDF" -> validatePdf(bytes)
            "XLSX" -> validateXlsx(bytes)
            else -> validateText(String(bytes, Charsets.UTF_8), requiredFields)
        }
    }

    fun validateContent(
        format: String,
        content: String,
        requiredFields: List<String> = emptyList()
    ): DeliverableValidationResult = when (format.uppercase()) {
        "JSON" -> validateJson(content, requiredFields)
        "CSV" -> validateCsv(content, requiredFields)
        else -> validateText(content, requiredFields)
    }

    private fun validateJson(raw: String, requiredFields: List<String>): DeliverableValidationResult {
        return try {
            val canonical = ApprovalIntegrity.canonicalizeJson(raw)
            val missing = requiredFields.filter { field ->
                !canonical.contains("\"$field\"")
            }
            if (missing.isNotEmpty()) {
                DeliverableValidationResult(
                    status = "INVALID",
                    passed = false,
                    notes = "JSON valid, but missing required field(s): ${missing.joinToString()}",
                    qualityScore = 35
                )
            } else {
                DeliverableValidationResult(
                    status = "VALID",
                    passed = true,
                    notes = "Strict RFC 8259 JSON validated (${canonical.length} canonical chars).",
                    qualityScore = 92
                )
            }
        } catch (e: IllegalArgumentException) {
            DeliverableValidationResult(
                status = "INVALID",
                passed = false,
                notes = "Invalid JSON: ${e.message}",
                qualityScore = 0
            )
        }
    }

    private fun validateCsv(raw: String, requiredFields: List<String>): DeliverableValidationResult {
        val lines = raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.size < 2) {
            return DeliverableValidationResult(
                status = "INVALID",
                passed = false,
                notes = "CSV requires a header row and at least one data row (found ${lines.size} line(s)).",
                qualityScore = 10
            )
        }
        val parsedRows = lines.map { parseCsvRow(it) }
        val expectedCols = parsedRows.first().size
        if (expectedCols == 0) {
            return DeliverableValidationResult("INVALID", false, "CSV header has 0 columns.", 0)
        }
        val badRowIdx = parsedRows.indexOfFirst { it.size != expectedCols }
        if (badRowIdx != -1) {
            return DeliverableValidationResult(
                status = "INVALID",
                passed = false,
                notes = "CSV column mismatch at row ${badRowIdx + 1}: expected $expectedCols, found ${parsedRows[badRowIdx].size}.",
                qualityScore = 20
            )
        }
        val headersLower = parsedRows.first().map { it.lowercase() }
        val missing = requiredFields.filter { req -> headersLower.none { it == req.lowercase() } }
        if (missing.isNotEmpty()) {
            return DeliverableValidationResult(
                status = "INVALID",
                passed = false,
                notes = "CSV missing required column(s): ${missing.joinToString()}",
                qualityScore = 40
            )
        }
        return DeliverableValidationResult(
            status = "VALID",
            passed = true,
            notes = "CSV validated: $expectedCols column(s), ${parsedRows.size - 1} data row(s).",
            qualityScore = 90
        )
    }

    private fun validateText(raw: String, requiredFields: List<String>): DeliverableValidationResult {
        val trimmed = raw.trim()
        if (trimmed.length < 24) {
            return DeliverableValidationResult(
                status = "INVALID",
                passed = false,
                notes = "Text/Markdown output too short (${trimmed.length} chars; minimum 24).",
                qualityScore = 15
            )
        }
        val missing = requiredFields.filter { req -> !trimmed.contains(req, ignoreCase = true) }
        if (missing.isNotEmpty()) {
            return DeliverableValidationResult(
                status = "INVALID",
                passed = false,
                notes = "Missing required section(s): ${missing.joinToString()}",
                qualityScore = 45
            )
        }
        val score = when {
            trimmed.length >= 250 && trimmed.contains("#") -> 90
            trimmed.length >= 120 -> 82
            else -> 72
        }
        return DeliverableValidationResult(
            status = "VALID",
            passed = true,
            notes = "Validated ${trimmed.length} chars.",
            qualityScore = score
        )
    }

    private fun validatePdf(bytes: ByteArray): DeliverableValidationResult {
        val header = String(bytes.take(5).toByteArray(), Charsets.US_ASCII)
        return if (header == "%PDF-") {
            DeliverableValidationResult("VALID", true, "PDF signature verified (${bytes.size} bytes).", 90)
        } else {
            DeliverableValidationResult("INVALID", false, "File lacks valid %PDF- header signature.", 0)
        }
    }

    private fun validateXlsx(bytes: ByteArray): DeliverableValidationResult {
        val isZip = bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
        return if (isZip) {
            DeliverableValidationResult("VALID", true, "OpenXML XLSX archive verified (${bytes.size} bytes).", 90)
        } else {
            DeliverableValidationResult("INVALID", false, "XLSX file lacks valid ZIP/OpenXML header.", 0)
        }
    }

    private fun parseCsvRow(line: String): List<String> {
        val cols = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == ',' && !inQuotes -> {
                    cols.add(cur.toString().trim())
                    cur.clear()
                }
                else -> cur.append(ch)
            }
            i++
        }
        cols.add(cur.toString().trim())
        return cols
    }

    fun buildVersionRecord(deliverable: DeliverableEntity): DeliverableVersionEntity =
        DeliverableVersionEntity(
            id = UUID.randomUUID().toString(),
            deliverableId = deliverable.id,
            versionNumber = deliverable.currentVersion,
            format = deliverable.format,
            fileName = deliverable.fileName,
            filePath = deliverable.filePath,
            sizeBytes = deliverable.sizeBytes,
            sha256 = deliverable.sha256,
            executionOrigin = deliverable.executionOrigin,
            validationStatus = deliverable.validationStatus,
            validationNotes = deliverable.validationNotes,
            createdByEmployeeId = deliverable.createdByEmployeeId,
            createdAt = System.currentTimeMillis()
        )
}
