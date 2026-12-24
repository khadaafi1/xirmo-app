package so.xirmo.auto

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ReceiptTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var prefs: Prefs

    @Before fun setup() {
        check(context.packageName.endsWith(".expirytest"))
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        prefs = Prefs(context)
        prefs.logout()
        prefs.deviceKey = ""
        prefs.token = "receipt-test-session"
    }

    @After fun cleanup() {
        prefs.logout()
        prefs.deviceKey = ""
    }

    private fun response(tenant: String, name: String, phone: String) = JSONObject()
        .put("tenantId", tenant)
        .put("shop", JSONObject().put("tenantId", tenant).put("name", name).put("phone", phone))

    private fun textViews(view: View): List<TextView> = when (view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { textViews(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun shopUpdatesAreScopedToSessionAndTenant() {
        val binding = prefs.authBinding()
        prefs.saveReceiptShop(response("T110", "Test Company", "615000111"), binding)
        assertEquals(Prefs.ReceiptShop("T110", "Test Company", "615000111"), prefs.receiptShop())
        prefs.saveReceiptShop(response("T110", "Test Company", "615000222"), binding)
        assertEquals("615000222", prefs.receiptShop()?.phone)
        prefs.saveReceiptShop(response("T110", "Test Company", ""), binding)
        assertEquals("", prefs.receiptShop()?.phone)
        prefs.saveReceiptShop(JSONObject().put("tenantId", "T110"), binding)
        assertEquals("Test Company", prefs.receiptShop()?.name)
        prefs.saveReceiptShop(JSONObject().put("tenantId", "T110").put("shop", JSONObject.NULL), binding)
        assertNull(prefs.receiptShop())
        prefs.saveReceiptShop(response("T110", "Test Company", "615000111"), binding)
        prefs.logout()
        assertNull(prefs.receiptShop())
        prefs.token = "other-test-session"
        assertNull(prefs.receiptShop())
        prefs.saveReceiptShop(response("T111", "Other test shop", "615000333"), prefs.authBinding())
        assertEquals("T111", prefs.receiptShop()?.tenantId)
        prefs.saveReceiptShop(JSONObject().put("tenantId", "T112"), prefs.authBinding())
        assertNull(prefs.receiptShop())
    }

    @Test fun mismatchedShopIsNeverShown() {
        val binding = prefs.authBinding()
        prefs.saveReceiptShop(response("T110", "Test Company", "615000111"), binding)
        val bad = response("T111", "Other", "615000333").put("tenantId", "T110")
        try {
            prefs.saveReceiptShop(bad, binding)
            fail("Mismatched tenant should be rejected")
        } catch (_: IllegalArgumentException) {
            assertNull(prefs.receiptShop())
        }
        prefs.saveReceiptShop(response("T110", "Test Company", "615000111"), binding)
        prefs.saveLicenseSnapshot(1, true, "", "", "", 72, 0, "", "T111", 1, true, binding)
        assertNull(prefs.receiptShop())
    }

    @Test fun receiptMasksNumbersAndDoesNotClaimUnconfirmedSends() {
        assertEquals("••••••111", Receipt.maskNumber("615000111"))
        assertEquals("•••", Receipt.maskNumber("898"))
        assertEquals("Not available", Receipt.maskNumber(""))
        val txn = Txn(1, "", "615000111", 0.1, null, Status.WAITING, "", "", 1, 1)
        assertTrue(Receipt.status(txn).contains("not confirmed"))
        assertEquals("Recorded as sent", Receipt.status(txn.copy(status = Status.DONE)))
        assertTrue(Receipt.status(txn.copy(status = Status.DONE, note = "haraaga xisaabtaada kuguma filna")).contains("Needs review"))
    }

    @Test fun receiptContentShowsOnlyShopNumberAndMaskedCustomer() {
        val txn = Txn(42, "hidden-txid", "615000111", 0.1, null, Status.WAITING,
            "secret note", "secret sms", 1_798_150_000_000L, 1_798_150_000_000L)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val view = Receipt.content(context, txn, Prefs.ReceiptShop("T110", "Test Company", "615000222"), "Test bundle")
            view.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            view.layout(0, 0, 1000, view.measuredHeight)
            assertTrue(view.measuredHeight > 0)
            val text = textViews(view).joinToString("\n") { it.text.toString() }
            assertTrue(text.contains("Test Company"))
            assertTrue(text.contains("615000222"))
            assertTrue(text.contains("••••••111"))
            assertTrue(text.contains("not confirmed"))
            assertTrue(text.contains("$0.10"))
            assertTrue(text.contains("Transaction date"))
            assertTrue(text.contains("Test bundle"))
            assertFalse(text.contains("615000111"))
            assertFalse(text.contains("secret"))
            assertFalse(text.contains("hidden-txid"))
            val noPhone = Receipt.content(context, txn, Prefs.ReceiptShop("T110", "Test Company", ""), "")
            assertFalse(textViews(noPhone).any { it.text.toString().contains("615000222") })
            val noShop = Receipt.content(context, txn, null, "")
            assertFalse(textViews(noShop).any { it.text.toString().contains("Test Company") || it.text.toString().contains("615000222") })
            val intent = Receipt.shareIntent(context, txn, Prefs.ReceiptShop("T110", "Test Company", "615000222"), "Test bundle")
            assertEquals(Intent.ACTION_SEND, intent.action)
            assertEquals("image/png", intent.type)
            assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            val uri = requireNotNull(intent.clipData?.getItemAt(0)?.uri)
            val image = context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
            assertNotNull(image)
            assertEquals(1000, image.width)
            assertTrue(image.height > 0)
            image.recycle()
        }
    }

    @Test fun longShopAndBundleWrapWithoutTruncation() {
        val txn = Txn(43, "", "615000111", 1.0, null, Status.DONE, "", "", 1, 1)
        val name = "A very long test shop name ".repeat(5)
        val bundle = "A very long test bundle description ".repeat(5)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val view = Receipt.content(context, txn, Prefs.ReceiptShop("T110", name, ""), bundle)
            view.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            view.layout(0, 0, 1000, view.measuredHeight)
            val fields = textViews(view)
            assertTrue(fields.any { it.text.toString() == "$1.00" })
            for (value in listOf(name, bundle)) {
                val field = fields.single { it.text.toString() == value }
                assertTrue(field.lineCount > 1)
                assertEquals(0, field.layout.getEllipsisCount(field.lineCount - 1))
                assertTrue(field.height >= field.layout.height)
            }
        }
    }
}
