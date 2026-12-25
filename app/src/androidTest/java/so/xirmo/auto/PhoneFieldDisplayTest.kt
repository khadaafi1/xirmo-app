package so.xirmo.auto

import android.text.InputType
import android.os.Build
import android.view.View
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class PhoneFieldDisplayTest {
    @Test fun customerPhonePasteNormalizesSingleAndMultipleNumbers() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        check(context.packageName.endsWith(".expirytest"))
        check(Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        val prefs = Prefs(context)
        val oldDigits = prefs.phoneDigits
        prefs.phoneDigits = 9
        try {
            val samples = listOf("+252 61 234 5678", "0612345678", "61-234-5678",
                "\u202a+٢٥٢\u00a0٦١\u2011٢٣٤\u00a0٥٦٧٨\u202c", "+۲۵۲ ۶۱ ۲۳۴ ۵۶۷۸")
            samples.forEach { assertEquals("612345678", cleanPhone(prefs, it)) }
            assertEquals(listOf("612345678", "711234567"),
                splitPhones(prefs, "+252 61 234 5678, 071 123 4567"))
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val data = EditText(context).apply {
                    inputType = InputType.TYPE_CLASS_PHONE
                    cleanCustomerPhoneOnPaste(prefs)
                }
                samples.forEach { sample ->
                    data.text.replace(0, data.length(), sample)
                    assertEquals("612345678", data.text.toString())
                }
                assertEquals(InputType.TYPE_CLASS_PHONE, data.inputType and InputType.TYPE_MASK_CLASS)
                val pays = EditText(context).apply {
                    inputType = InputType.TYPE_CLASS_PHONE
                    cleanCustomerPhoneOnPaste(prefs, multiple = true)
                    text.replace(0, 0, "+252 61 234 5678, 071 123 4567")
                }
                assertEquals("612345678, 711234567", pays.text.toString())
                assertEquals(listOf("612345678", "711234567"), splitPhones(prefs, pays.text.toString()))
            }
        } finally {
            prefs.phoneDigits = oldDigits
        }
    }

    @Test fun pastedPhoneWrapsInANarrowFieldWithoutLosingDigits() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val field = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_PHONE
                textSize = 20f
                wrapPhoneNumber()
                text.replace(0, 0, "610123456")
            }
            val width = (64 * context.resources.displayMetrics.density).toInt()
            field.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            field.layout(0, 0, field.measuredWidth, field.measuredHeight)

            assertEquals("610123456", field.text.toString())
            assertTrue(field.layout.lineCount > 1)
            assertEquals(field.length(), field.layout.getLineEnd(field.layout.lineCount - 1))
            assertEquals(InputType.TYPE_CLASS_PHONE, field.inputType and InputType.TYPE_MASK_CLASS)
        }
    }
}
