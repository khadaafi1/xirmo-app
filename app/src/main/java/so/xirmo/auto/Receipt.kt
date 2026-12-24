package so.xirmo.auto

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.text.format.DateFormat
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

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
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(56, 48, 56, 48)
        }
        fun text(value: String, size: Float, color: Int, bold: Boolean = false) {
            container.addView(TextView(context).apply {
                this.text = value
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, 22)
            })
        }
        val ink = Color.rgb(24, 37, 59)
        val muted = Color.rgb(95, 108, 126)
        if (shop != null) {
            if (shop.name.isNotBlank()) text(shop.name, 22f, ink, true)
            if (shop.phone.isNotBlank()) text(shop.phone, 14f, muted)
        }
        text("TRANSACTION RECEIPT", 13f, muted, true)
        text("$" + fmt(txn.amount), 30f, ink, true)
        text(status(txn), 16f, Color.rgb(27, 85, 145), true)
        text("Reference  #${txn.id}", 14f, ink)
        text("Date  ${DateFormat.format("dd MMM yyyy, HH:mm", txn.created)}", 14f, ink)
        text("Customer  ${maskNumber(txn.phone)}", 14f, ink)
        if (bundle.isNotBlank()) text("Bundle  $bundle", 14f, ink)
        text("This receipt reflects the status recorded in the app.", 12f, muted)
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
