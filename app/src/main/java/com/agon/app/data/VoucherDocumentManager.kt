package com.agon.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID

/**
 * بيانات مستند سند المياه المعتمد — خالصة وقابلة للاختبار والتحقق قبل الطباعة أو التصدير.
 */
data class VoucherDocumentData(
    val orgName: String,
    val wellName: String,
    val wellCode: String,
    val voucherNumber: String,
    val beneficiaryName: String,
    val issuedAtText: String,
    val saleMethodLabel: String,
    val quantityDetails: String,
    val pricingFormula: String,
    val totalFormatted: String,
    val paidFormatted: String,
    val remainingFormatted: String,
    val approvalStatusLabel: String,
    val treasurerName: String,
    val verificationPayload: String,
    val paperSize: PaperSize = PaperSize.A4,
    val thermalMode: Boolean = false
) {
    companion object {
        fun from(
            state: AppState,
            voucher: Voucher,
            paperSize: PaperSize = state.settings.preferredPaperSize,
            thermalMode: Boolean = state.settings.thermalPrintEnabled
        ): VoucherDocumentData {
            val well = state.wells.firstOrNull { it.id == voucher.wellId }
            val org = state.organizations.firstOrNull { it.id == (well?.orgId ?: voucher.orgId) }
            val unitPrice = if (voucher.priceSnapshot > 0L) voucher.priceSnapshot else (well?.pricePerUnit ?: 0L)
            val formula = "${voucher.requestedQty} ${voucher.unit} × ${moneyWithCurrency(unitPrice, voucher.currency)}" +
                if (voucher.discount > 0L) " - خصم ${moneyWithCurrency(voucher.discount, voucher.currency)}" else ""
            val qtyText = "${voucher.requestedQty} ${voucher.unit} · طريقة البيع: ${voucher.saleMethod.label()} · الطاقة: ${voucher.energy.label()}"
            val payload = "WATER_VOUCHER|${voucher.number}|${well?.code ?: voucher.wellCode}|${formatMoney(voucher.amount)}|${voucher.status.name}|${voucher.createdAt}"
            return VoucherDocumentData(
                orgName = org?.name?.ifBlank { "منظومة إدارة المياه" } ?: "منظومة إدارة المياه",
                wellName = well?.name ?: voucher.wellName.ifBlank { "البئر" },
                wellCode = well?.code ?: voucher.wellCode,
                voucherNumber = voucher.number,
                beneficiaryName = voucher.beneficiaryName,
                issuedAtText = formatTime(voucher.createdAt),
                saleMethodLabel = voucher.saleMethod.label(),
                quantityDetails = qtyText,
                pricingFormula = formula,
                totalFormatted = moneyWithCurrency(voucher.amount, voucher.currency),
                paidFormatted = moneyWithCurrency(voucher.paidAmount, voucher.currency),
                remainingFormatted = moneyWithCurrency(voucher.remaining, voucher.currency),
                approvalStatusLabel = voucher.status.label(),
                treasurerName = voucher.approverName.ifBlank { voucher.approvedBy }.ifBlank { voucher.createdByName },
                verificationPayload = payload,
                paperSize = paperSize,
                thermalMode = thermalMode || paperSize != PaperSize.A4
            )
        }
    }
}

data class BtPrinterDevice(
    val name: String,
    val address: String,
    val compatible: Boolean,
    val compatibilityReason: String
)

