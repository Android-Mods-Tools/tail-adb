package net.ryuya_dev.tailadb

import android.os.Bundle
import android.view.View
import android.view.View.OnClickListener
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.OnApplyWindowInsetsListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.DynamicColors
import com.google.android.material.textview.MaterialTextView
import java.io.IOException

class LicensesActivity : AppCompatActivity() {
    override fun onCreate(saved: Bundle?) {
        DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(saved)
        val root = LinearLayout(this)
        root.setOrientation(LinearLayout.VERTICAL)
        val frame = android.widget.FrameLayout(this)
        frame.addView(
            root,
            android.widget.FrameLayout.LayoutParams(-1, -1, android.view.Gravity.CENTER_HORIZONTAL),
        )
        val maximumWidth = (720 * resources.displayMetrics.density).toInt()
        frame.addOnLayoutChangeListener { view, left, _, right, _, _, _, _, _ ->
            val available = right - left - view.paddingLeft - view.paddingRight
            val width = if (available > maximumWidth) maximumWidth else -1
            val params = root.layoutParams
            if (params.width != width) {
                params.width = width
                root.requestLayout()
            }
        }
        setContentView(frame)
        ViewCompat.setOnApplyWindowInsetsListener(
            frame,
            OnApplyWindowInsetsListener { v: View?, insets: WindowInsetsCompat? ->
                val p = insets!!.getInsets(Type.systemBars() or Type.displayCutout())
                v!!.setPadding(p.left, p.top, p.right, p.bottom)
                insets!!
            },
        )
        val toolbar = MaterialToolbar(this)
        toolbar.setTitle(R.string.licenses)
        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        toolbar.setNavigationContentDescription(R.string.license_reader_back)
        toolbar.setNavigationOnClickListener(OnClickListener { v: View? -> finish() })
        root.addView(toolbar)
        val scroll = NestedScrollView(this)
        root.addView(scroll, android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
        val text = MaterialTextView(this)
        text.setTextIsSelectable(true)
        text.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
        text.setLineSpacing(4 * resources.displayMetrics.density, 1f)
        val padding = Math.round(20 * getResources().getDisplayMetrics().density)
        text.setPadding(padding, padding, padding, padding)
        scroll.addView(text, android.view.ViewGroup.LayoutParams(-1, -2))
        try {
            val original = assets.open("LICENSES.txt").bufferedReader().use { it.readText() }
            text.text = original
            toolbar.menu.add(android.R.string.copy).setOnMenuItemClickListener {
                getSystemService(android.content.ClipboardManager::class.java)
                    ?.setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.licenses), original))
                true
            }
            scroll.post { scroll.scrollTo(0, saved?.getInt(SCROLL) ?: 0) }
        } catch (_: IOException) {
            text.setText(R.string.license_reader_error)
        }
        reader = scroll
        ViewCompat.requestApplyInsets(frame)
    }

    private var reader: NestedScrollView? = null

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(SCROLL, reader?.scrollY ?: 0)
        super.onSaveInstanceState(outState)
    }

    private companion object {
        const val SCROLL = "licenseScroll"
    }
}
