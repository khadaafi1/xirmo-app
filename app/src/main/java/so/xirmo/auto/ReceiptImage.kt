package so.xirmo.auto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

object ReceiptImage {
    enum class Kind { PAYMENT, WALLET_DEPOSIT, WALLET_RENEWAL }
    private const val WIDTH = 1080
    private const val HEIGHT = 1520
    private val NAVY = 0xFF102B52.toInt()
    private val BLUE = 0xFF1768B2.toInt()
    private val GREEN = 0xFF13966D.toInt()
    private val MUTED = 0xFF68778D.toInt()

    fun save(context: Context, txn: Txn, customer: String, phone: String, bundle: String, date: String,
             company: String, contact: String, kind: Kind = Kind.PAYMENT): File {
        val directory = File(context.cacheDir, "receipts")
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Could not create receipt cache")
        val file = File(directory, "receipt-${txn.id}-${System.currentTimeMillis()}.png")
        val prefs = Prefs(context)
        val logo = ReceiptBranding.owner(prefs)?.let { ReceiptBranding.load(context, it) }
        val bitmap = try { render(txn, customer, phone, bundle, date, company, contact, prefs.brandColor, logo, kind) }
            finally { logo?.recycle() }
        try {
            FileOutputStream(file).use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) throw IOException("Could not encode receipt")
            }
        } finally {
            bitmap.recycle()
        }
        return file
    }

    private fun render(txn: Txn, customer: String, phone: String, bundle: String, date: String,
                       company: String, contact: String, brandColor: String, logo: Bitmap?, kind: Kind): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFFF1F5FA.toInt())

        val background = paint()
        val brand = brandColor.takeIf { Regex("^#[0-9A-Fa-f]{6}$").matches(it) }?.let(Color::parseColor) ?: BLUE
        var darkBrand = brand
        while (androidx.core.graphics.ColorUtils.calculateContrast(Color.WHITE, darkBrand) < 4.5)
            darkBrand = androidx.core.graphics.ColorUtils.blendARGB(darkBrand, Color.BLACK, 0.1f)
        background.shader = LinearGradient(0f, 0f, WIDTH.toFloat(), 430f, NAVY, darkBrand, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), 430f, background)
        background.shader = null
        if (logo != null) {
            val box = RectF(65f, 45f, 205f, 185f)
            canvas.drawRoundRect(box, 24f, 24f, paint(Color.WHITE))
            val scale = minOf(120f / logo.width, 120f / logo.height)
            val w = logo.width * scale; val h = logo.height * scale
            canvas.drawBitmap(logo, null, RectF(135f - w / 2, 115f - h / 2, 135f + w / 2, 115f + h / 2), paint())
        }
        val left = if (logo == null) 100 else 230
        val width = if (logo == null) 880 else 780
        wrappedHeader(canvas, company, 24f, 84, left, width, paint(38f, Color.WHITE, bold = true))
        wrappedHeader(canvas, contact, 112f, 66, left, width, paint(23f, 0xFFD6E5F5.toInt()))
        centered(canvas, "PAYMENT RECEIPT", 216f, paint(20f, 0xFFD6E5F5.toInt(), bold = true))

        canvas.drawRoundRect(RectF(48f, 250f, 1032f, 1420f), 44f, 44f, paint(Color.WHITE))
        canvas.drawCircle(540f, 390f, 48f, paint(GREEN))
        val check = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 12f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(Path().apply {
            moveTo(515f, 390f); lineTo(534f, 409f); lineTo(568f, 370f)
        }, check)

        val title = when (kind) {
            Kind.PAYMENT -> "Payment successful"
            Kind.WALLET_DEPOSIT -> "Wallet deposit confirmed"
            Kind.WALLET_RENEWAL -> "Wallet renewal confirmed"
        }
        centered(canvas, title, 500f, paint(34f, NAVY, bold = true))
        centered(canvas, "$" + fmt(txn.amount), 610f, paint(72f, NAVY, bold = true))
        centered(canvas, if (kind == Kind.WALLET_RENEWAL) "RECEIPT AMOUNT" else "AMOUNT PAID",
            660f, paint(19f, MUTED, bold = true))

        canvas.drawLine(104f, 720f, 976f, 720f, paint(0xFFDCE4EF.toInt(), 2f))
        val rows = listOf(
            "CUSTOMER" to customer,
            "MOBILE NUMBER" to phone,
            "DATA BUNDLE" to bundle,
            "STATUS" to if (kind == Kind.WALLET_DEPOSIT) "DEPOSIT  •  CONFIRMED" else "SENT  •  CONFIRMED",
            "DATE & TIME" to date,
            "REFERENCE" to txn.txid.ifBlank { "#${txn.id}" }
        )
        rows.forEachIndexed { index, (label, value) ->
            val top = 790f + index * 92f
            canvas.drawText(label, 104f, top, paint(18f, MUTED, bold = true))
            val valuePaint = paint(24f, if (label == "STATUS") GREEN else NAVY, bold = true).apply { textAlign = Paint.Align.RIGHT }
            canvas.drawText(fit(value, valuePaint, 520f), 976f, top + 36f, valuePaint)
        }
        val footer = paint(18f, MUTED)
        centered(canvas, fit("Thank you for choosing $company", footer, 960f), 1480f, footer)
        return bitmap
    }

    private fun paint(color: Int = Color.BLACK, strokeWidth: Float = 0f) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; this.strokeWidth = strokeWidth }

    private fun paint(size: Float, color: Int, bold: Boolean = false) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
        }

    private fun centered(canvas: Canvas, text: String, y: Float, paint: Paint) {
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(text, WIDTH / 2f, y, paint)
    }

    private fun wrappedHeader(canvas: Canvas, text: String, top: Float, height: Int, left: Int, width: Int, paint: Paint) {
        val textPaint = TextPaint(paint)
        var layout: StaticLayout
        while (true) {
            layout = StaticLayout.Builder.obtain(text, 0, text.length, textPaint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build()
            if (layout.lineCount <= 2 && layout.height <= height) break
            require(textPaint.textSize > 1f) { "Receipt header is too long to display" }
            textPaint.textSize -= 1f
        }
        canvas.save()
        canvas.translate(left.toFloat(), top + (height - layout.height).coerceAtLeast(0) / 2f)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun fit(value: String, paint: Paint, width: Float): String {
        var result = value
        if (paint.measureText(result) <= width) return result
        while (result.isNotEmpty() && paint.measureText(result.trimEnd() + "…") > width) result = result.dropLast(1)
        return if (result == value) result else result.trimEnd() + "…"
    }
}
