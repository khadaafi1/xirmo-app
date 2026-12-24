package so.xirmo.auto

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class NavigationLayoutTest {
    @Test fun sendSectionStaysCenteredAtDifferentScreenWidths() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = ApplicationProvider.getApplicationContext<Context>()
            listOf(320, 360, 480).forEach { widthDp ->
                val bar = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(context.dp(8), 0, context.dp(8), 0)
                }
                val (_, center, _) = bar.addNavSections(context.dp(72))
                val width = context.dp(widthDp)
                bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(context.dp(72), View.MeasureSpec.EXACTLY))
                bar.layout(0, 0, bar.measuredWidth, bar.measuredHeight)
                assertTrue(abs((center.left + center.right) - width) <= 1)
            }
        }
    }
}
