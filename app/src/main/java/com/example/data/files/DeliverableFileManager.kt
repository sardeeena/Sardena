package com.example.data.files

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.data.db.CompanySeeder
import com.example.data.db.DeliverableEntity
import com.example.data.db.ExecutionOrigin
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DeliverableFileManager(private val context: Context) {

    private val baseDir: File
        get() = File(context.filesDir, "deliverables").apply { if (!exists()) mkdirs() }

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
        currentVersion: Int = 1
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
                    val numeric = if (rIdx > 0) cellVal.toDoubleOrNull() else null
                    if (numeric != null) {
                        append("""<c r="$ref"><v>$numeric</v></c>""")
                    } else if (cellVal.startsWith("=")) {
                        append("""<c r="$ref"><f>${escapeXml(cellVal.drop(1))}</f></c>""")
                    } else {
                        append("""<c r="$ref" t="inlineStr"><is><t>${escapeXml(cellVal)}</t></is></c>""")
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

    fun readPreview(deliverable: DeliverableEntity): String {
        val file = safeResolve(deliverable.fileName)
        if (!file.exists()) return "File not found on local storage."
        return when (deliverable.format.uppercase()) {
            "PDF" -> "PDF Document • ${deliverable.sizeBytes} bytes\nSHA-256: ${deliverable.sha256.take(16)}...\n\nSummary:\n${deliverable.summary}\n\nTap Export / Open to view full PDF in your device reader."
            "XLSX" -> "Excel OpenXML Workbook (.xlsx) • ${deliverable.sizeBytes} bytes\nSHA-256: ${deliverable.sha256.take(16)}...\n\nSummary:\n${deliverable.summary}\n\nTap Export / Open to open in a spreadsheet viewer."
            else -> runCatching { file.readText(Charsets.UTF_8).take(6000) }.getOrDefault("Unable to read preview.")
        }
    }

    fun getShareUri(deliverable: DeliverableEntity): Uri {
        val file = safeResolve(deliverable.fileName)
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
