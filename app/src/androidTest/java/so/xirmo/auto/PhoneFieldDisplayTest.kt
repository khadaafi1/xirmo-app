package so.xirmo.auto

import android.text.InputType
import android.view.View
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class PhoneFieldDisplayTest {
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
