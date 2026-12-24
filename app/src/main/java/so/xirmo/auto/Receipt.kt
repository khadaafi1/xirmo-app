package so.xirmo.auto

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.util.Locale

internal object Receipt {
    internal fun maskNumber(number: String): String {
        val digits = number.filter { it.isDigit() }
        if (digits.isEmpty()) return "Not available"
        val visible = if (digits.length > 3) 3 else 0
        return "•".repeat(digits.length - visible) + digits.takeLast(visible)
    }

    internal fun status(t: Txn): String = when {
        t.status == Status.DONE && UssdErrors.lowBalance(t.note) != null -> "Needs review — previous reply reported low balance"
        t.status == Status.DONE -> "Recorded as sent"
        t.status == Status.WAITING -> "Waiting — not confirmed"
        t.status == Status.QUEUED -> "Queued — not confirmed"
        t.status == Status.PROCESSING || t.status == Status.SENDING -> "In progress — not confirmed"
        t.status == Status.FORWARD -> "Forwarded — not confirmed"
        t.status == Status.REJECTED -> "Rejected"
        t.status == Status.REFUND_QUEUED || t.status == Status.REFUNDING -> "Refund in progress — not confirmed"
        t.status == Status.REFUNDED -> "Recorded as refunded"
        else -> "Unknown — check transaction"
    }

    internal fun content(context: Context, txn: Txn, shop: Prefs.ReceiptShop?, bundle: String): LinearLayout {
        val ink = Color.rgb(27, 35, 48)
        val muted = Color.rgb(108, 120, 136)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(40, 60, 40, 52)
        }
        fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
            TextView(context).apply {
                this.text = value
                setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
                setTextColor(color)
                if (bold) setTypeface(typeface, Typeface.BOLD)
            }
        if (shop != null) {
            if (shop.name.isNotBlank()) {
                val initials = shop.name.trim().split(Regex("\\s+")).take(2)
                    .joinToString("") { String(Character.toChars(it.codePointAt(0))).uppercase(Locale.ROOT) }
                container.addView(text(initials, 44f, Color.rgb(13, 110, 82), true).apply {
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.rgb(226, 245, 236))
                    }
                }, LinearLayout.LayoutParams(132, 132).apply { bottomMargin = 24 })
                container.addView(text(shop.name, 31f, ink, true).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = 8 })
            }
            if (shop.phone.isNotBlank()) {
                container.addView(text(shop.phone, 26f, muted).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = 8 })
            }
        }
        container.addView(text(status(txn), 34f, ink, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = 42; bottomMargin = 14 })
        container.addView(text("$" + String.format(Locale.US, "%.2f", txn.amount), 68f, ink, true).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = 44 })

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.rgb(243, 244, 246))
                cornerRadius = 24f
            }
            setPadding(30, 12, 30, 12)
        }
        container.addView(card, LinearLayout.LayoutParams(MATCH, WRAP))
        fun row(label: String, value: String) {
            val line = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(0, 22, 0, 22)
            }
            card.addView(line, LinearLayout.LayoutParams(MATCH, WRAP))
            line.addView(text(label, 29f, muted), LinearLayout.LayoutParams(0, WRAP, 4f))
            line.addView(text(value, 29f, ink).apply { gravity = Gravity.END },
                LinearLayout.LayoutParams(0, WRAP, 6f))
        }
        row("Transaction date", DateFormat.format("dd MMM yyyy, HH:mm", txn.created).toString())
        row("Customer", maskNumber(txn.phone))
        if (bundle.isNotBlank()) row("Bundle", bundle)
        row("Reference", "#${txn.id}")
        container.addView(text("This receipt reflects the status recorded in the app.", 23f, muted).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = 32 })
        return container
    }

    internal fun shareIntent(context: Context, txn: Txn, shop: Prefs.ReceiptShop?, bundle: String): Intent {
        val container = content(context, txn, shop, bundle)
        val width = 1000
        container.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        container.layout(0, 0, width, container.measuredHeight)
        val bitmap = Bitmap.createBitmap(width, container.measuredHeight, Bitmap.Config.ARGB_8888)
        try {
            container.draw(Canvas(bitmap))
            val directory = File(context.cacheDir, "receipts")
            check(directory.isDirectory || directory.mkdirs()) { "Could not create receipt folder" }
            val file = File.createTempFile("receipt-", ".png", directory)
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "Could not save receipt" } }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            return Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("Receipt", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } finally {
            bitmap.recycle()
        }
    }

    fun share(activity: MainActivity, txnId: Long) {
        val txn = Db.get(activity).txn(txnId)
        if (txn == null) {
            Toast.makeText(activity, "Transaction not found", Toast.LENGTH_LONG).show()
            return
        }
        val shop = Prefs(activity).receiptShop()
        val bundle = txn.bundleId?.let { Db.get(activity).bundle(it)?.name }.orEmpty()
        try {
            activity.startActivity(Intent.createChooser(shareIntent(activity, txn, shop, bundle), "Share receipt"))
        } catch (e: IOException) {
            Toast.makeText(activity, "Could not create receipt: ${e.message}", Toast.LENGTH_LONG).show()
        } catch (e: IllegalStateException) {
            Toast.makeText(activity, "Could not create receipt: ${e.message}", Toast.LENGTH_LONG).show()
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(activity, "No app available to share the receipt", Toast.LENGTH_LONG).show()
        }
    }
}
