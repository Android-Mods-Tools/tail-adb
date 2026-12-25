package net.ryuya_dev.tailadb

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ListView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.widget.NestedScrollView
import com.google.android.material.R.attr as Attr
import com.google.android.material.R.style as Style
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.divider.MaterialDivider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textview.MaterialTextView

class LicensesActivity : AppCompatActivity() {
    private companion object {
        val loader = serialExecutor("TailAdbLicenses")
        val licenses = LicenseCatalog()
    }

    private var restoring: Bundle? = null
    private lateinit var root: LinearLayout
    private lateinit var toolbar: MaterialToolbar
    private lateinit var entries: List<LicenseEntry>
    private var catalog: ListView? = null
    private var reader: NestedScrollView? = null
    private var selected: LicenseEntry? = null
    private var query = ""
    private var first = 0
    private var offset = 0
    private var showingNotice = false
    private var bodyOffset = 0
    private var noticeOffset = 0

    private val detailBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = showCatalog()
    }

    override fun onCreate(state: Bundle?) {
        if (isMaterialYouEnabled(this)) DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(state)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val frame = FrameLayout(this)
        val surface = MaterialColors.getColor(frame, Attr.colorSurface)
        frame.setBackgroundColor(surface)
        root = column()
        frame.addView(root, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL))
        frame.addOnLayoutChangeListener { view, left, _, right, _, _, _, _, _ ->
            val available = right - left - view.paddingLeft - view.paddingRight
            val width = if (available > dp(704)) dp(704) else -1
            if (root.layoutParams.width != width) {
                root.layoutParams = root.layoutParams.apply { this.width = width }
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(frame) { view, insets ->
            val safe = insets.getInsets(Type.systemBars() or Type.displayCutout() or Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        setContentView(frame)
        WindowCompat.getInsetsController(window, frame).apply {
            val light = ColorUtils.calculateLuminance(surface) > 0.5
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
        ViewCompat.requestApplyInsets(frame)
        toolbar = MaterialToolbar(this).apply {
            setBackgroundColor(surface)
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            setNavigationContentDescription(R.string.license_reader_back)
            setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        root.addView(toolbar, -1, -2)
        onBackPressedDispatcher.addCallback(this, detailBack)
        toolbar.setTitle(R.string.licenses)
        restoring = state
        query = state?.getString("query").orEmpty()
        first = state?.getInt("first") ?: 0
        offset = state?.getInt("offset") ?: 0
        val app = getString(R.string.app_name)
        val files = applicationContext.assets
        loader.execute {
            val result = runCatching {
                licenses.load(app) { path -> files.open(path).bufferedReader().use { it.readText() } }
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                restoring = null
                entries = result.getOrElse {
                    root.addView(label(getString(R.string.license_reader_error)).apply { gravity = Gravity.CENTER })
                    return@runOnUiThread
                }
                val id = state?.getString("entry")
                val item = entries.find { it.id == id }
                if (item == null) showCatalog() else showDetail(item, state)
            }
        }
    }

    private fun rememberPosition() {
        catalog?.let {
            first = it.firstVisiblePosition
            offset = (it.getChildAt(0)?.top ?: it.paddingTop) - it.paddingTop
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        rememberPosition()
        outState.putInt("first", first)
        outState.putInt("offset", offset)
        outState.putString("query", query)
        // 読み込みが終わる前に再び回転しても、復元待ちの詳細位置を失わない。
        outState.putString("entry", selected?.id ?: restoring?.getString("entry"))
        outState.putInt("scroll", reader?.scrollY ?: restoring?.getInt("scroll") ?: 0)
        outState.putBoolean("notice", restoring?.getBoolean("notice") ?: showingNotice)
        outState.putInt("bodyOffset", restoring?.getInt("bodyOffset") ?: bodyOffset)
        outState.putInt("noticeOffset", restoring?.getInt("noticeOffset") ?: noticeOffset)
    }

    private fun showCatalog() {
        detailBack.isEnabled = false
        selected = null
        reader = null
        root.removeViews(1, root.childCount - 1)
        toolbar.menu.clear()
        toolbar.setTitle(R.string.licenses)
        root.addView(label(getString(R.string.catalog_summary, entries.size)).apply {
            setPadding(dp(20), dp(4), dp(20), dp(12))
        })
        val list = ListView(this).apply {
            divider = null
            setPadding(dp(16), 0, dp(16), dp(24))
            clipToPadding = false
            isSaveEnabled = false
        }
        catalog = list
        val empty = label(getString(R.string.catalog_empty)).apply { gravity = Gravity.CENTER }
        val rows = CatalogRows()
        list.emptyView = empty
        list.adapter = rows
        if (entries.size >= 4) {
            val field = TextInputLayout(this).apply {
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_NONE
                isHintEnabled = false
                background = rounded(Attr.colorSurfaceContainerHigh, 28)
                setStartIconDrawable(android.R.drawable.ic_menu_search)
                endIconMode = TextInputLayout.END_ICON_CLEAR_TEXT
            }
            val input = TextInputEditText(field.context).apply {
                background = null
                minHeight = dp(56)
                setSingleLine()
                imeOptions = EditorInfo.IME_ACTION_SEARCH
                hint = getString(R.string.catalog_search)
                isSaveEnabled = false
                setText(query)
                setSelection(query.length)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        query = s.toString()
                        rows.filter()
                        list.setSelection(0)
                    }
                })
            }
            field.addView(input, -1, -2)
            root.addView(field, LayoutParams(-1, -2).apply { setMargins(dp(16), 0, dp(16), dp(4)) })
        }
        root.addView(empty, LayoutParams(-1, 0, 1f))
        root.addView(list, LayoutParams(-1, 0, 1f))
        list.setSelectionFromTop(first, offset)
    }

    private inner class CatalogRows : BaseAdapter() {
        private var items = entries.search(query)

        fun filter() {
            items = entries.search(query)
            notifyDataSetChanged()
        }

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val holder = convertView?.tag as? RowHolder ?: RowHolder()
            val item = items[position]
            holder.bind(item, items.getOrNull(position - 1)?.isApp != item.isApp,
                items.getOrNull(position + 1)?.isApp != item.isApp)
            return holder.group
        }
    }

    private inner class RowHolder {
        val group = column()
        private val heading = label("", Style.TextAppearance_Material3_TitleSmall,
            androidx.appcompat.R.attr.colorPrimary)
        private val metadata = Metadata(false)
        private val surface = card(20)
        private val divider = MaterialDivider(this@LicensesActivity)
        private lateinit var entry: LicenseEntry

        init {
            group.tag = this
            heading.isAccessibilityHeading = true
            heading.setPadding(dp(8), dp(18), dp(8), dp(8))
            group.addView(heading)
            val row = LinearLayout(this@LicensesActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(64)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                addView(metadata.body, LayoutParams(0, -2, 1f))
                addView(label("›").apply {
                    textSize = 20f
                    gravity = Gravity.END
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, dp(20), -2)
            }
            divider.dividerInsetStart = dp(16)
            divider.dividerInsetEnd = dp(16)
            surface.addView(column().apply {
                addView(row, -1, -2)
                addView(divider, -1, -2)
            }, -1, -2)
            surface.setOnClickListener { showDetail(entry, null) }
            group.addView(surface, -1, -2)
            group.setOnClickListener { surface.performClick() }
            group.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun bind(item: LicenseEntry, start: Boolean, end: Boolean) {
            entry = item
            metadata.bind(item)
            heading.visibility = if (start) View.VISIBLE else View.GONE
            heading.setText(if (item.isApp) R.string.catalog_app else R.string.catalog_libraries)
            divider.visibility = if (end) View.GONE else View.VISIBLE
            val top = if (start) dp(20).toFloat() else 0f
            val bottom = if (end) dp(20).toFloat() else 0f
            surface.shapeAppearanceModel = surface.shapeAppearanceModel.toBuilder()
                .setTopLeftCornerSize(top).setTopRightCornerSize(top)
                .setBottomLeftCornerSize(bottom).setBottomRightCornerSize(bottom).build()
        }
    }

    private inner class Metadata(detail: Boolean) {
        val body = column()
        private val title = label("", if (detail) Style.TextAppearance_Material3_TitleLarge
            else Style.TextAppearance_Material3_TitleMedium, Attr.colorOnSurface)
        private val license = label("", Style.TextAppearance_Material3_LabelSmall,
            if (detail) Attr.colorOnPrimaryContainer else Attr.colorOnSecondaryContainer)
        private val version = label("", Style.TextAppearance_Material3_BodySmall)

        init {
            body.addView(title)
            val meta = LinearLayout(this@LicensesActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            license.background = rounded(if (detail) Attr.colorPrimaryContainer else Attr.colorSecondaryContainer, 999)
            license.setPadding(dp(8), dp(2), dp(8), dp(2))
            meta.addView(license, -2, -2)
            version.setPaddingRelative(dp(8), 0, 0, 0)
            meta.addView(version)
            body.addView(meta, LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }

        fun bind(item: LicenseEntry) {
            title.text = item.title
            license.text = item.license
            version.text = item.version
            version.visibility = if (item.version.isBlank()) View.GONE else View.VISIBLE
        }
    }

    private fun showDetail(item: LicenseEntry, state: Bundle?) {
        rememberPosition()
        catalog = null
        selected = item
        detailBack.isEnabled = true
        WindowCompat.getInsetsController(window, root).hide(Type.ime())
        root.removeViews(1, root.childCount - 1)
        toolbar.title = item.title
        toolbar.menu.add(android.R.string.copy).apply {
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            setOnMenuItemClickListener {
                val text = if (showingNotice) item.notice else item.body
                getSystemService(ClipboardManager::class.java)?.let { clipboard ->
                    clipboard.setPrimaryClip(ClipData.newPlainText(item.title, text))
                    Toast.makeText(this@LicensesActivity, R.string.catalog_copied, Toast.LENGTH_SHORT).show()
                }
                true
            }
        }
        val content = column().apply {
            setPadding(dp(16), dp(12), dp(16), dp(28))
            addView(metaCard(item), -1, -2)
        }
        val scroll = NestedScrollView(this)
        reader = scroll
        scroll.addView(content, -1, -2)
        root.addView(scroll, LayoutParams(-1, 0, 1f))
        showingNotice = state?.getBoolean("notice") == true && item.notice.isNotBlank()
        bodyOffset = state?.getInt("bodyOffset") ?: 0
        noticeOffset = state?.getInt("noticeOffset") ?: 0
        if (item.notice.isNotBlank()) {
            val buttons = MaterialButtonToggleGroup(this)
            buttons.isSingleSelection = true
            buttons.isSelectionRequired = true
            for (title in listOf(R.string.catalog_body, R.string.catalog_notice)) {
                val button = MaterialButton(this, null, Attr.materialButtonOutlinedStyle).apply {
                    id = View.generateViewId()
                    setText(title)
                    isSaveEnabled = false
                }
                buttons.addView(button, LayoutParams(0, -2, 1f))
            }
            buttons.check(buttons.getChildAt(if (showingNotice) 1 else 0).id)
            buttons.addOnButtonCheckedListener { group, id, checked ->
                if (checked) {
                    if (showingNotice) noticeOffset = scroll.scrollY else bodyOffset = scroll.scrollY
                    showingNotice = id == group.getChildAt(1).id
                    val index = content.childCount - 1
                    val params = content.getChildAt(index).layoutParams
                    content.removeViewAt(index)
                    content.addView(readerCard(if (showingNotice) item.notice else item.body), params)
                    scroll.post { scroll.scrollTo(0, if (showingNotice) noticeOffset else bodyOffset) }
                }
            }
            content.addView(buttons, LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
        content.addView(readerCard(if (showingNotice) item.notice else item.body), LayoutParams(-1, -2).apply {
            topMargin = dp(16)
        })
        scroll.post { scroll.scrollTo(0, state?.getInt("scroll") ?: 0) }
    }

    private fun readerCard(value: String): MaterialCardView = card(16).apply {
        setCardBackgroundColor(color(Attr.colorSurfaceContainerLowest))
        strokeWidth = dp(1)
        strokeColor = color(Attr.colorOutlineVariant)
        setContentPadding(dp(16), dp(16), dp(16), dp(16))
        addView(label(value, ink = Attr.colorOnSurface).apply {
            setTextIsSelectable(true)
            textSize = 14f
            setLineSpacing(dp(4).toFloat(), 1f)
        }, -1, -2)
    }

    private fun metaCard(item: LicenseEntry) = card(20).apply {
        setContentPadding(dp(16), dp(16), dp(16), dp(16))
        val metadata = Metadata(true)
        metadata.bind(item)
        if (!item.isApp) metadata.body.addView(label(item.id, Style.TextAppearance_Material3_BodySmall).apply {
            setPadding(0, dp(8), 0, 0)
        })
        addView(metadata.body, -1, -2)
    }

    private fun card(corners: Int) = MaterialCardView(this).apply {
        radius = dp(corners).toFloat()
        cardElevation = 0f
        strokeWidth = 0
        setCardBackgroundColor(color(Attr.colorSurfaceContainerLow))
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun label(value: String, style: Int = Style.TextAppearance_Material3_BodyMedium,
                      ink: Int = Attr.colorOnSurfaceVariant) = MaterialTextView(this).apply {
        setTextAppearance(style)
        setTextColor(color(ink))
        text = value
    }

    private fun rounded(ink: Int, corners: Int) = GradientDrawable().apply {
        setColor(color(ink))
        cornerRadius = dp(corners).toFloat()
    }

    private fun color(attr: Int) = MaterialColors.getColor(root, attr)
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
}