object VoucherDocumentManager {

    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    /** رسم المستند بتخطيط عربي RTL واضح ومنظم دون قصّ أي جدول أو رقم. */
    fun drawVoucher(canvas: Canvas, width: Int, data: VoucherDocumentData): Int {
        val compact = width <= 580
        val pad = if (compact) 20f else 36f
        val contentWidth = width - pad * 2

        val bgPaint = Paint().apply { color = Color.WHITE; style = Paint.Style.FILL }
        canvas.drawRect(0f, 0f, width.toFloat(), 2400f, bgPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0B5E73")
            style = Paint.Style.STROKE
            strokeWidth = if (compact) 2f else 3f
        }
        val headerBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#EEF7F9")
            style = Paint.Style.FILL
        }
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F766E")
            style = Paint.Style.FILL
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            strokeWidth = 1.5f
        }
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0B4352")
            textSize = if (compact) 22f else 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#334155")
            textSize = if (compact) 15f else 20f
        }
        val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#475569")
            textSize = if (compact) 15f else 19f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val valuePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = if (compact) 16f else 20f
        }
        val totalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0B5E73")
            textSize = if (compact) 20f else 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val badgeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = if (compact) 15f else 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        fun drawRtlText(text: String, xRight: Float, yTop: Float, maxW: Float, paint: TextPaint, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL): Float {
            val safeW = maxW.toInt().coerceAtLeast(40)
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, safeW)
                .setAlignment(align)
                .setTextDirection(android.text.TextDirectionHeuristics.RTL)
                .setLineSpacing(2f, 1.05f)
                .build()
            canvas.save()
            canvas.translate(xRight - safeW, yTop)
            layout.draw(canvas)
            canvas.restore()
            return layout.height.toFloat()
        }

        var y = pad

        // ترويسة المؤسسة والشعار المرسوم
        val headerTop = y
        val logoSize = if (compact) 46f else 64f
        val headerHeightEstimate = if (compact) 128f else 148f
        canvas.drawRoundRect(RectF(pad, headerTop, width - pad, headerTop + headerHeightEstimate), 14f, 14f, headerBg)

        // شعار مائي مرسوم (قطرة ماء داخل دائرة)
        val logoCx = width - pad - 18f - logoSize / 2f
        val logoCy = headerTop + headerHeightEstimate / 2f
        val logoBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B5E73") }
        canvas.drawCircle(logoCx, logoCy, logoSize / 2f, logoBg)
        val dropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val r = logoSize * 0.28f
        val drop = Path().apply {
            moveTo(logoCx, logoCy - r * 1.15f)
            cubicTo(logoCx + r * 0.9f, logoCy - r * 0.1f, logoCx + r * 0.95f, logoCy + r * 0.95f, logoCx, logoCy + r)
            cubicTo(logoCx - r * 0.95f, logoCy + r * 0.95f, logoCx - r * 0.9f, logoCy - r * 0.1f, logoCx, logoCy - r * 1.15f)
            close()
        }
        canvas.drawPath(drop, dropPaint)

        val textRight = width - pad - logoSize - 32f
        val textMaxW = contentWidth - logoSize - 44f
        var hy = headerTop + 14f
        hy += drawRtlText(data.orgName, textRight, hy, textMaxW, titlePaint) + 4f
        hy += drawRtlText("البئر: ${data.wellName} (${data.wellCode})", textRight, hy, textMaxW, subtitlePaint) + 4f
        hy += drawRtlText("سند بيع مياه · رقم ${data.voucherNumber}", textRight, hy, textMaxW, subtitlePaint)

        // شارة الاعتماد
        val badgeW = if (compact) 110f else 140f
        val badgeH = if (compact) 30f else 34f
        val badgeLeft = pad + 14f
        val badgeTop = headerTop + 14f
        canvas.drawRoundRect(RectF(badgeLeft, badgeTop, badgeLeft + badgeW, badgeTop + badgeH), 16f, 16f, badgePaint)
        drawRtlText(data.approvalStatusLabel, badgeLeft + badgeW - 8f, badgeTop + 6f, badgeW - 16f, badgeTextPaint, Layout.Alignment.ALIGN_CENTER)

        y = maxOf(headerTop + headerHeightEstimate, hy + 12f) + 16f

        // جدول التفاصيل الرئيسي (RTL: العمود الأيمن التسمية، العمود الأيسر القيمة)
        val labelColW = (contentWidth * 0.36f)
        val valColW = contentWidth - labelColW - 20f
        val rows = listOf(
            "رقم السند التسلسلي" to data.voucherNumber,
            "اسم المستفيد" to data.beneficiaryName,
            "تاريخ ووقت الإصدار" to data.issuedAtText,
            "طريقة البيع والكمية" to data.quantityDetails,
            "التسعير وطريقة الحساب" to data.pricingFormula,
            "المقبوض فعلياً" to data.paidFormatted,
            "المتبقي المستحق" to data.remainingFormatted,
            "أمين الصندوق المعتمد" to data.treasurerName,
            "حالة السند" to data.approvalStatusLabel
        )

        val tableTop = y
        rows.forEachIndexed { index, (label, value) ->
            val h1 = drawRtlText(label, width - pad - 10f, y + 8f, labelColW - 16f, labelPaint)
            val h2 = drawRtlText(value, pad + valColW, y + 8f, valColW - 8f, valuePaint)
            val rowH = maxOf(h1, h2) + 16f
            y += rowH
            if (index < rows.lastIndex) {
                canvas.drawLine(pad + 6f, y, width - pad - 6f, y, dividerPaint)
            }
        }
        canvas.drawRoundRect(RectF(pad, tableTop, width - pad, y), 10f, 10f, borderPaint)
        y += 14f

        // صندوق الإجمالي النهائي
        val totalBoxH = if (compact) 54f else 64f
        canvas.drawRoundRect(RectF(pad, y, width - pad, y + totalBoxH), 12f, 12f, headerBg)
        canvas.drawRoundRect(RectF(pad, y, width - pad, y + totalBoxH), 12f, 12f, borderPaint)
        drawRtlText("الإجمالي النهائي", width - pad - 14f, y + 15f, contentWidth * 0.45f, totalPaint)
        drawRtlText(data.totalFormatted, pad + contentWidth * 0.50f, y + 15f, contentWidth * 0.46f, totalPaint, Layout.Alignment.ALIGN_OPPOSITE)
        y += totalBoxH + 18f

        // رمز QR للتحقق
        val qrSizePx = if (compact) 140 else 170
        val qrBmp = QrMatrix.encode(data.verificationPayload).toBitmap(qrSizePx, 2)
        val qrX = pad + 10f
        canvas.drawBitmap(qrBmp, qrX, y, null)
        val noteRight = width - pad - 10f
        val noteMaxW = (contentWidth - qrBmp.width - 28f).coerceAtLeast(120f)
        var qy = y + 8f
        qy += drawRtlText("رمز التحقق من السند", noteRight, qy, noteMaxW, labelPaint) + 4f
        qy += drawRtlText("يمكن مسح رمز QR للتحقق من رقم السند والمبلغ والبئر وحالة الاعتماد.", noteRight, qy, noteMaxW, subtitlePaint) + 6f
        qy += drawRtlText("ملاحظة: اعتماد سند المياه لا يعني استلام المبلغ إلا بموجب سند قبض مستقل.", noteRight, qy, noteMaxW, subtitlePaint)

        val finalHeight = (maxOf(y + qrBmp.height, qy) + pad).toInt()
        return finalHeight
    }

    /** توليد ملف PDF احترافي جاهز للمشاركة والحفظ والطباعة. */
    fun createVoucherPdf(context: Context, data: VoucherDocumentData): File {
        val pageWidth = when (data.paperSize) {
            PaperSize.A4 -> 595
            PaperSize.THERMAL_80MM -> 440
            PaperSize.THERMAL_58MM -> 360
        }
        // قياس الارتفاع الفعلي على لوحة مؤقتة ثم رسم صفحة PdfDocument بالحجم الدقيق
        val measureBmp = Bitmap.createBitmap(pageWidth, 2400, Bitmap.Config.ARGB_8888)
        val neededHeight = drawVoucher(Canvas(measureBmp), pageWidth, data).coerceAtLeast(520)
        measureBmp.recycle()

        val pageHeight = if (data.paperSize == PaperSize.A4) maxOf(842, neededHeight) else neededHeight
        val doc = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create()
        val page = doc.startPage(pageInfo)
        drawVoucher(page.canvas, pageWidth, data)
        doc.finishPage(page)

        val dir = File(context.cacheDir, "vouchers").apply { mkdirs() }
        val safeNo = data.voucherNumber.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(dir, "voucher_$safeNo.pdf")
        FileOutputStream(file).use { out -> doc.writeTo(out) }
        doc.close()
        return file
    }

    /** توليد صورة PNG واضحة عالية الدقة للمستند (للمشاركة والمعاينة). */
    fun createVoucherImageFile(context: Context, data: VoucherDocumentData, widthPx: Int = 900): File {
        val measureBmp = Bitmap.createBitmap(widthPx, 2400, Bitmap.Config.ARGB_8888)
        val height = drawVoucher(Canvas(measureBmp), widthPx, data).coerceAtLeast(600)
        val finalBmp = Bitmap.createBitmap(measureBmp, 0, 0, widthPx, height)
        measureBmp.recycle()

        val dir = File(context.cacheDir, "vouchers").apply { mkdirs() }
        val safeNo = data.voucherNumber.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(dir, "voucher_$safeNo.png")
        FileOutputStream(file).use { out -> finalBmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        finalBmp.recycle()
        return file
    }

    fun renderPreviewBitmap(data: VoucherDocumentData, widthPx: Int = 720): Bitmap {
        val measureBmp = Bitmap.createBitmap(widthPx, 2400, Bitmap.Config.ARGB_8888)
        val height = drawVoucher(Canvas(measureBmp), widthPx, data).coerceAtLeast(520)
        val cropped = Bitmap.createBitmap(measureBmp, 0, 0, widthPx, height)
        measureBmp.recycle()
        return cropped
    }

    /** حفظ PDF على الجهاز باستخدام MediaStore.Downloads (دون طلب صلاحية تخزين شاملة). */
    fun savePdfToDevice(context: Context, pdfFile: File, displayName: String): Result<String> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MajdWater")
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("تعذّر إنشاء ملف في مجلد التنزيلات")
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(pdfFile).use { input -> input.copyTo(out) }
            } ?: error("تعذّر فتح مسار الحفظ")
            "التنزيلات/MajdWater/$displayName"
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            val dest = File(dir, displayName)
            pdfFile.copyTo(dest, overwrite = true)
            dest.absolutePath
        }
    }

    fun shareFile(context: Context, file: File, mimeType: String, title: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    /** الطباعة عبر خدمة الطباعة الرسمية في أندرويد (PrintManager). */
    fun printViaAndroid(context: Context, data: VoucherDocumentData): Result<Unit> = runCatching {
        val pm = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            ?: error("خدمة الطباعة غير متوفرة على هذا الجهاز")
        val pdfFile = createVoucherPdf(context, data)
        val jobName = "سند_مياه_${data.voucherNumber}"
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes?,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback?,
                extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback?.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder("voucher_${data.voucherNumber}.pdf")
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(1)
                    .build()
                callback?.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pages: Array<out PageRange>?,
                destination: ParcelFileDescriptor?,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback?
            ) {
                try {
                    FileInputStream(pdfFile).use { input ->
                        FileOutputStream(destination?.fileDescriptor).use { out ->
                            input.copyTo(out)
                        }
                    }
                    callback?.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback?.onWriteFailed(e.message)
                }
            }
        }
        val attrsBuilder = PrintAttributes.Builder()
        when (data.paperSize) {
            PaperSize.A4 -> attrsBuilder.setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            PaperSize.THERMAL_80MM -> attrsBuilder.setMediaSize(
                PrintAttributes.MediaSize("THERMAL_80", "Thermal 80mm", 3150, 8000)
            )
            PaperSize.THERMAL_58MM -> attrsBuilder.setMediaSize(
                PrintAttributes.MediaSize("THERMAL_58", "Thermal 58mm", 2280, 7000)
            )
        }
        pm.print(jobName, adapter, attrsBuilder.build())
    }

    fun hasBluetoothPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else true
    }

    @SuppressLint("MissingPermission")
    fun listPairedPrinters(context: Context): Result<List<BtPrinterDevice>> = runCatching {
        if (!hasBluetoothPermission(context)) error("صلاحية Bluetooth غير ممنوحة")
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            ?: error("البلوتوث غير مدعوم على هذا الجهاز")
        val adapter: BluetoothAdapter = bm.adapter ?: error("محوّل البلوتوث غير متوفر")
        if (!adapter.isEnabled) error("البلوتوث متوقف — يرجى تشغيله أولاً")

        val devices = adapter.bondedDevices.orEmpty()
        devices.map { dev ->
            val isImaging = dev.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.IMAGING
            val hasSpp = dev.uuids?.any { it.uuid == SPP_UUID } == true
            val compatible = isImaging || hasSpp
            val reason = when {
                isImaging && hasSpp -> "متوافقة (طابعة حرارية / SPP)"
                isImaging -> "متوافقة (جهاز طباعة)"
                hasSpp -> "متوافقة جزئياً (منفذ تسلسلي SPP — يلزم اختبار التوافق)"
                else -> "غير متوافقة للطباعة (جهاز غير مخصص للطباعة)"
            }
            BtPrinterDevice(
                name = dev.name ?: dev.address,
                address = dev.address,
                compatible = compatible,
                compatibilityReason = reason
            )
        }.sortedByDescending { it.compatible }
    }

    @SuppressLint("MissingPermission")
    suspend fun printViaBluetooth(
        context: Context,
        deviceAddress: String,
        data: VoucherDocumentData
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (!hasBluetoothPermission(context)) error("صلاحية Bluetooth غير ممنوحة")
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                ?: error("البلوتوث غير متوفر")
            val adapter = bm.adapter ?: error("محوّل البلوتوث غير متوفر")
            if (!adapter.isEnabled) error("البلوتوث متوقف")
            val device: BluetoothDevice = adapter.bondedDevices.firstOrNull { it.address == deviceAddress }
                ?: error("الطابعة غير مقترنة — يرجى إقرانها من إعدادات البلوتوث")

            val isImaging = device.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.IMAGING
            val hasSpp = device.uuids?.any { it.uuid == SPP_UUID } == true
            if (!isImaging && !hasSpp) {
                error("هذا الجهاز (${device.name ?: device.address}) لا يدعم بروتوكول الطباعة SPP/ESC-POS")
            }

            // تحويل السند إلى صورة نقطية حرارية متوافقة مع ESC/POS (GS v 0)
            val widthPx = if (data.paperSize == PaperSize.THERMAL_58MM) 384 else 576
            val bmp = renderPreviewBitmap(data.copy(thermalMode = true), widthPx)
            val escPosBytes = buildEscPosRaster(bmp)
            bmp.recycle()

            adapter.cancelDiscovery()
            device.createRfcommSocketToServiceRecord(SPP_UUID).use { socket ->
                socket.connect()
                val out = socket.outputStream
                out.write(escPosBytes)
                out.flush()
            }
            "تمت الطباعة على ${device.name ?: device.address}"
        }
    }

    /** بناء حزمة ESC/POS (GS v 0) لطباعة المستند العربي مع QR بوضوح دون تشوه الترميز. */
    fun buildEscPosRaster(bitmap: Bitmap): ByteArray {
        val width = bitmap.width
        val height = bitmap.height
        val widthBytes = (width + 7) / 8
        val out = ByteArrayOutputStream()
        // ESC @ (Reset)
        out.write(byteArrayOf(0x1B, 0x40))
        // GS v 0 m xL xH yL yH
        out.write(byteArrayOf(
            0x1D, 0x76, 0x30, 0x00,
            (widthBytes and 0xFF).toByte(), ((widthBytes shr 8) and 0xFF).toByte(),
            (height and 0xFF).toByte(), ((height shr 8) and 0xFF).toByte()
        ))
        val row = ByteArray(widthBytes)
        for (y in 0 until height) {
            row.fill(0)
            for (x in 0 until width) {
                val px = bitmap.getPixel(x, y)
                val lum = (Color.red(px) * 299 + Color.green(px) * 587 + Color.blue(px) * 114) / 1000
                if (lum < 150) {
                    val byteIdx = x / 8
                    val bitMask = 1 shl (7 - (x % 8))
                    row[byteIdx] = (row[byteIdx].toInt() or bitMask).toByte()
                }
            }
            out.write(row)
        }
        // Feed & partial cut
        out.write(byteArrayOf(0x1B, 0x64, 0x04, 0x1D, 0x56, 0x01))
        return out.toByteArray()
    }
}
