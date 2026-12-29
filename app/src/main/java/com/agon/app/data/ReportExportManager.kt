package com.agon.app.data

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

object ReportExportManager {
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val LEFT = 42f
    private const val RIGHT = 553f
    private const val TOP = 54f
    private const val BOTTOM = 790f

    fun createPdf(context: Context, title: String, lines: List<String>): File {
        val document = PdfDocument()
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(15, 71, 87)
            textSize = 21f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            textSize = 11.5f
        }
        val divider = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.LTGRAY
            strokeWidth = 1f
        }
        val allLines = listOf(title, "منظومة إدارة المياه", "") + lines
        var pageNumber = 1
        var page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
        var canvas: Canvas = page.canvas
        var y = TOP
        fun startNextPage() {
            document.finishPage(page)
            pageNumber += 1
            page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
            canvas = page.canvas
            y = TOP
            canvas.drawText("منظومة إدارة المياه · $title", LEFT, 30f, bodyPaint)
            canvas.drawLine(LEFT, 40f, RIGHT, 40f, divider)
        }
        allLines.forEachIndexed { index, raw ->
            val paint = if (index == 0) titlePaint else bodyPaint
            val safe = raw.ifBlank { " " }
            val layout = StaticLayout.Builder.obtain(safe, 0, safe.length, paint, (RIGHT - LEFT).toInt())
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection(android.text.TextDirectionHeuristics.RTL)
                .setLineSpacing(2f, 1.08f)
                .build()
            val height = layout.height.toFloat() + if (index == 0) 18f else 8f
            if (y + height > BOTTOM) startNextPage()
            canvas.save()
            canvas.translate(LEFT, y)
            layout.draw(canvas)
            canvas.restore()
            y += height
            if (index == 0) canvas.drawLine(LEFT, y - 8f, RIGHT, y - 8f, divider)
        }
        document.finishPage(page)
        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val safeTitle = title.replace(Regex("[^A-Za-z0-9_-]"), "_").take(45).ifBlank { "report" }
        val file = File(dir, "${safeTitle}_${System.currentTimeMillis()}.pdf")
        FileOutputStream(file).use { document.writeTo(it) }
        document.close()
        return file
    }

    fun createCsv(context: Context, title: String, lines: List<String>): File {
        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val safeTitle = title.replace(Regex("[^A-Za-z0-9_-]"), "_").take(45).ifBlank { "report" }
        val file = File(dir, "${safeTitle}_${System.currentTimeMillis()}.csv")
        FileOutputStream(file).bufferedWriter(Charsets.UTF_8).use { out ->
            out.write("\uFEFF")
            out.write("التفاصيل\r\n")
            lines.forEach { line ->
                out.write("\"")
                out.write(line.replace("\"", "\"\""))
                out.write("\"\r\n")
            }
        }
        return file
    }

    fun printPdf(context: Context, title: String, pdfFile: File) {
        val manager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            ?: error("خدمة الطباعة غير متوفرة على الجهاز")
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?, newAttributes: PrintAttributes?,
                cancellationSignal: CancellationSignal?, callback: LayoutResultCallback?, extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback?.onLayoutCancelled()
                    return
                }
                callback?.onLayoutFinished(
                    PrintDocumentInfo.Builder("$title.pdf")
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                        .build(), true
                )
            }

            override fun onWrite(
                pages: Array<out PageRange>?, destination: ParcelFileDescriptor?,
                cancellationSignal: CancellationSignal?, callback: WriteResultCallback?
            ) {
                runCatching {
                    FileInputStream(pdfFile).use { input ->
                        FileOutputStream(destination?.fileDescriptor).use { output -> input.copyTo(output) }
                    }
                }.onSuccess { callback?.onWriteFinished(arrayOf(PageRange.ALL_PAGES)) }
                    .onFailure { callback?.onWriteFailed(it.message) }
            }
        }
        manager.print(title, adapter, PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .setColorMode(PrintAttributes.COLOR_MODE_COLOR).build())
    }
}
