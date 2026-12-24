package net.ryuya_dev.tailadb

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.widget.CompoundButton
import android.widget.CompoundButton.OnCheckedChangeListener
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.os.LocaleListCompat
import androidx.core.view.OnApplyWindowInsetsListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.navigation.NavigationBarView.OnItemSelectedListener
import com.google.android.material.navigationrail.NavigationRailView
import com.google.android.material.R.attr as M
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textview.MaterialTextView
import java.util.ArrayList
import java.util.Comparator
import java.util.TreeSet
import java.util.concurrent.TimeUnit
import java.util.function.ToIntFunction
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField
import kotlin.math.round

class MainActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    private var connection: LinearLayout? = null
    private var settings: LinearLayout? = null
    private var status: MaterialTextView? = null
    private var endpoint: MaterialTextView? = null
    private var rootState: MaterialTextView? = null
    private var peerState: MaterialTextView? = null
    private var networkUser: MaterialTextView? = null
    private var verifyNetwork: MaterialButton? = null
    private var badge: Chip? = null
    private var shield: ImageView? = null
    private var vpnCandidatesCard: MaterialCardView? = null
    private var vpnCandidatesTitle: MaterialTextView? = null
    private var vpnCandidatesMessage: MaterialTextView? = null
    private var vpnCandidatesList: LinearLayout? = null
    private var authorizedHostsList: LinearLayout? = null
    private var progress: CircularProgressIndicator? = null
    private var start: MaterialButton? = null
    private var stop: MaterialButton? = null
    private lateinit var forceStart: MaterialButton
    private var copy: MaterialButton? = null
    private var companionCopy: MaterialButton? = null
    private var shellToggle: MaterialSwitch? = null
    private var rootToggle: MaterialSwitch? = null
    private var vpnUser: MaterialButton? = null
    private var portLayout: TextInputLayout? = null
    private var port: TextInputEditText? = null
    private var connectScroll: NestedScrollView? = null
    private var settingsScroll: NestedScrollView? = null
    private lateinit var diagnosticsScroll: NestedScrollView
    private lateinit var diagnosticSummary: MaterialTextView
    private lateinit var diagnosticBinary: MaterialTextView
    private lateinit var runDiagnostics: MaterialButton
    private lateinit var requirePairedKey: MaterialSwitch
    private var hero: MaterialCardView? = null
    private var gutter: Int = 0
    private var registered: Boolean = false
    private var renderingAccess: Boolean = false
    private var statusRefresh: StatusRefreshLoop? = null
    private val retryRoot = Runnable { requestRoot() }
    private var stoppedDuringRootCheck = false
    private val receiver: BroadcastReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                render()
                statusRefresh?.changed()
            }
        }

    override fun onCreate(saved: Bundle?) {
        if (isMaterialYouEnabled(this)) DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(saved)
        val config = getResources().getConfiguration()
        // Wide or landscape windows use a side rail so the scroll area keeps its height.
        val wide = config.screenWidthDp >= 600 || config.screenWidthDp > config.screenHeightDp
        val usableWidth = config.screenWidthDp - (if (wide) 80 else 0)
        gutter = dp(Math.max(16, (usableWidth - 640) / 2))
        root = LinearLayout(this)
        root!!.setOrientation(LinearLayout.VERTICAL)
        val nav: NavigationBarView = if (wide) NavigationRailView(this) else BottomNavigationView(this)
        nav.labelVisibilityMode = NavigationBarView.LABEL_VISIBILITY_LABELED
        val body = LinearLayout(this)
        body.setOrientation(LinearLayout.HORIZONTAL)
        ViewCompat.setOnApplyWindowInsetsListener(
            root,
            OnApplyWindowInsetsListener { v: View?, insets: WindowInsetsCompat? ->
                val bars = insets!!.getInsets(Type.systemBars() or Type.displayCutout())
                v!!.setPadding(bars.left, bars.top, bars.right, 0)
                if (wide) body.setPadding(0, 0, 0, bars.bottom)
                else nav.setPadding(0, 0, 0, bars.bottom)
                WindowInsetsCompat.CONSUMED
            },
        )
        setContentView(root)
        val controller = WindowCompat.getInsetsController(getWindow(), root)
        val light: Boolean = (getResources().getConfiguration().uiMode and 0x30) != 0x20
        controller.setAppearanceLightStatusBars(light)
        controller.setAppearanceLightNavigationBars(light)
        val toolbar = MaterialToolbar(this)
        toolbar.setTitle(R.string.app_name)
        root!!.addView(toolbar, LayoutParams(-1, dp(if (wide) 52 else 60)))
        val content = FrameLayout(this)
        if (wide) {
            (nav as NavigationRailView).menuGravity = Gravity.CENTER
            body.addView(nav, LayoutParams(-2, -1))
            body.addView(content, LayoutParams(0, -1, 1f))
            root!!.addView(body, LayoutParams(-1, 0, 1f))
        } else {
            root!!.addView(content, LayoutParams(-1, 0, 1f))
        }
        connectScroll = scroll()
        settingsScroll = scroll()
        diagnosticsScroll = scroll()
        connection = page()
        settings = page()
        connectScroll!!.addView(requireNotNull(connection))
        settingsScroll!!.addView(requireNotNull(settings))
        content.addView(connectScroll)
        content.addView(settingsScroll)
        content.addView(diagnosticsScroll)
        settingsScroll!!.setVisibility(View.GONE)
        diagnosticsScroll.visibility = View.GONE
        buildConnection()
        buildSettings()
        buildDiagnostics()
        nav.getMenu().add(0, 1, 0, R.string.connection).setIcon(R.drawable.ic_terminal)
        nav.getMenu().add(0, 2, 1, R.string.settings).setIcon(R.drawable.ic_shield)
        nav.getMenu().add(0, 3, 2, R.string.diagnostics).setIcon(R.drawable.ic_terminal)
        if (!wide) root!!.addView(nav, LayoutParams(-1, -2))
        nav.setOnItemSelectedListener(
            OnItemSelectedListener { item: MenuItem? ->
                connectScroll!!.setVisibility(
                    if (item!!.getItemId() == 1) View.VISIBLE else View.GONE,
                )
                settingsScroll!!.setVisibility(
                    if (item!!.getItemId() == 2) View.VISIBLE else View.GONE,
                )
                diagnosticsScroll.visibility = if (item.itemId == 3) View.VISIBLE else View.GONE
                true
            },
        )
        nav.selectedItemId = saved?.getInt("page", 1) ?: 1
        settingsScroll?.post { settingsScroll?.scrollTo(0, saved?.getInt("settingsOffset") ?: 0) }
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", when {
            settingsScroll?.visibility == View.VISIBLE -> 2
            diagnosticsScroll.visibility == View.VISIBLE -> 3
            else -> 1
        })
        outState.putInt("settingsOffset", settingsScroll?.scrollY ?: 0)
    }

    private fun buildConnection() {
        // Status hero: the true state label leads; the primary listener controls live with it.
        val heroCard = MaterialCardView(this)
        heroCard.radius = dp(24).toFloat()
        heroCard.strokeWidth = 0
        heroCard.cardElevation = 0f
        hero = heroCard
        connection!!.addView(heroCard, LayoutParams(-1, -2).apply { topMargin = dp(4) })
        val panel = LinearLayout(this)
        panel.setOrientation(LinearLayout.VERTICAL)
        panel.setPadding(dp(20), dp(18), dp(20), dp(18))
        heroCard.addView(panel)
        val head = LinearLayout(this)
        head.setOrientation(LinearLayout.HORIZONTAL)
        head.setGravity(Gravity.CENTER_VERTICAL)
        shield = ImageView(this)
        shield!!.setImageResource(R.drawable.ic_shield)
        shield!!.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
        shield!!.setPadding(dp(11), dp(11), dp(11), dp(11))
        shield!!.background = rounded(color(heroCard, M.colorSurface), dp(24))
        head.addView(shield, LayoutParams(dp(48), dp(48)))
        val headText = LinearLayout(this)
        headText.setOrientation(LinearLayout.VERTICAL)
        headText.setPadding(dp(16), 0, dp(4), 0)
        status = text("", 19)
        status!!.setTypeface(medium())
        ViewCompat.setAccessibilityLiveRegion(requireNotNull(status), ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
        headText.addView(status)
        badge = Chip(this)
        badge!!.setClickable(false)
        badge!!.setCheckable(false)
        badge!!.isChipIconVisible = false
        badge!!.chipStrokeWidth = 0f
        badge!!.chipBackgroundColor = ColorStateList.valueOf(color(heroCard, M.colorSurface))
        badge!!.textSize = 13f
        headText.addView(badge, LayoutParams(-2, -2))
        head.addView(headText, LayoutParams(0, -2, 1f))
        progress = CircularProgressIndicator(this)
        progress!!.setIndeterminate(true)
        progress!!.indicatorSize = dp(24)
        progress!!.trackThickness = dp(3)
        head.addView(progress, LayoutParams(-2, -2))
        panel.addView(head, LayoutParams(-1, -2))
        vpnCandidatesCard = MaterialCardView(this)
        vpnCandidatesCard!!.radius = dp(20).toFloat()
        vpnCandidatesCard!!.strokeWidth = 0
        vpnCandidatesCard!!.cardElevation = 0f
        vpnCandidatesCard!!.setCardBackgroundColor(color(heroCard, M.colorTertiaryContainer))
        val candidatesParams = LayoutParams(-1, -2)
        candidatesParams.topMargin = dp(12)
        val candidatesContent = LinearLayout(this)
        candidatesContent.setOrientation(LinearLayout.VERTICAL)
        candidatesContent.setPadding(dp(16), dp(14), dp(16), dp(16))
        vpnCandidatesCard!!.addView(candidatesContent)
        vpnCandidatesTitle = text("", 16)
        vpnCandidatesTitle!!.setTypeface(medium())
        vpnCandidatesTitle!!.setTextColor(color(heroCard, M.colorOnTertiaryContainer))
        candidatesContent.addView(vpnCandidatesTitle)
        vpnCandidatesMessage = text("", 14)
        vpnCandidatesMessage!!.setTextColor(color(heroCard, M.colorOnTertiaryContainer))
        vpnCandidatesMessage!!.setPadding(0, dp(4), 0, dp(4))
        candidatesContent.addView(vpnCandidatesMessage)
        vpnCandidatesList = LinearLayout(this)
        vpnCandidatesList!!.setOrientation(LinearLayout.VERTICAL)
        candidatesContent.addView(vpnCandidatesList, LayoutParams(-1, -2))
        vpnCandidatesCard!!.setVisibility(View.GONE)
        connection!!.addView(vpnCandidatesCard, candidatesParams)
        val network = group(connection!!, getString(R.string.tailscale_user))
        networkUser = text("", 15)
        networkUser!!.setPadding(0, dp(12), 0, dp(4))
        networkUser!!.setLineSpacing(0f, 1.2f)
        network.addView(networkUser)
        verifyNetwork =
            button(
                R.string.verify_network,
                Runnable {
                    startService(Intent(this, TailService::class.java).setAction("VERIFY_NETWORK"))
                },
            )
        tonal(requireNotNull(verifyNetwork))
        network.addView(verifyNetwork, action())
        val address = group(connection!!, getString(R.string.endpoint))
        address.addView(note(getString(R.string.instructions), 14).apply { setPadding(0, dp(12), 0, dp(10)) })
        endpoint = text("", 15)
        endpoint!!.setTypeface(Typeface.MONOSPACE)
        endpoint!!.setTextIsSelectable(true)
        endpoint!!.setPadding(dp(14), dp(12), dp(14), dp(12))
        endpoint!!.background = rounded(color(heroCard, M.colorSurface), dp(12))
        address.addView(endpoint, LayoutParams(-1, -2))
        copy =
            button(
                R.string.copy,
                Runnable {
                    val detail = State.prefs(this)!!.getString("detail", "")
                    val value: String? = detail!!.split("\t".toRegex()).toTypedArray()[0]
                    if (!TextCompatibility.isBlank(value!!)) {
                        getSystemService<ClipboardManager?>(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("ADB", "adb connect " + value))
                        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
                    }
                },
            )
        tonal(requireNotNull(copy))
        address.addView(copy, action())
        address.addView(divider())
        address.addView(note(getString(R.string.companion_note), 13).apply { setPadding(0, dp(6), 0, dp(2)) })
        companionCopy =
            button(
                R.string.companion_copy,
                Runnable {
                    val endpoint: String? =
                        State.prefs(this)!!.getString("detail", "")!!.split("\t".toRegex())
                            .toTypedArray()[0]
                    if (endpoint!!.matches("100\\.[0-9.]+:[0-9]{4,5}".toRegex())) {
                        getSystemService<ClipboardManager?>(ClipboardManager::class.java)
                            ?.setPrimaryClip(
                                ClipData.newPlainText(
                                    "Tail ADB",
                                    "python3 tailadb_watch.py --device " + endpoint,
                                ),
                            )
                        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
                    }
                },
                androidx.appcompat.R.attr.borderlessButtonStyle,
            )
        companionCopy!!.setGravity(Gravity.START or Gravity.CENTER_VERTICAL)
        address.addView(companionCopy, spacedAction())
        val access = group(connection!!, getString(R.string.connected_host))
        peerState = text("—", 15)
        peerState!!.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        peerState!!.setPadding(0, dp(14), 0, dp(8))
        access.addView(peerState)
        access.addView(divider())
        shellToggle = switchRow()
        shellToggle!!.setText(R.string.shell_access)
        shellToggle!!.setOnCheckedChangeListener(
            OnCheckedChangeListener { button: CompoundButton?, checked: Boolean ->
                if (!renderingAccess) setCurrentPeerAccess("shell_hosts", checked)
            },
        )
        access.addView(shellToggle, LayoutParams(-1, -2))
        rootToggle = switchRow()
        rootToggle!!.setText(R.string.root_access)
        rootToggle!!.setOnCheckedChangeListener(
            OnCheckedChangeListener { button: CompoundButton?, checked: Boolean ->
                if (!renderingAccess) {
                    if (checked) {
                        val peer = State.prefs(this)!!.getString("peer", "")
                        confirmRootAccess(peer) { setHostAccess(peer, "allowed_hosts", true) }
                    } else {
                        setCurrentPeerAccess("allowed_hosts", false)
                    }
                }
            },
        )
        access.addView(rootToggle, LayoutParams(-1, -2))
        portLayout = TextInputLayout(this)
        portLayout!!.setHint(getString(R.string.port))
        portLayout!!.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE)
        port = TextInputEditText(portLayout!!.getContext())
        port!!.setInputType(InputType.TYPE_CLASS_NUMBER)
        port!!.setText(
            getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("port", 5555).toString(),
        )
        portLayout!!.addView(port)
        panel.addView(portLayout, LayoutParams(-1, -2).apply { topMargin = dp(18) })
        start =
            button(
                R.string.start,
                Runnable {
                    if (!savePort()) return@Runnable
                    startService(Intent(this, TailService::class.java))
                    render()
                },
            )
        stop =
            button(
                R.string.stop,
                Runnable { startService(Intent(this, TailService::class.java).setAction("STOP")) },
                M.materialButtonOutlinedStyle,
            )
        val controls = LinearLayout(this)
        controls.setOrientation(LinearLayout.HORIZONTAL)
        controls.setBaselineAligned(false)
        controls.addView(start, LayoutParams(0, -2, 1.4f).apply { marginEnd = dp(6) })
        controls.addView(stop, LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        panel.addView(controls, LayoutParams(-1, -2).apply { topMargin = dp(6) })
        forceStart =
            button(R.string.force_start, Runnable { confirmForceStart() }, M.materialButtonOutlinedStyle)
        forceStart.visibility = View.GONE
        panel.addView(forceStart, LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    private fun savePort(): Boolean {
        val number = port!!.text.toString().toIntOrNull()
        if (number == null || number !in 1024..65535) {
            portLayout!!.error = getString(R.string.port_error)
            return false
        }
        portLayout!!.error = null
        getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("port", number).apply()
        return true
    }

    private fun canForceCompatStart(): Boolean {
        val prefs = State.prefs(this)!!
        return State.canForceCompatStart(
            prefs.getString("state", "STOPPED"),
            prefs.getString("detail", ""),
            prefs.getString("diagnostic_state", ""),
            serviceRunning = TailService.running,
        )
    }

    private fun confirmForceStart() {
        if (!canForceCompatStart() || !savePort()) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.force_start)
            .setMessage(R.string.force_start_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.force_start_confirm) { _, _ ->
                // ダイアログを開いている間に待受や診断結果が変わる場合がある。
                if (canForceCompatStart()) {
                    startService(Intent(this, TailService::class.java).setAction(TailService.ACTION_FORCE_START))
                }
            }
            .show()
    }

    private fun buildSettings() {
        // Root status first: it gates everything else on this page.
        val permissions = group(settings!!, null)
        rootState = text(getString(R.string.root_checking), 16)
        rootState!!.setTypeface(medium())
        rootState!!.setPadding(0, dp(14), 0, dp(2))
        ViewCompat.setAccessibilityLiveRegion(requireNotNull(rootState), ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
        permissions.addView(rootState)
        permissions.addView(note(getString(R.string.root_hint), 13))
        val vpn = group(settings!!, getString(R.string.tailscale_user))
        vpnUser = button(R.string.choose_tailscale_user, Runnable { this.showVpnUserDialog() })
        tonal(requireNotNull(vpnUser))
        vpn.addView(vpnUser, action())
        vpn.addView(note(getString(R.string.tailscale_user_explanation), 13))
        val preferences = getSharedPreferences("settings", Context.MODE_PRIVATE)
        val startup = group(settings!!, null)
        val autoStart = switchRow()
        autoStart.setText(R.string.auto_start)
        autoStart.setChecked(BootReceiver.isEnabled(this))
        autoStart.setOnCheckedChangeListener(
            OnCheckedChangeListener { button: CompoundButton?, checked: Boolean ->
                BootReceiver.setEnabled(this, checked)
            },
        )
        startup.addView(autoStart, LayoutParams(-1, -2))
        startup.addView(note(getString(R.string.auto_start_explanation), 13))
        startup.addView(divider())
        requirePairedKey = switchRow().apply {
            setText(R.string.auth_require_paired_key)
            isChecked = preferences.getBoolean(TailService.REQUIRE_PAIRED_KEY, false)
            setOnCheckedChangeListener { _, checked ->
                preferences.edit().putBoolean(TailService.REQUIRE_PAIRED_KEY, checked).apply()
            }
        }
        startup.addView(requirePairedKey, LayoutParams(-1, -2))
        startup.addView(note(getString(R.string.auth_require_paired_key_explanation), 13))
        val security = group(settings!!, getString(R.string.authorized_hosts))
        security.addView(note(getString(R.string.root_host_explanation), 13).apply { setPadding(0, dp(12), 0, dp(6)) })
        security.addView(note(getString(R.string.authorized_hosts_explanation), 13))
        security.addView(divider())
        authorizedHostsList = LinearLayout(this)
        authorizedHostsList!!.setOrientation(LinearLayout.VERTICAL)
        security.addView(authorizedHostsList, LayoutParams(-1, -2))
        val about = group(settings!!, getString(R.string.technical))
        about.addView(note(getString(R.string.scope), 13).apply { setPadding(0, dp(12), 0, dp(10)) })
        about.addView(divider())
        about.addView(note(getString(R.string.compatibility), 13))
        about.addView(divider())
        about.addView(note(getString(R.string.isolation), 13))
        val app = group(settings!!, null)
        app.addView(materialYouSetting(), -1, -2)
        app.addView(divider())
        app.addView(
            button(
                R.string.language,
                Runnable {
                    val labels =
                        arrayOf<String?>(getString(R.string.system_language), "English", "日本語")
                    val tags = arrayOf<String?>("", "en", "ja")
                    MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.choose_language)
                        .setItems(
                            labels,
                            android.content.DialogInterface.OnClickListener {
                                d: DialogInterface?,
                                n: Int ->
                                AppCompatDelegate.setApplicationLocales(
                                    LocaleListCompat.forLanguageTags(tags[n].orEmpty()),
                                )
                            },
                        )
                        .show()
                },
                androidx.appcompat.R.attr.borderlessButtonStyle,
            ).apply { setGravity(Gravity.START or Gravity.CENTER_VERTICAL) },
            spacedAction(),
        )
        app.addView(divider())
        app.addView(
            button(
                R.string.licenses,
                Runnable { startActivity(Intent(this, LicensesActivity::class.java)) },
                androidx.appcompat.R.attr.borderlessButtonStyle,
            ).apply { setGravity(Gravity.START or Gravity.CENTER_VERTICAL) },
            spacedAction(),
        )
        val version = note(getString(R.string.version, BuildConfig.VERSION_NAME), 13)
        version.setGravity(Gravity.CENTER_HORIZONTAL)
        version.setPadding(0, dp(12), 0, dp(4))
        settings!!.addView(version, LayoutParams(-1, -2))
    }

    private fun buildDiagnostics() {
        val content = page()
        diagnosticsScroll.addView(content)
        val panel = group(content, getString(R.string.diagnostics))
        panel.addView(note(getString(R.string.diagnostic_description), 13).apply { setPadding(0, dp(12), 0, dp(6)) })
        runDiagnostics = button(R.string.diagnostic_run, Runnable {
            startService(Intent(this, TailService::class.java).setAction("DIAGNOSE"))
        })
        panel.addView(runDiagnostics, action())
        panel.addView(divider())
        diagnosticSummary = text("", 15)
        diagnosticSummary.setLineSpacing(dp(6).toFloat(), 1f)
        diagnosticSummary.setPadding(0, dp(6), 0, dp(10))
        ViewCompat.setAccessibilityLiveRegion(diagnosticSummary, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
        panel.addView(diagnosticSummary)
        diagnosticBinary = text("", 12)
        diagnosticBinary.setTypeface(Typeface.MONOSPACE)
        diagnosticBinary.setLineSpacing(dp(2).toFloat(), 1f)
        diagnosticBinary.setTextIsSelectable(true)
        diagnosticBinary.setPadding(dp(14), dp(12), dp(14), dp(12))
        diagnosticBinary.background = rounded(color(content, M.colorSurface), dp(12))
        group(content, null).addView(diagnosticBinary, LayoutParams(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(12) })
        val androidPairing = group(content, null)
        androidPairing.addView(note(getString(R.string.android_pairing_explanation), 13).apply { setPadding(0, dp(12), 0, dp(4)) })
        androidPairing.addView(
            button(R.string.android_pairing_settings, Runnable {
                val developerOptionsEnabled =
                    runCatching {
                        Settings.Global.getInt(
                            contentResolver,
                            Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                            0,
                        ) == 1
                    }.getOrDefault(false)
                val action =
                    if (developerOptionsEnabled) Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
                    else Settings.ACTION_DEVICE_INFO_SETTINGS
                try {
                    startActivity(Intent(action))
                } catch (_: ActivityNotFoundException) {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }).also { tonal(it) },
            action(),
        )
    }

    private fun renderDiagnostics(code: String, detail: String, networkLabel: Int) {
        val prefs = State.prefs(this)!!
        val diagnosticResult =
            when (prefs.getString("diagnostic_state", "")) {
                "CHECKING" -> R.string.diagnostic_checking
                "VERIFIED" -> R.string.diagnostic_verified
                "TRY_START" -> R.string.diagnostic_try_start
                "ABI_AUDITED" -> R.string.diagnostic_abi_audited
                "READ_FAILED" -> R.string.diagnostic_read_failed
                "PROBE_OK" -> R.string.diagnostic_probe_ok
                "PROBE_TIMEOUT" -> R.string.diagnostic_probe_timeout
                "PROBE_FAILED" -> R.string.diagnostic_probe_failed
                "ABI_MISMATCH" -> R.string.diagnostic_abi_mismatch
                "ERROR_ROOT", "FAILED" -> R.string.diagnostic_failed
                else -> R.string.diagnostic_unchecked
            }
        runDiagnostics.isEnabled = !TailService.running
        val lastError = detail.takeIf {
            code.startsWith("ERROR_") && it.matches(Regex("[a-zA-Z0-9_]{1,64}"))
        }
        diagnosticSummary.text =
            listOfNotNull(
                getString(R.string.diagnostic_backend, getString(State.label(code))),
                lastError,
                getString(networkLabel),
                getString(diagnosticResult),
            ).joinToString("\n")
        diagnosticBinary.text =
            listOfNotNull(
                getString(R.string.diagnostic_system, android.os.Build.MODEL, android.os.Build.VERSION.SDK_INT),
                prefs.getString("diagnostic_profile", "")?.takeIf(String::isNotEmpty),
                prefs.getString("diagnostic_adbd_version", null)?.let {
                    getString(R.string.diagnostic_adbd_version, it)
                },
                prefs.getString("diagnostic_hash_adbd", null)?.let { "adbd SHA-256\n$it" },
                prefs.getString("diagnostic_hash_auth", null)?.let { "libadbd_auth.so SHA-256\n$it" },
            ).joinToString("\n\n")
    }

    private fun requestRoot() {
        if (!registered || rootAvailable || rootCheckInFlight || TailService.running) return
        val delay = nextRootCheckAt - SystemClock.elapsedRealtime()
        if (delay > 0) {
            // 許可ダイアログから戻った直後に再び要求しない。
            if (!stoppedDuringRootCheck) root.postDelayed(retryRoot, delay)
            return
        }
        rootCheckInFlight = true
        rootState!!.setText(R.string.root_checking)
        Thread({
            val allowed = try {
                val p = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
                try {
                    p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0 &&
                        p.inputStream.bufferedReader().use { it.readText().contains("uid=0(") }
                } finally {
                    p.destroyForcibly()
                }
            } catch (_: Exception) {
                false
            }
            runOnUiThread {
                rootCheckInFlight = false
                // 確認中にサービスが取得した権限を、遅れて届いた失敗で取り消さない。
                if (allowed) confirmRoot()
                if (rootAvailable) {
                    sendBroadcast(Intent(State.ACTION).setPackage(packageName))
                } else {
                    nextRootCheckAt = SystemClock.elapsedRealtime() + ROOT_RETRY_DELAY_MS
                    if (!TailService.running) State.set(this, "ERROR_ROOT", "")
                    if (registered) render()
                }
            }
        }, "TailAdbRootCheck").start()
    }

    private fun setCurrentPeerAccess(preference: String, allowed: Boolean) {
        val peer = State.prefs(this)!!.getString("peer", "")
        if (peer == null || TextCompatibility.isBlank(peer)) return
        setHostAccess(peer, preference, allowed)
    }

    private fun confirmRootAccess(peer: String?, grant: () -> Unit) {
        // Restore the saved state while the confirmation is open.
        render()
        if (peer == null || TextCompatibility.isBlank(peer)) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.root_access_confirm_title)
            .setMessage(getString(R.string.root_access_confirm_message, peer))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.root_access_confirm_button) { _, _ -> grant() }
            .show()
    }

    private fun setHostAccess(peer: String?, preference: String, allowed: Boolean) {
        val preferences = getSharedPreferences("settings", Context.MODE_PRIVATE)
        val saved = preferences.getString(preference, "")
        val hosts = TreeSet<String?>()
        if (saved != null)
            for (item in TextCompatibility.split(saved, ",")) if (!TextCompatibility.isBlank(item))
                hosts.add(item)
        if (allowed) hosts.add(peer) else hosts.remove(peer)
        val edit = preferences.edit().putString(preference, hosts.joinToString(","))
        if (preference == "allowed_hosts" && allowed) {
            val shell = hostSet(preferences.getString("shell_hosts", ""))
            shell.add(peer)
            edit.putString("shell_hosts", shell.joinToString(","))
        } else if (preference == "shell_hosts" && !allowed) {
            val root = hostSet(preferences.getString("allowed_hosts", ""))
            root.remove(peer)
            edit.putString("allowed_hosts", root.joinToString(","))
        }
        edit.apply()
        val state = State.prefs(this)!!.getString("state", "STOPPED")
        if (state != "STOPPED" && !state!!.startsWith("ERROR_"))
            startService(Intent(this, TailService::class.java).setAction(TailService.ACTION_APPLY_ACCESS))
        render()
    }

    private fun renderAuthorizedHosts(shell: TreeSet<String?>, root: TreeSet<String?>) {
        authorizedHostsList!!.removeAllViews()
        val all = TreeSet<String?>(shell)
        all.addAll(root)
        if (all.isEmpty()) {
            authorizedHostsList!!.addView(
                note(getString(R.string.no_authorized_hosts), 14).apply {
                    setGravity(Gravity.CENTER_HORIZONTAL)
                    setPadding(0, dp(12), 0, dp(14))
                },
                LayoutParams(-1, -2),
            )
            return
        }
        var first = true
        for (host in all) {
            if (!first) authorizedHostsList!!.addView(divider())
            first = false
            val content = LinearLayout(this)
            content.setOrientation(LinearLayout.VERTICAL)
            val address = text(host, 15)
            address.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            address.setPadding(0, dp(10), 0, 0)
            content.addView(address)
            val shellAccess = switchRow()
            shellAccess.setText(R.string.shell_access)
            shellAccess.setChecked(shell.contains(host))
            shellAccess.isEnabled = !TailService.running
            shellAccess.setOnCheckedChangeListener(
                OnCheckedChangeListener { button: CompoundButton?, checked: Boolean ->
                    setHostAccess(host, "shell_hosts", checked)
                },
            )
            content.addView(shellAccess, LayoutParams(-1, -2))
            val rootAccess = switchRow()
            rootAccess.setText(R.string.root_access)
            rootAccess.setChecked(root.contains(host))
            rootAccess.isEnabled = !TailService.running
            rootAccess.setOnCheckedChangeListener(
                OnCheckedChangeListener { button: CompoundButton?, checked: Boolean ->
                    if (checked) confirmRootAccess(host) {
                        setHostAccess(host, "allowed_hosts", true)
                    } else setHostAccess(host, "allowed_hosts", false)
                },
            )
            content.addView(rootAccess, LayoutParams(-1, -2))
            authorizedHostsList!!.addView(content, LayoutParams(-1, -2))
        }
    }

    private fun hostSet(saved: String?): TreeSet<String?> {
        val hosts = TreeSet<String?>()
        if (saved != null)
            for (item in TextCompatibility.split(saved, ",")) if (!TextCompatibility.isBlank(item))
                hosts.add(item)
        return hosts
    }

    private fun currentUserId(): Int {
        return Process.myUid() / 100000
    }

    private fun userLabel(handle: UserHandle): String? {
        val id = handle.hashCode()
        if (id == currentUserId()) return getString(R.string.current_user, id)
        val badged =
            getPackageManager().getUserBadgedLabel(getString(R.string.tailscale_profile), handle)
        return getString(R.string.other_user, badged, id)
    }

    private fun availableProfiles(): MutableList<UserHandle?> {
        val profiles =
            ArrayList<UserHandle?>(
                getSystemService<UserManager?>(UserManager::class.java)
                    ?.getUserProfiles()
                    .orEmpty(),
            )
        profiles.sortWith(
            Comparator.comparingInt<UserHandle?>(
                ToIntFunction { profile: UserHandle? ->
                    if (profile.hashCode() == currentUserId()) Int.MIN_VALUE else profile.hashCode()
                },
            ),
        )
        return profiles
    }

    private fun userLabel(id: Int): String? {
        for (profile in availableProfiles()) if (profile.hashCode() == id)
            return userLabel(profile!!)
        return getString(R.string.android_user_id, id)
    }

    private class VpnCandidate(userId: Int, ip: String, iface: String) {
        @JvmField val userId: Int
        @JvmField val ip: String
        @JvmField val iface: String

        init {
            this.userId = userId
            this.ip = ip
            this.iface = iface
        }
    }

    private fun vpnCandidates(detail: String): MutableList<MainActivity.VpnCandidate?> {
        val candidates = ArrayList<MainActivity.VpnCandidate?>()
        val fields = detail.split("\\t".toRegex()).toTypedArray()
        for (i in 1 until fields.size) {
            val values = fields[i].split(",".toRegex()).toTypedArray()
            if (
                values.size != 3 ||
                    !values[0].matches("[0-9]{1,5}".toRegex()) ||
                    !values[1].matches(
                        "100\\.(6[4-9]|[78][0-9]|9[0-9]|1[01][0-9]|12[0-7])\\.[0-9]{1,3}\\.[0-9]{1,3}"
                            .toRegex(),
                    ) ||
                    !values[2].matches("[A-Za-z0-9_.-]{1,15}".toRegex())
            )
                continue
            try {
                candidates.add(MainActivity.VpnCandidate(values[0].toInt(), values[1], values[2]))
            } catch (ignored: NumberFormatException) {}
        }
        return candidates
    }

    private fun selectTailscaleUser(id: Int) {
        val preferences = getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (preferences.getInt("tailscale_user", currentUserId()) == id) return
        preferences.edit().putInt("tailscale_user", id).apply()
        val state = State.prefs(this)!!.getString("state", "STOPPED")
        if (State.isBackendActive(state))
            startService(Intent(this, TailService::class.java).setAction("RESTART"))
        render()
    }

    private fun renderVpnCandidates(code: String, detail: String) {
        val candidates = vpnCandidates(detail)
        val visible: Boolean = code.startsWith("WAITING_") && !candidates.isEmpty()
        vpnCandidatesCard!!.setVisibility(if (visible) View.VISIBLE else View.GONE)
        if (!visible) return
        val selected =
            getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getInt("tailscale_user", currentUserId())
        vpnCandidatesTitle!!.setText(
            getResources()
                .getQuantityString(
                    R.plurals.vpn_candidates_found,
                    candidates.size,
                    candidates.size,
                ),
        )
        vpnCandidatesMessage!!.setText(
            if (code == "WAITING_MULTIPLE_TAILSCALE") R.string.vpn_candidates_same_user
            else R.string.vpn_candidates_choose,
        )
        vpnCandidatesList!!.removeAllViews()
        for (candidate in candidates) {
            val row = MaterialCardView(this)
            val rowParams = LayoutParams(-1, -2)
            rowParams.topMargin = dp(8)
            row.radius = dp(16).toFloat()
            row.cardElevation = 0f
            row.setCardBackgroundColor(color(row, M.colorSurface))
            row.setClickable(candidate!!.userId != selected)
            row.setFocusable(candidate!!.userId != selected)
            row.setStrokeWidth(dp(if (candidate!!.userId == selected) 2 else 1))
            row.setStrokeColor(
                MaterialColors.getColor(
                    row,
                    if (candidate!!.userId == selected) androidx.appcompat.R.attr.colorPrimary
                    else com.google.android.material.R.attr.colorOutline,
                ),
            )
            val rowContent = LinearLayout(this)
            rowContent.setOrientation(LinearLayout.HORIZONTAL)
            rowContent.setGravity(Gravity.CENTER_VERTICAL)
            rowContent.setPadding(dp(16), dp(10), dp(12), dp(10))
            val icon = ImageView(this)
            icon.setImageResource(R.drawable.ic_shield)
            icon.setColorFilter(
                MaterialColors.getColor(icon, androidx.appcompat.R.attr.colorPrimary),
            )
            rowContent.addView(icon, LayoutParams(dp(32), dp(32)))
            val labels = LinearLayout(this)
            labels.setOrientation(LinearLayout.VERTICAL)
            labels.setPadding(dp(12), 0, dp(8), 0)
            val name = text(userLabel(candidate!!.userId), 15)
            name.setTypeface(medium())
            labels.addView(name)
            val network = note(candidate!!.ip + "  ·  " + candidate!!.iface, 13)
            network.setTypeface(Typeface.MONOSPACE)
            network.setPadding(0, dp(2), 0, 0)
            labels.addView(network)
            rowContent.addView(labels, LayoutParams(0, -2, 1f))
            val choice = Chip(this)
            choice.setText(
                if (candidate!!.userId == selected) R.string.vpn_candidate_selected
                else R.string.vpn_candidate_use,
            )
            choice.setCheckable(false)
            choice.setClickable(false)
            rowContent.addView(choice)
            row.addView(rowContent)
            if (candidate!!.userId != selected)
                row.setOnClickListener(
                    android.view.View.OnClickListener { v: View? ->
                        selectTailscaleUser(candidate!!.userId)
                    },
                )
            vpnCandidatesList!!.addView(row, rowParams)
        }
    }

    private fun showVpnUserDialog() {
        val profiles = availableProfiles()
        val detected = vpnCandidates(State.prefs(this)!!.getString("detail", "")!!)
        val labels =
            profiles
                .stream()
                .map<String?> { profile: UserHandle? ->
                    val label = userLabel(profile!!)
                    for (candidate in detected) if (candidate!!.userId == profile.hashCode())
                        return@map label + "\n" + candidate!!.ip + "  ·  " + candidate!!.iface
                    label
                }
                .toArray { size -> arrayOfNulls<String>(size) }
        val selected =
            getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getInt("tailscale_user", currentUserId())
        var checked: Int = 0
        for (i in profiles.indices) if (profiles.get(i).hashCode() == selected) checked = i
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.choose_tailscale_user)
            .setSingleChoiceItems(
                labels,
                checked,
                android.content.DialogInterface.OnClickListener {
                    dialog: DialogInterface?,
                    index: Int ->
                    val id = profiles.get(index).hashCode()
                    dialog!!.dismiss()
                    selectTailscaleUser(id)
                },
            )
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun render() {
        val code = State.prefs(this)!!.getString("state", "STOPPED").orEmpty()
        val detail = State.prefs(this)!!.getString("detail", "")
        val accessUpdate = TailService.accessUpdate
        val active: Boolean = code == "LISTENING"
        val busy: Boolean = code == "STARTING" || code == "RETRYING" || code == "STOPPING"
        val backend = State.isBackendActive(code)
        status!!.setText(if (accessUpdate != null) R.string.state_applying_access else State.label(code))
        badge!!.setText(R.string.technical)
        val icon: Int =
            if (active) R.drawable.ic_shield
            else (if (code.startsWith("ERROR_")) R.drawable.ic_error else R.drawable.ic_clock)
        shield!!.setImageResource(icon)
        badge!!.setChipIconResource(icon)
        rootState!!.setText(
            when {
                rootAvailable -> R.string.root_allowed
                rootCheckInFlight -> R.string.root_checking
                code == "ERROR_ROOT" || nextRootCheckAt > 0 -> R.string.state_root
                else -> R.string.root_checking
            },
        )
        val color =
            MaterialColors.getColor(
                requireNotNull(shield),
                if (code.startsWith("ERROR_")) android.R.attr.colorError
                else androidx.appcompat.R.attr.colorPrimary,
            )
        shield!!.setColorFilter(color)
        applyHeroTone(if (code.startsWith("ERROR_")) 2 else if (active) 1 else 0)
        progress!!.setVisibility(if (busy || accessUpdate != null) View.VISIBLE else View.GONE)
        val selectedUser =
            getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getInt("tailscale_user", currentUserId())
        val checkAge: Long =
            SystemClock.elapsedRealtime() - State.prefs(this)!!.getLong("network_time", 0)
        val checked: Boolean =
            State.prefs(this)!!.getInt("network_user", -1) == selectedUser &&
                checkAge >= 0 &&
                checkAge < 45000
        var result: String? =
            if (checked) State.prefs(this)!!.getString("network_state", "") else ""
        val vpnFields = detail!!.split("\t".toRegex()).toTypedArray()
        val selectedMatches: Boolean =
            !active || (vpnFields.size >= 3 && selectedUser.toString() == vpnFields[2])
        if (!checked && active && vpnFields.size >= 3 && selectedUser.toString() == vpnFields[2])
            result = "READY"
        if (!selectedMatches) result = "MISMATCH"
        else if (code == "WAITING_SELECTED_USER") result = "OTHER_USER"
        else if (code == "WAITING_TAILSCALE") result = "UNAVAILABLE"
        else if (code == "WAITING_NETWORK_INSPECTION") result = "INSPECTION_ERROR"
        val checkLabel: Int =
            when (result) {
                "READY" -> R.string.network_verified
                "OTHER_USER" -> R.string.network_other_user
                "MISMATCH" -> R.string.network_mismatch
                "MULTIPLE" -> R.string.state_multiple_tailscale
                "UNAVAILABLE" -> R.string.network_not_connected
                "INSPECTION_ERROR" -> R.string.state_network_inspection
                else -> R.string.network_unverified
            }
        networkUser!!.setText(
            getString(R.string.network_user_status, userLabel(selectedUser),
                getString(if (accessUpdate != null) R.string.state_applying_access else checkLabel)),
        )
        renderDiagnostics(code, detail, checkLabel)
        verifyNetwork!!.setEnabled(!TailService.running)
        val host = (accessUpdate?.detail ?: detail.orEmpty()).substringBefore('\t')
        endpoint!!.setText(if ((active || accessUpdate != null) && host.isNotBlank()) "adb connect $host" else "—")
        copy!!.setEnabled(accessUpdate == null && active && selectedMatches)
        val endpointFields = detail!!.split("\t".toRegex()).toTypedArray()
        companionCopy!!.setEnabled(
            accessUpdate == null && active &&
                selectedMatches &&
                endpointFields.size >= 5 &&
                endpointFields[4].matches("[1-9][0-9]{3,4}".toRegex()),
        )
        start!!.setEnabled(!TailService.running && !busy && !backend)
        stop!!.setEnabled(!TailService.running && backend)
        forceStart.visibility = if (canForceCompatStart()) View.VISIBLE else View.GONE
        port!!.setEnabled(!TailService.running && !backend)
        requirePairedKey.isEnabled = !TailService.running && !busy && !backend &&
            code != "AUTO_STARTING"
        renderVpnCandidates(code, detail!!)
        val peer = accessUpdate?.peer ?: State.prefs(this)!!.getString("peer", "")
        val accessPreferences = getSharedPreferences("settings", Context.MODE_PRIVATE)
        val shellHosts = hostSet(accessPreferences.getString("shell_hosts", ""))
        val rootHosts = hostSet(accessPreferences.getString("allowed_hosts", ""))
        val shellAllowed = shellHosts.contains(peer)
        val peerAllowed = rootHosts.contains(peer)
        peerState!!.setText(
            if (peer == null || TextCompatibility.isBlank(peer)) "—"
            else
                (peer +
                    "  ·  " +
                    getString(
                        if (peerAllowed) R.string.root_enabled
                        else if (shellAllowed) R.string.shell_only else R.string.shell_pending,
                    )),
        )
        renderingAccess = true
        shellToggle!!.setChecked(shellAllowed)
        rootToggle!!.setChecked(peerAllowed)
        renderingAccess = false
        val havePeer: Boolean = peer != null && !TextCompatibility.isBlank(peer)
        shellToggle!!.setEnabled(havePeer && !TailService.running)
        rootToggle!!.setEnabled(havePeer && !TailService.running)
        renderAuthorizedHosts(shellHosts, rootHosts)
        if (vpnUser != null) {
            val selected =
                getSharedPreferences("settings", Context.MODE_PRIVATE)
                    .getInt("tailscale_user", currentUserId())
            vpnUser!!.setText(userLabel(selected))
            vpnUser!!.setEnabled(!TailService.running && !busy)
        }
        badge!!.setOnClickListener(
            android.view.View.OnClickListener { v: View? ->
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.technical)
                    .setMessage(
                        buildString {
                            if (code == "ERROR_ROOT") {
                                append(getString(R.string.root_details_guidance))
                                append("\n\n")
                            }
                            append(code)
                            if (!detail.isNullOrBlank()) append("\n\n").append(detail)
                        },
                    )
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
                    .findViewById<android.widget.TextView>(android.R.id.message)
                    ?.apply {
                        setTextIsSelectable(true)
                        setLineSpacing(dp(4).toFloat(), 1f)
                    }
            },
        )
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            receiver,
            IntentFilter(State.ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        registered = true
        statusRefresh =
            StatusRefreshLoop(
                snapshot = {
                    val state = State.prefs(this)!!
                    listOf(
                        state.getString("state", null),
                        state.getString("detail", null),
                        state.getString("peer", null),
                    )
                },
                refresh = {
                    if (rootAvailable && !TailService.running)
                        TailService.refreshState(getApplicationContext())
                    runOnUiThread {
                        if (statusRefresh != null && !isFinishing) render()
                    }
                },
            )
        requestRoot()
        statusRefresh!!.changed()
        render()
    }

    override fun onStop() {
        stoppedDuringRootCheck = rootCheckInFlight
        root.removeCallbacks(retryRoot)
        if (registered) {
            unregisterReceiver(receiver)
            registered = false
        }
        if (statusRefresh != null) {
            statusRefresh!!.close()
            statusRefresh = null
        }
        super.onStop()
    }

    private fun dp(value: Int): Int {
        return Math.round(value * getResources().getDisplayMetrics().density)
    }

    // ---- Shared presentation language ("labelled groups") ----
    // Page: centered column capped at ~640dp. Section label above a quiet filled group.
    // Rows inside groups are separated by hairline dividers instead of nested cards.

    private fun page(): LinearLayout {
        val box = LinearLayout(this)
        box.setOrientation(LinearLayout.VERTICAL)
        box.setPadding(gutter, dp(8), gutter, dp(28))
        return box
    }

    private fun scroll(): NestedScrollView {
        val view = NestedScrollView(this)
        view.setFillViewport(true)
        return view
    }

    private fun color(view: View, attr: Int): Int = MaterialColors.getColor(view, attr)

    private fun medium(): Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private fun rounded(fill: Int, radius: Int): GradientDrawable {
        val shape = GradientDrawable()
        shape.cornerRadius = radius.toFloat()
        shape.setColor(fill)
        return shape
    }

    private fun overline(value: String?): MaterialTextView {
        val t = MaterialTextView(this)
        t.setText(value)
        t.setTextSize(13f)
        t.setTypeface(medium())
        t.letterSpacing = 0.04f
        t.setTextColor(color(t, androidx.appcompat.R.attr.colorPrimary))
        t.setPadding(dp(4), dp(22), dp(4), dp(8))
        ViewCompat.setAccessibilityHeading(t, true)
        return t
    }

    private fun group(parent: LinearLayout, title: String?): LinearLayout {
        if (title != null) parent.addView(overline(title), LayoutParams(-1, -2))
        val card = MaterialCardView(this, null, M.materialCardViewFilledStyle)
        card.radius = dp(20).toFloat()
        val lp = LayoutParams(-1, -2)
        if (title == null) lp.topMargin = dp(14)
        parent.addView(card, lp)
        val inside = LinearLayout(this)
        inside.setOrientation(LinearLayout.VERTICAL)
        inside.setPadding(dp(16), dp(2), dp(16), dp(10))
        card.addView(inside)
        return inside
    }

    private fun applyHeroTone(tone: Int) {
        val card = hero ?: return
        val background = when (tone) {
            2 -> M.colorErrorContainer
            1 -> M.colorPrimaryContainer
            else -> M.colorSecondaryContainer
        }
        // Tinted surface + accent outline instead of a full-strength container fill, so the
        // primary/outlined buttons and disabled labels inside the panel stay legible.
        val accent = when (tone) {
            // Material's theme-aware error role (dark red in light, light pink in dark);
            // the framework android:colorError is a fixed orange that fails contrast on the light tint.
            2 -> color(card, androidx.appcompat.R.attr.colorError)
            1 -> color(card, androidx.appcompat.R.attr.colorPrimary)
            else -> color(card, M.colorOnSurface)
        }
        card.setCardBackgroundColor(
            ColorUtils.blendARGB(color(card, M.colorSurface), color(card, background), 0.42f),
        )
        card.strokeWidth = if (tone == 0) 0 else dp(1)
        card.setStrokeColor(ColorUtils.setAlphaComponent(accent, 0x73))
        status?.setTextColor(accent)
    }

    private fun text(value: String?, size: Int): MaterialTextView {
        val t = MaterialTextView(this)
        t.setText(value)
        t.setTextSize(size.toFloat())
        t.setLineSpacing(0f, 1.15f)
        t.setPadding(0, dp(4), 0, dp(4))
        return t
    }

    private fun note(value: String?, size: Int): MaterialTextView {
        val t = text(value, size)
        t.setTextColor(color(t, M.colorOnSurfaceVariant))
        t.setLineSpacing(0f, 1.25f)
        t.setPadding(0, dp(2), 0, dp(10))
        return t
    }

    private fun divider(): View {
        val line = View(this)
        line.setBackgroundColor(color(line, M.colorOutlineVariant))
        line.setLayoutParams(
            LayoutParams(-1, Math.max(1, dp(1))).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            },
        )
        return line
    }

    private fun switchRow(): MaterialSwitch {
        val s = MaterialSwitch(this)
        s.setTextSize(15f)
        s.minHeight = dp(52)
        s.setPadding(0, dp(4), 0, dp(4))
        s.setSwitchPadding(dp(16))
        return s
    }

    /** Full-width action with natural height so long or large-scaled labels wrap instead of clipping. */
    private fun action(): LayoutParams {
        val lp = LayoutParams(-1, -2)
        lp.topMargin = dp(6)
        lp.bottomMargin = dp(6)
        return lp
    }

    /** Text-button row: pulled left by the button's 12dp inner padding so labels align with body text. */
    private fun spacedAction(): LayoutParams {
        val lp = LayoutParams(-1, -2)
        lp.topMargin = dp(2)
        lp.bottomMargin = dp(2)
        lp.marginStart = -dp(12)
        return lp
    }

    private fun tonal(b: MaterialButton) {
        val disabled = color(b, M.colorOnSurface)
        val states = arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf())
        b.backgroundTintList = ColorStateList(
            states,
            intArrayOf(ColorUtils.setAlphaComponent(disabled, 31), color(b, M.colorSecondaryContainer)),
        )
        b.setTextColor(
            ColorStateList(
                states,
                intArrayOf(ColorUtils.setAlphaComponent(disabled, 97), color(b, M.colorOnSecondaryContainer)),
            ),
        )
    }

    private fun button(label: Int, action: Runnable, styleAttr: Int = 0): MaterialButton {
        val b =
            if (styleAttr == 0) MaterialButton(this) else MaterialButton(this, null, styleAttr)
        b.setText(label)
        b.minHeight = dp(52)
        b.setOnClickListener(android.view.View.OnClickListener { v: View? -> action.run() })
        return b
    }

    companion object {
        private const val ROOT_RETRY_DELAY_MS = 5_000L
        private var rootCheckInFlight = false
        private var nextRootCheckAt = 0L
        @Volatile private var rootAvailable: Boolean = false

        internal fun confirmRoot() {
            rootAvailable = true
        }
    }
}
