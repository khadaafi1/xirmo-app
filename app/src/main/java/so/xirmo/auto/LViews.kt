package so.xirmo.auto

import android.content.Context
import android.util.AttributeSet
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.appcompat.widget.AppCompatRadioButton
import com.google.android.material.button.MaterialButton
import com.google.android.material.textview.MaterialTextView
import com.google.android.material.theme.MaterialComponentsViewInflater

/** TextView/Button-ka XML-ka (dialogs, Material) → qoraalka si toos ah ayaa loo tarjumaa (English). */
class LTextView(ctx: Context, attrs: AttributeSet?) : MaterialTextView(ctx, attrs) {
    override fun setText(text: CharSequence?, type: TextView.BufferType?) = super.setText(I18n.t(text), type)
}

class LButton(ctx: Context, attrs: AttributeSet?) : MaterialButton(ctx, attrs) {
    override fun setText(text: CharSequence?, type: TextView.BufferType?) = super.setText(I18n.t(text), type)
}

/** Theme: viewInflaterClass → dhammaan dialogs-ka (MaterialAlertDialogBuilder) way tarjumayaan. */
class XViewInflater : MaterialComponentsViewInflater() {
    override fun createTextView(context: Context, attrs: AttributeSet?): androidx.appcompat.widget.AppCompatTextView =
        LTextView(context, attrs)

    override fun createButton(context: Context, attrs: AttributeSet): AppCompatButton = LButton(context, attrs)
}
