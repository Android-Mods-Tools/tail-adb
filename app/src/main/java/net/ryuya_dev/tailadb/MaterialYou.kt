package net.ryuya_dev.tailadb

import android.content.Context
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.R as MaterialR
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textview.MaterialTextView

internal fun isMaterialYouSupported(): Boolean = DynamicColors.isDynamicColorAvailable()

internal fun isMaterialYouEnabled(context: Context): Boolean =
    context.getSharedPreferences("app_ui", Context.MODE_PRIVATE).getBoolean("dynamic", true)

internal fun setMaterialYouEnabled(context: Context, enabled: Boolean) {
    context.getSharedPreferences("app_ui", Context.MODE_PRIVATE).edit()
        .putBoolean("dynamic", enabled).apply()
}

internal fun AppCompatActivity.materialYouSetting(): LinearLayout {
    val supported = isMaterialYouSupported()
    val toggle = MaterialSwitch(this).apply {
        setText(R.string.material_you)
        setTextAppearance(MaterialR.style.TextAppearance_Material3_TitleMedium)
        minHeight = (48 * resources.displayMetrics.density).toInt()
        isEnabled = supported
        isChecked = supported && isMaterialYouEnabled(context)
        setOnCheckedChangeListener { _, enabled ->
            setMaterialYouEnabled(context, enabled)
            recreate()
        }
    }
    val description = MaterialTextView(this).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyMedium)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        setText(if (supported) R.string.material_you_description else R.string.material_you_unavailable)
    }
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(toggle, -1, -2)
        addView(description, -1, -2)
    }
}
