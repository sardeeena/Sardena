package com.example.data.files

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import androidx.core.content.FileProvider
import com.example.data.db.CompanySeeder
import com.example.data.db.DeliverableEntity
import com.example.data.db.ExecutionOrigin
import com.example.data.db.SardenaDatabase
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class DeliverableFileManager(private val context: Context, private val db: SardenaDatabase? = null) {

    private val baseDir: File
        get() = File(context.filesDir, "deliverables").apply { if (!exists()) mkdirs() }


    companion object {
        const val MAX_ATTACHMENT_BYTES = 20 * 1024 * 1024
        private val ALLOWED_ATTACHMENT_MIMES = setOf(
            "image/jpeg", "image/png", "image/webp", "application/pdf",
            "text/plain", "text/csv", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        )

        private const val MAX_XLSX_ENTRIES = 64
        private const val MAX_XLSX_UNCOMPRESSED_BYTES = 16L * 1024L * 1024L // 16 MB zip-bomb cap
        private const val MAX_XLSX_ROWS = 5000
        private const val MAX_XLSX_COLS = 128

        private val FORMULA_TRIGGER_CHARS = setOf('=', '+', '-', '@', '\t', '\r')
        private val SAFE_FORMULA_REGEX = Regex("^[A-Za-z0-9_.,:+\\-*/()\\s$]{1,200}$")
        private val BLOCKED_FORMULA_TOKENS = listOf("WEBSERVICE", "HYPERLINK", "IMPORT", "DDE", "CMD|", "EXEC", "SHELL", "FILTERXML")

        fun neutralizeSpreadsheetText(raw: String): String {
            if (raw.isEmpty()) return raw
            return if (raw.first() in FORMULA_TRIGGER_CHARS) "'$raw" else raw
        }

        internal fun sanitizeTrustedFormula(raw: String): String? {
            val expr = raw.trim().removePrefix("=").trim()
            if (expr.isEmpty() || !SAFE_FORMULA_REGEX.matches(expr)) return null
            val upper = expr.uppercase()
            if (BLOCKED_FORMULA_TOKENS.any { upper.contains(it) }) return null
            return expr
        }
    }

    suspend fun importConversationAttachment(
        uri: Uri,
        conversationId: String,
        actorId: String,
        companyId: String
    ): DeliverableEntity {
        requireAuthorizedOwner(actorId, companyId)
        val conversation = requireNotNull(database().communicationDao().getConversation(conversationId)) {
            "Conversation not found."
        }
        require(conversation.companyId == companyId) { "Conversation belongs to another company." }
        val membership = database().communicationDao().getMember(conversationId, actorId)
        require(membership?.membershipStatus == "ACTIVE") { "Active conversation membership is required." }
        val resolver = context.contentResolver
        val mime = (resolver.getType(uri) ?: "application/octet-stream").substringBefore(';').lowercase()
        require(mime in ALLOWED_ATTACHMENT_MIMES) { "This file type is not allowed in conversations." }
        val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: "attachment"
        val input = resolver.openInputStream(uri) ?: error("Cannot open the selected attachment.")
        val output = ByteArrayOutputStream()
        input.use { stream ->
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_ATTACHMENT_BYTES) { "Attachments are limited to 20 MB." }
                output.write(buffer, 0, count)
            }
        }
        return storeConversationAttachment(displayName, mime, output.toByteArray(), actorId, companyId, conversationId)
    }

    private fun storeConversationAttachment(
        displayName: String,
        mimeType: String,
        bytes: ByteArray,
        createdByEmployeeId: String,
        companyId: String,
        conversationId: String
    ): DeliverableEntity {
        require(mimeType.lowercase() in ALLOWED_ATTACHMENT_MIMES) { "Unsupported attachment type." }
        require(bytes.isNotEmpty() && bytes.size <= MAX_ATTACHMENT_BYTES) { "Attachment must be between 1 byte and 20 MB." }
        validateConversationAttachmentPayload(mimeType.lowercase(), bytes)
        val ext = displayName.substringAfterLast('.', "").lowercase().replace(Regex("[^a-z0-9]"), "").take(8)
            .ifBlank { extensionForMime(mimeType) }
        val uniqueBase = "${displayName.substringBeforeLast('.', displayName)}_${UUID.randomUUID().toString().take(8)}"
        val fileName = sanitizeFileName(uniqueBase, ext)
        val file = safeResolve(fileName)
        file.writeBytes(bytes)
        return DeliverableEntity(
            id = "attachment-${UUID.randomUUID()}",
            companyId = companyId,
            title = displayName.take(120),
            format = "ATTACHMENT",
            fileName = fileName,
            filePath = file.absolutePath,
            sizeBytes = bytes.size.toLong(),
            createdByEmployeeId = createdByEmployeeId,
            summary = "Conversation attachment for $conversationId",
            sha256 = sha256(bytes),
            validationStatus = "VALID",
            validationNotes = "MIME:$mimeType; allowlist and file signature validated."
        )
    }

    suspend fun readStoredBytes(deliverableId: String, actorId: String, companyId: String): ByteArray {
        val deliverable = requireAuthorizedDeliverable(deliverableId, actorId, companyId)
        return readVerifiedBytes(deliverable)
    }

    suspend fun readStoredBytesForBackup(deliverableId: String, companyId: String): ByteArray =
        readStoredBytes(deliverableId, CompanySeeder.OWNER_ID, companyId)

    private fun readVerifiedBytes(deliverable: DeliverableEntity): ByteArray {
        val file = safeResolve(deliverable.fileName)
        require(file.isFile && file.length() == deliverable.sizeBytes) { "Attachment file is missing or has changed." }
        val bytes = file.readBytes()
        require(sha256(bytes) == deliverable.sha256) { "Attachment integrity check failed." }
        return bytes
    }

    private fun database(): SardenaDatabase =
        requireNotNull(db) { "Deliverable authorization database is not configured." }

    private suspend fun requireAuthorizedOwner(actorId: String, companyId: String) {
        require(actorId == CompanySeeder.OWNER_ID) { "Only the authenticated Owner may access local deliverables." }
        val database = database()
        val activeCompany = database.companyDao().getPrimaryCompany()
            ?: throw IllegalStateException("No active company is initialized.")
        require(activeCompany.id == companyId) { "Deliverable access is outside the active company." }
        val actor = database.employeeDao().getById(actorId)
            ?: throw IllegalArgumentException("Owner account not found.")
        require(actor.companyId == activeCompany.id && actor.seniority == "OWNER") {
            "Persisted Owner identity is required."
        }
        require(actor.status !in setOf("SUSPENDED", "ARCHIVED")) {
            "Inactive Owner accounts cannot access deliverables."
        }
    }

    suspend fun validateStoredDeliverable(
        deliverableId: String,
        companyId: String,
        requiredFields: List<String> = emptyList()
    ): com.example.engine.deliverables.DeliverableValidationResult {
        val database = database()
        val activeCompany = database.companyDao().getPrimaryCompany()
            ?: throw IllegalStateException("No active company is initialized.")
        require(activeCompany.id == companyId) { "Deliverable validation is outside the active company." }
        val deliverable = database.knowledgeDao().getDeliverable(deliverableId)
            ?: throw IllegalArgumentException("Deliverable not found.")
        require(deliverable.companyId == companyId) { "Deliverable belongs to another company." }
        val bytes = readVerifiedBytes(deliverable)
        return com.example.engine.deliverables.DeliverableValidator.validateBytes(
            deliverable.format,
            bytes,
            requiredFields
        )
    }

    private suspend fun requireAuthorizedDeliverable(
        deliverableId: String,
        actorId: String,
        companyId: String
    ): DeliverableEntity {
        requireAuthorizedOwner(actorId, companyId)
        val deliverable = database().knowledgeDao().getDeliverable(deliverableId)
            ?: throw IllegalArgumentException("Deliverable not found.")
        require(deliverable.companyId == companyId) { "Deliverable belongs to another company." }
        return deliverable
    }

    fun restoreConversationAttachment(
        id: String, title: String, fileName: String, mimeType: String, bytes: ByteArray,
        createdByEmployeeId: String, companyId: String, createdAt: Long, expectedSha256: String
    ): DeliverableEntity {
        require(sha256(bytes) == expectedSha256) { "Backup attachment checksum mismatch." }
        val stored = storeConversationAttachment(fileName, mimeType, bytes, createdByEmployeeId, companyId, "RESTORE")
        return stored.copy(
            id = id, companyId = companyId, title = title, createdAt = createdAt,
            sha256 = expectedSha256, summary = "Restored conversation attachment"
        )
    }

    /** Deletes only a file created inside the private deliverables directory during a failed restore. */
    fun deleteRestoredFile(filePath: String) {
        val root = baseDir.canonicalFile
        val target = File(filePath).canonicalFile
        require(target.parentFile == root) { "Refusing to delete a file outside private deliverable storage." }
        if (target.exists()) require(target.isFile && target.delete()) {
            "Failed to remove an orphaned restored attachment."
        }
    }

    /**
     * Removes stale files left behind if the process died between writing an attachment
     * and committing its Room row. Only old, unreferenced regular files directly inside
     * private deliverable storage are eligible; recent files are left alone because a
     * concurrent import/restore may still be preparing their database transaction.
     *
     * @return number of orphan files successfully removed.
     */
    suspend fun cleanupOrphanedFiles(
        now: Long = System.currentTimeMillis(),
        minimumAgeMs: Long = 24L * 60L * 60L * 1000L
    ): Int {
        require(minimumAgeMs >= 60L * 60L * 1000L) { "Orphan cleanup age must be at least one hour." }
        val root = baseDir.canonicalFile
        val referencedNames = database().knowledgeDao().getAllDeliverables()
            .mapTo(mutableSetOf()) { it.fileName }
        val cutoff = now - minimumAgeMs
        var removed = 0
        root.listFiles()?.forEach { candidate ->
            val canonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return@forEach
            if (canonical.parentFile != root || !canonical.isFile) return@forEach
            if (canonical.name in referencedNames || canonical.lastModified() > cutoff) return@forEach
            if (canonical.delete()) removed++
        }
        return removed
    }

    private fun extensionForMime(mime: String): String = when (mime) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "application/pdf" -> "pdf"
        "text/csv" -> "csv"
        "text/plain" -> "txt"
        else -> "bin"
    }

    fun validateConversationAttachmentPayload(mime: String, bytes: ByteArray) {
        require(mime in ALLOWED_ATTACHMENT_MIMES) { "Unsupported attachment MIME type." }
        require(bytes.isNotEmpty() && bytes.size <= MAX_ATTACHMENT_BYTES) { "Attachment must be between 1 byte and 20 MB." }
        when (mime) {
            "application/pdf" -> require(bytes.size >= 5 && bytes.copyOfRange(0, 5).toString(Charsets.US_ASCII) == "%PDF-") { "Invalid PDF file." }
            "image/png" -> require(bytes.size >= 8 && bytes.take(8).map { it.toInt() and 0xff } == listOf(137,80,78,71,13,10,26,10)) { "Invalid PNG file." }
            "image/jpeg" -> require(bytes.size >= 3 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() && bytes[2] == 0xff.toByte()) { "Invalid JPEG file." }
            "image/webp" -> require(bytes.size >= 12 && bytes.copyOfRange(0,4).toString(Charsets.US_ASCII) == "RIFF" && bytes.copyOfRange(8,12).toString(Charsets.US_ASCII) == "WEBP") { "Invalid WebP file." }
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation" ->
                require(bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte()) { "Invalid Office document." }
            "text/plain", "text/csv" -> require(bytes.none { it == 0.toByte() }) { "Invalid text attachment." }
        }
    }

    fun sanitizeFileName(raw: String, ext: String): String {
        val clean = raw.lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(40)
            .ifBlank { "deliverable" }
        return "${clean}_${System.currentTimeMillis() % 100_000}.$ext"
    }

    fun writeTextDeliverable(
        title: String,
        format: String, // TXT, MD, CSV, JSON, HTML
        content: String,
        createdByEmployeeId: String,
        departmentId: String?,
        projectId: String?,
        taskId: String?,
        summary: String,
        executionOrigin: String = ExecutionOrigin.NONE.name,
        validationStatus: String = "PENDING",
        validationNotes: String = "",
        currentVersion: Int = 1
    ): DeliverableEntity {
        val ext = format.lowercase()
        val fileName = sanitizeFileName(title, ext)
        val file = safeResolve(fileName)
        val bytes = content.toByteArray(Charsets.UTF_8)
        file.writeBytes(bytes)
        return DeliverableEntity(
            id = UUID.randomUUID().toString(),
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            title = title,
            format = format.uppercase(),
            fileName = fileName,
            filePath = file.absolutePath,
            sizeBytes = bytes.size.toLong(),
            createdByEmployeeId = createdByEmployeeId,
            departmentId = departmentId,
            projectId = projectId,
            taskId = taskId,
            summary = summary,
            sha256 = sha256(bytes),
            executionOrigin = executionOrigin,
            validationStatus = validationStatus,
            validationNotes = validationNotes,
            currentVersion = currentVersion
        )
    }

    fun writePdfDeliverable(
        title: String,
        bodyLines: List<String>,
        createdByEmployeeId: String,
        departmentId: String?,
        projectId: String?,
        taskId: String?,
        summary: String,
        executionOrigin: String = ExecutionOrigin.NONE.name,
        validationStatus: String = "PENDING",
        validationNotes: String = "",
        currentVersion: Int = 1
    ): DeliverableEntity {
        val fileName = sanitizeFileName(title, "pdf")
        val file = safeResolve(fileName)
        val wrapped = bodyLines.flatMap { wrapLine(it, 84) }
        val pdf = PdfDocument()
        val nativeOk = try {
            val pageWidth = 595
            val pageHeight = 842
            val margin = 42f
            val lineHeight = 16f

            val titlePaint = Paint().apply {
                color = Color.rgb(34, 24, 68)
                textSize = 18f
                isFakeBoldText = true
                isAntiAlias = true
            }
            val bodyPaint = Paint().apply {
                color = Color.rgb(40, 40, 50)
                textSize = 10.5f
                isAntiAlias = true
            }
            val footerPaint = Paint().apply {
                color = Color.rgb(120, 120, 135)
                textSize = 8.5f
                isAntiAlias = true
            }

            var pageNum = 1
            var y = margin + 36f
            var page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
            var canvas = page.canvas
            canvas.drawText(title.take(64), margin, margin + 12f, titlePaint)
            canvas.drawLine(margin, margin + 20f, pageWidth - margin, margin + 20f, footerPaint)

            for (line in wrapped) {
                if (y > pageHeight - 48f) {
                    canvas.drawText("Sardena OPS • Page $pageNum", margin, pageHeight - 24f, footerPaint)
                    pdf.finishPage(page)
                    pageNum++
                    page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                    canvas = page.canvas
                    y = margin + 16f
                }
                canvas.drawText(line, margin, y, bodyPaint)
                y += lineHeight
            }
            canvas.drawText("Sardena OPS • Page $pageNum", margin, pageHeight - 24f, footerPaint)
            pdf.finishPage(page)
            FileOutputStream(file).use { pdf.writeTo(it) }
            true
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { pdf.close() }
        }

        if (!nativeOk) {
            file.writeBytes(buildMinimalPdfBytes(title, wrapped))
        }

        val bytes = file.readBytes()
        return DeliverableEntity(
            id = UUID.randomUUID().toString(),
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            title = title,
            format = "PDF",
            fileName = fileName,
            filePath = file.absolutePath,
            sizeBytes = bytes.size.toLong(),
            createdByEmployeeId = createdByEmployeeId,
            departmentId = departmentId,
            projectId = projectId,
            taskId = taskId,
            summary = summary,
            sha256 = sha256(bytes),
            executionOrigin = executionOrigin,
            validationStatus = validationStatus,
            validationNotes = validationNotes,
            currentVersion = currentVersion
        )
    }

    /**
     * Generates a standards-compliant OpenXML .xlsx workbook locally without heavy POI dependencies.
     *
     * Security guarantees:
     * - Ordinary values from [headers] and [rows] are NEVER emitted as spreadsheet formulas (`<f>`).
     * - Strings beginning with spreadsheet formula triggers (`=`, `+`, `-`, `@`, `\t`, `\r`) are
     *   neutralized as safe text values.
     * - Only entries explicitly supplied in [trustedFormulas] (keyed by 0-based `(dataRowIndex, colIndex)`)
     *   may emit `<f>` formula nodes, and formula syntax is restricted to safe non-external expressions.
     */
    fun writeXlsxDeliverable(
        title: String,
        sheetName: String,
        headers: List<String>,
        rows: List<List<String>>,
        createdByEmployeeId: String,
        departmentId: String?,
        projectId: String?,
        taskId: String?,
        summary: String,
        executionOrigin: String = ExecutionOrigin.NONE.name,
        validationStatus: String = "PENDING",
        validationNotes: String = "",
        currentVersion: Int = 1,
        trustedFormulas: Map<Pair<Int, Int>, String> = emptyMap()
    ): DeliverableEntity {
        val fileName = sanitizeFileName(title, "xlsx")
        val file = safeResolve(fileName)
        val allRows = listOf(headers) + rows
        val safeSheet = sheetName.replace(Regex("[^a-zA-Z0-9 ]"), "").take(28).ifBlank { "Sheet1" }

        val sheetXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
            allRows.forEachIndexed { rIdx, row ->
                val rNum = rIdx + 1
                append("""<row r="$rNum">""")
                row.forEachIndexed { cIdx, cellVal ->
                    val ref = "${colLetter(cIdx)}$rNum"
                    val trustedFormula = if (rIdx > 0) trustedFormulas[(rIdx - 1) to cIdx] else null
                    val numeric = if (rIdx > 0 && trustedFormula == null) cellVal.toDoubleOrNull()?.takeIf { it.isFinite() } else null
                    when {
                        trustedFormula != null -> {
                            val cleanFormula = sanitizeTrustedFormula(trustedFormula)
                            if (cleanFormula != null) {
                                append("""<c r="$ref"><f>${escapeXml(cleanFormula)}</f></c>""")
                            } else {
                                append("""<c r="$ref" t="inlineStr"><is><t>${escapeXml(neutralizeSpreadsheetText(cellVal))}</t></is></c>""")
                            }
                        }
                        numeric != null -> append("""<c r="$ref"><v>$numeric</v></c>""")
                        else -> append("""<c r="$ref" t="inlineStr"><is><t>${escapeXml(neutralizeSpreadsheetText(cellVal))}</t></is></c>""")
                    }
                }
                append("</row>")
            }
            append("</sheetData></worksheet>")
        }

        ZipOutputStream(FileOutputStream(file)).use { zip ->
            zipText(zip, "[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>""")
            zipText(zip, "_rels/.rels", """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            zipText(zip, "xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="${escapeXml(safeSheet)}" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            zipText(zip, "xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            zipText(zip, "xl/worksheets/sheet1.xml", sheetXml)
        }

        val bytes = file.readBytes()
        return DeliverableEntity(
            id = UUID.randomUUID().toString(),
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            title = title,
            format = "XLSX",
            fileName = fileName,
            filePath = file.absolutePath,
            sizeBytes = bytes.size.toLong(),
            createdByEmployeeId = createdByEmployeeId,
            departmentId = departmentId,
            projectId = projectId,
            taskId = taskId,
            summary = summary,
            sha256 = sha256(bytes),
            executionOrigin = executionOrigin,
            validationStatus = validationStatus,
            validationNotes = validationNotes,
            currentVersion = currentVersion
        )
    }

    data class XlsxWorksheetData(
        val sheetName: String,
        val rows: List<List<String>>
    )

    /**
     * Safely reads worksheets from an OpenXML `.xlsx` archive with strict zip-bomb bounds
     * and XXE-disabled XML parsing. Formulas are never evaluated during import.
     */
    fun readXlsxWorkbook(bytes: ByteArray): Result<List<XlsxWorksheetData>> =
        readXlsxWorkbook(ByteArrayInputStream(bytes))

    fun readXlsxWorkbook(inputStream: InputStream): Result<List<XlsxWorksheetData>> = runCatching {
        val entries = mutableMapOf<String, ByteArray>()
        var totalBytes = 0L
        var entryCount = 0

        ZipInputStream(inputStream).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entryCount++
                require(entryCount <= MAX_XLSX_ENTRIES) { "XLSX archive exceeds max entry count ($MAX_XLSX_ENTRIES)." }
                val name = entry.name.replace('\\', '/')
                require(!name.contains("..") && !name.startsWith("/")) { "Unsafe XLSX entry path: $name" }
                if (!entry.isDirectory && (name == "xl/workbook.xml" || name == "xl/sharedStrings.xml" || name.startsWith("xl/worksheets/"))) {
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var read = zip.read(buf)
                    while (read != -1) {
                        totalBytes += read
                        require(totalBytes <= MAX_XLSX_UNCOMPRESSED_BYTES) { "XLSX decompressed content exceeds 16 MB safety limit." }
                        out.write(buf, 0, read)
                        read = zip.read(buf)
                    }
                    entries[name] = out.toByteArray()
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) }.orEmpty()
        val sheetNames = entries["xl/workbook.xml"]?.let { parseWorkbookSheetNames(it) }.orEmpty()
        val worksheetEntries = entries.entries
            .filter { it.key.startsWith("xl/worksheets/sheet") && it.key.endsWith(".xml") }
            .sortedBy { it.key }
        require(worksheetEntries.isNotEmpty()) { "No worksheets found in XLSX archive." }

        worksheetEntries.mapIndexed { idx, (_, xmlBytes) ->
            val label = sheetNames.getOrNull(idx)?.ifBlank { null } ?: "Sheet${idx + 1}"
            XlsxWorksheetData(sheetName = label, rows = parseWorksheetRows(xmlBytes, sharedStrings))
        }
    }

    private fun newSafeXmlParser(bytes: ByteArray): XmlPullParser {
        val parser = Xml.newPullParser()
        runCatching { parser.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { parser.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { parser.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
        return parser
    }

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val list = mutableListOf<String>()
        val parser = newSafeXmlParser(xmlBytes)
        var inSi = false
        var inT = false
        val current = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "si" -> { inSi = true; current.setLength(0) }
                    "t" -> if (inSi) inT = true
                }
                XmlPullParser.TEXT -> if (inSi && inT) current.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "t" -> inT = false
                    "si" -> { inSi = false; list.add(current.toString()) }
                }
            }
            event = parser.next()
        }
        return list
    }

    private fun parseWorkbookSheetNames(xmlBytes: ByteArray): List<String> {
        val names = mutableListOf<String>()
        val parser = newSafeXmlParser(xmlBytes)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "sheet") {
                names.add(parser.getAttributeValue(null, "name").orEmpty())
            }
            event = parser.next()
        }
        return names
    }

    private fun parseWorksheetRows(xmlBytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val parser = newSafeXmlParser(xmlBytes)
        var currentRow: MutableList<String>? = null
        var currentCellType = ""
        var currentColIdx = -1
        var inValue = false
        var inInlineText = false
        var inFormula = false
        val cellBuf = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> if (rows.size < MAX_XLSX_ROWS) currentRow = mutableListOf()
                    "c" -> {
                        currentCellType = parser.getAttributeValue(null, "t").orEmpty()
                        val ref = parser.getAttributeValue(null, "r").orEmpty()
                        currentColIdx = parseColumnIndex(ref)
                        cellBuf.setLength(0)
                    }
                    "v" -> inValue = true
                    "t" -> inInlineText = true
                    "f" -> inFormula = true
                }
                XmlPullParser.TEXT -> if (inValue || inInlineText) cellBuf.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "v" -> inValue = false
                    "t" -> inInlineText = false
                    "f" -> inFormula = false
                    "c" -> {
                        val row = currentRow
                        if (row != null && currentColIdx in 0 until MAX_XLSX_COLS) {
                            while (row.size < currentColIdx) row.add("")
                            val rawText = cellBuf.toString()
                            val value = when {
                                currentCellType == "s" -> rawText.toIntOrNull()?.let { sharedStrings.getOrNull(it) }.orEmpty()
                                currentCellType == "b" -> if (rawText == "1") "TRUE" else "FALSE"
                                currentCellType == "inlineStr" || currentCellType == "str" -> rawText
                                inFormula -> ""
                                else -> rawText
                            }
                            if (row.size == currentColIdx) row.add(value) else row[currentColIdx] = value
                        }
                    }
                    "row" -> {
                        currentRow?.let { rows.add(it) }
                        currentRow = null
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    private fun parseColumnIndex(cellRef: String): Int {
        val letters = cellRef.takeWhile { it.isLetter() }.uppercase()
        if (letters.isEmpty()) return -1
        var idx = 0
        for (ch in letters) {
            idx = idx * 26 + (ch - 'A' + 1)
        }
        return idx - 1
    }

    suspend fun readPreview(deliverableId: String, actorId: String, companyId: String): String {
        val deliverable = requireAuthorizedDeliverable(deliverableId, actorId, companyId)
        val file = safeResolve(deliverable.fileName)
        if (!file.exists()) return "File not found on local storage."
        val bytes = readVerifiedBytes(deliverable)
        return when (deliverable.format.uppercase()) {
            "PDF" -> "PDF Document • ${deliverable.sizeBytes} bytes\nSHA-256: ${deliverable.sha256.take(16)}...\n\nSummary:\n${deliverable.summary}\n\nTap Export / Open to view full PDF in your device reader."
            "XLSX" -> {
                val parsed = runCatching { readXlsxWorkbook(bytes).getOrNull() }.getOrNull()
                val sheetSummary = parsed?.joinToString("\n") { sheet ->
                    val previewRows = sheet.rows.take(8).joinToString("\n") { it.joinToString(" | ") }
                    "Sheet: ${sheet.sheetName} (${sheet.rows.size} rows)\n$previewRows"
                }
                "Excel OpenXML Workbook (.xlsx) • ${deliverable.sizeBytes} bytes\nSHA-256: ${deliverable.sha256.take(16)}...\n\n" +
                    (sheetSummary ?: "Summary:\n${deliverable.summary}") +
                    "\n\nTap Export / Open to open in a spreadsheet viewer."
            }
            else -> runCatching { String(bytes, Charsets.UTF_8).take(6000) }.getOrDefault("Unable to read preview.")
        }
    }

    suspend fun getShareUri(deliverableId: String, actorId: String, companyId: String): Uri {
        val deliverable = requireAuthorizedDeliverable(deliverableId, actorId, companyId)
        val file = safeResolve(deliverable.fileName)
        readVerifiedBytes(deliverable)
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    private fun safeResolve(fileName: String): File {
        val resolved = File(baseDir, File(fileName).name).canonicalFile
        val root = baseDir.canonicalFile
        require(resolved.path.startsWith(root.path + File.separator)) { "Invalid deliverable path." }
        return resolved
    }

    private fun zipText(zip: ZipOutputStream, entry: String, content: String) {
        zip.putNextEntry(ZipEntry(entry))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun colLetter(index: Int): String {
        var i = index
        var out = ""
        while (i >= 0) {
            out = ('A' + (i % 26)) + out
            i = i / 26 - 1
        }
        return out
    }

    private fun wrapLine(text: String, maxChars: Int): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val result = mutableListOf<String>()
        var remaining = text
        while (remaining.length > maxChars) {
            val split = remaining.lastIndexOf(' ', maxChars).takeIf { it > 16 } ?: maxChars
            result.add(remaining.substring(0, split).trimEnd())
            remaining = remaining.substring(split).trimStart()
        }
        if (remaining.isNotBlank()) result.add(remaining)
        return result
    }

    private fun buildMinimalPdfBytes(title: String, lines: List<String>): ByteArray {
        fun esc(s: String) = s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
        val textOps = buildString {
            appendLine("BT /F1 14 Tf 42 790 Td (${esc(title.take(64))}) Tj ET")
            var y = 762
            lines.take(44).forEach { line ->
                appendLine("BT /F1 10 Tf 42 $y Td (${esc(line.take(96))}) Tj ET")
                y -= 15
            }
        }
        val streamBytes = textOps.toByteArray(Charsets.ISO_8859_1)
        val out = java.io.ByteArrayOutputStream()
        val offsets = mutableListOf<Int>()
        fun writeObj(id: Int, body: String) {
            offsets.add(out.size())
            out.write("$id 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1))
        }
        out.write("%PDF-1.4\n".toByteArray(Charsets.ISO_8859_1))
        writeObj(1, "<< /Type /Catalog /Pages 2 0 R >>")
        writeObj(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>")
        writeObj(3, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>")
        writeObj(4, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
        offsets.add(out.size())
        out.write("5 0 obj\n<< /Length ${streamBytes.size} >>\nstream\n".toByteArray(Charsets.ISO_8859_1))
        out.write(streamBytes)
        out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
        val xrefPos = out.size()
        out.write("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n".toByteArray(Charsets.ISO_8859_1))
        offsets.forEach { off -> out.write("%010d 00000 n \n".format(off).toByteArray(Charsets.ISO_8859_1)) }
        out.write("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xrefPos\n%%EOF\n".toByteArray(Charsets.ISO_8859_1))
        return out.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
