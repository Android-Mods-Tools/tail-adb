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
import android.database.ContentObserver
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import androidx.core.content.edit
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
    private lateinit var autoDisableWirelessAdb: MaterialSwitch
    private lateinit var wirelessStatus: MaterialTextView
    private lateinit var toggleWirelessAdb: MaterialButton
    private lateinit var checkWirelessAdb: MaterialButton
    @Volatile private var refreshWirelessAdb = true
    private var wasListening = false
    private val wirelessObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refreshWirelessAdb = true
            statusRefresh?.changed()
        }
    }
    private var hero: MaterialCardView? = null
    private var gutter: Int = 0
    private var registered: Boolean = false
    private var renderingAccess: Boolean = false
    private var statusRefresh: StatusRefreshLoop<StatusPoll?>? = null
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
        BootReceiver.rememberFirstLaunch(this)
        val config = getResources().getConfiguration()
        // 横長の画面ではスクロール領域の高さを確保するためナビゲーションを横に置く。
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
        saved?.getString("portInput")?.let { port?.setText(it) }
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
                if (item.itemId == 2) {
                    val busy = TailService.running || State.isBusy(State.backend(this).code)
                    renderAuthorizedHosts(authorizedHosts(), !busy)
                }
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
        outState.putString("portInput", port?.text?.toString())
        outState.putInt("settingsOffset", settingsScroll?.scrollY ?: 0)
    }

    private fun buildConnection() {
        // 現在の状態と待受操作を同じカードに表示する。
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
                    copyableEndpoint(false)?.let { value ->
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
                    copyableEndpoint(true)?.let { endpoint ->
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
                        val peer = State.backend(this).singlePeer ?: return@OnCheckedChangeListener
                        confirmRootAccess(peer) { setHostAccess(peer, "allowed_hosts", true) }
                    } else {
                        setCurrentPeerAccess("allowed_hosts", false)
                    }
                }
            },
        )
        access.addView(rootToggle, LayoutParams(-1, -2))
        buildWirelessAdb()
        buildIdleGuard()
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

    private fun buildWirelessAdb() {
        val panel = group(requireNotNull(connection), getString(R.string.wireless_adb))
        wirelessStatus = text("", 16).apply {
            typeface = medium()
            setPadding(0, dp(12), 0, dp(4))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        panel.addView(wirelessStatus)
        panel.addView(note(getString(R.string.wireless_adb_hint), 13))
        toggleWirelessAdb = button(R.string.wireless_adb_enable, Runnable {
            val action = if (State.wirelessAdb == WirelessAdbState.ENABLED)
                TailService.ACTION_DISABLE_WIRELESS_ADB else TailService.ACTION_ENABLE_WIRELESS_ADB
            startService(Intent(this, TailService::class.java).setAction(action))
        })
        tonal(toggleWirelessAdb)
        panel.addView(toggleWirelessAdb, action())
        checkWirelessAdb = button(R.string.wireless_adb_check, Runnable {
            startService(Intent(this, TailService::class.java).setAction(TailService.ACTION_CHECK_WIRELESS_ADB))
        }, androidx.appcompat.R.attr.borderlessButtonStyle)
        panel.addView(checkWirelessAdb, spacedAction())
    }

    private fun buildIdleGuard() {
        val panel = group(connection!!, getString(R.string.idle_guard_title))
        panel.addView(note(getString(R.string.idle_guard_description), 13).apply { setPadding(0, dp(12), 0, dp(4)) })
        panel.addView(
            button(R.string.idle_guard_open, Runnable { openIdleGuard() }).also { tonal(it) },
            action(),
        )
        panel.addView(
            button(
                R.string.idle_guard_copy,
                Runnable { copyIdleGuardLink() },
                androidx.appcompat.R.attr.borderlessButtonStyle,
            ),
            spacedAction(),
        )
    }

    private fun openIdleGuard() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(IDLE_GUARD_URL)))
        } catch (_: ActivityNotFoundException) {
            copyIdleGuardLink()
        }
    }

    private fun copyIdleGuardLink() {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("ADB Idle Guard", IDLE_GUARD_URL))
        Toast.makeText(this, R.string.idle_guard_copied, Toast.LENGTH_SHORT).show()
    }

    private fun copyableEndpoint(companion: Boolean): String? =
        if (TailService.applyingAccess) null else State.backend(this).copyableEndpoint(selectedUser(), companion)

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

    private fun diagnosticState() =
        State.diagnosticState(State.prefs(this).getString("diagnostic_state", null), TailService.checking)

    private fun canForceCompatStart(backend: BackendStatus = State.backend(this)): Boolean =
        State.canForceCompatStart(backend.code, backend.detail, diagnosticState(), TailService.running)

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
        // 操作に必要な root 権限の状態を先頭に置く。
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
        autoDisableWirelessAdb = switchRow().apply {
            setText(R.string.auto_disable_wireless_adb)
            isChecked = preferences.getBoolean(TailService.AUTO_DISABLE_WIRELESS_ADB, true)
            setOnCheckedChangeListener { _, checked ->
                preferences.edit { putBoolean(TailService.AUTO_DISABLE_WIRELESS_ADB, checked) }
                if (State.isBackendActive(State.backend(this@MainActivity).code)) {
                    startService(Intent(this@MainActivity, TailService::class.java).setAction(TailService.ACTION_RESTART))
                }
            }
        }
        startup.addView(autoDisableWirelessAdb, LayoutParams(-1, -2))
        startup.addView(note(getString(R.string.auto_disable_wireless_adb_explanation), 13))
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
                    val labels = AppLanguages.buildLabels(getString(R.string.system_language))
                    val currentIndex =
                        AppLanguages.selectedIndex(
                            AppCompatDelegate.getApplicationLocales().toLanguageTags(),
                        )
                    MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.choose_language)
                        .setSingleChoiceItems(
                            labels,
                            currentIndex,
                            DialogInterface.OnClickListener { dialog: DialogInterface?, index: Int ->
                                dialog?.dismiss()
                                AppCompatDelegate.setApplicationLocales(
                                    LocaleListCompat.forLanguageTags(AppLanguages.tagForIndex(index)),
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
                openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            }).also { tonal(it) },
            action(),
        )
        androidPairing.addView(note(getString(R.string.developer_options_guide), 13))
        androidPairing.addView(
            button(R.string.about_phone, Runnable {
                openSettings(Settings.ACTION_DEVICE_INFO_SETTINGS)
            }, androidx.appcompat.R.attr.borderlessButtonStyle),
            spacedAction(),
        )
    }

    private fun openSettings(action: String) {
        try {
            startActivity(Intent(action))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: SecurityException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun renderDiagnostics(code: String, detail: String, networkLabel: Int) {
        val prefs = State.prefs(this)
        val diagnosticResult =
            when (if (code == "ERROR_ROOT" || code == "ERROR_AUTO_ROOT") "ERROR_ROOT" else diagnosticState()) {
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
        if (!registered || State.rootAvailable || rootCheckInFlight || TailService.running) return
        val delay = nextRootCheckAt - SystemClock.elapsedRealtime()
        if (delay > 0) {
            // 許可ダイアログから戻った直後に再び要求しない。
            if (!stoppedDuringRootCheck) root.postDelayed(retryRoot, delay)
            return
        }
        rootCheckInFlight = true
        rootState!!.setText(R.string.root_checking)
        TailService.checkRoot(applicationContext) {
            rootCheckInFlight = false
            nextRootCheckAt = if (State.rootAvailable) 0L else SystemClock.elapsedRealtime() + ROOT_RETRY_DELAY_MS
            if (registered) render()
        }
    }

    private fun setCurrentPeerAccess(preference: String, allowed: Boolean) {
        val peer = State.backend(this).singlePeer ?: return
        setHostAccess(peer, preference, allowed)
    }

    private fun confirmRootAccess(peer: String?, grant: () -> Unit) {
        // 許可の確認中は保存済みの状態に戻す。
        render()
        if (peer == null || TextCompatibility.isBlank(peer)) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.root_access_confirm_title)
            .setMessage(getString(R.string.root_access_confirm_message, peer))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.root_access_confirm_button) { _, _ -> grant() }
            .show()
    }

    private var savedShell: String? = null
    private var savedRoot: String? = null
    private var cachedHosts = AuthorizedHosts(emptySet(), emptySet())
    private var renderedHosts: AuthorizedHosts? = null
    private var hostsEnabled = false
    private val hostRows = mutableMapOf<String, HostRow>()

    private fun authorizedHosts(): AuthorizedHosts {
        val preferences = getSharedPreferences("settings", Context.MODE_PRIVATE)
        val shell = preferences.getString("shell_hosts", "").orEmpty()
        val root = preferences.getString("allowed_hosts", "").orEmpty()
        if (shell != savedShell || root != savedRoot) {
            cachedHosts = AuthorizedHosts.parse(shell, root)
            savedShell = shell
            savedRoot = root
        }
        return cachedHosts
    }

    private fun setHostAccess(peer: String, preference: String, allowed: Boolean) {
        val next = authorizedHosts().change(peer, preference == "allowed_hosts", allowed)
        if (next == null) {
            Toast.makeText(this, getString(R.string.host_limit, MAX_ALLOWED_HOSTS), Toast.LENGTH_LONG).show()
            render()
            return
        }
        getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putString("shell_hosts", next.shell.joinToString(","))
            .putString("allowed_hosts", next.root.joinToString(","))
            .apply()
        val state = State.backend(this).code
        if (state != "STOPPED" && !state.startsWith("ERROR_"))
            startService(Intent(this, TailService::class.java).setAction(TailService.ACTION_APPLY_ACCESS))
        render()
    }

    private inner class HostRow(val host: String) {
        val content = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        val separator = divider()
        val shell = switchRow()
        val rootAccess = switchRow()

        init {
            content.addView(separator)
            content.addView(text(host, 15).apply {
                setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                setPadding(0, dp(10), 0, 0)
            })
            shell.setText(R.string.shell_access)
            shell.setOnCheckedChangeListener { _, checked ->
                if (!renderingAccess) setHostAccess(host, "shell_hosts", checked)
            }
            rootAccess.setText(R.string.root_access)
            rootAccess.setOnCheckedChangeListener { button, checked ->
                if (renderingAccess) return@setOnCheckedChangeListener
                if (checked) {
                    // 確認を取り消しても再利用中の行に未確定の許可を残さない。
                    renderingAccess = true
                    button.isChecked = false
                    renderingAccess = false
                    confirmRootAccess(host) { setHostAccess(host, "allowed_hosts", true) }
                } else setHostAccess(host, "allowed_hosts", false)
            }
            content.addView(shell, LayoutParams(-1, -2))
            content.addView(rootAccess, LayoutParams(-1, -2))
        }
    }

    private fun renderPeerAccess(status: BackendStatus, hosts: AuthorizedHosts, enabled: Boolean) {
        val peer = status.singlePeer
        val shellAllowed = peer != null && peer in hosts.shell
        val rootAllowed = peer != null && peer in hosts.root
        val access = when (status.peerAccess) {
            "ROOT" -> R.string.root_enabled
            "SHELL" -> R.string.shell_only
            "PENDING" -> R.string.shell_pending
            else -> when {
                rootAllowed -> R.string.root_enabled
                shellAllowed -> R.string.shell_only
                else -> R.string.shell_pending
            }
        }
        val multiple = status.peers.size > 1
        peerState!!.text = when {
            multiple -> buildString {
                appendLine(status.peers.joinToString("\n"))
                appendLine(getString(access))
                append(getString(R.string.settings)).append(" → ").append(getString(R.string.authorized_hosts))
            }
            peer != null -> "$peer  ·  ${getString(access)}"
            else -> "—"
        }
        renderingAccess = true
        shellToggle!!.isChecked = shellAllowed
        rootToggle!!.isChecked = rootAllowed
        renderingAccess = false
        shellToggle!!.visibility = if (multiple) View.GONE else View.VISIBLE
        rootToggle!!.visibility = if (multiple) View.GONE else View.VISIBLE
        shellToggle!!.isEnabled = peer != null && enabled
        rootToggle!!.isEnabled = peer != null && enabled
    }

    private fun renderAuthorizedHosts(hosts: AuthorizedHosts, enabled: Boolean) {
        if (settingsScroll?.visibility != View.VISIBLE) return
        if (renderedHosts == hosts && hostsEnabled == enabled) return
        val list = requireNotNull(authorizedHostsList)
        for (host in hostRows.keys - hosts.addresses) list.removeView(hostRows.remove(host)?.content)
        if (hosts.addresses.isEmpty()) {
            if (list.childCount == 0) list.addView(
                note(getString(R.string.no_authorized_hosts), 14).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, dp(12), 0, dp(14))
                }, LayoutParams(-1, -2),
            )
        } else {
            if (hostRows.isEmpty() && list.childCount > 0) list.removeViewAt(0)
            renderingAccess = true
            try {
                hosts.addresses.forEachIndexed { index, host ->
                    val row = hostRows.getOrPut(host) {
                        HostRow(host).also { list.addView(it.content, index, LayoutParams(-1, -2)) }
                    }
                    row.separator.visibility = if (index == 0) View.GONE else View.VISIBLE
                    row.shell.isChecked = host in hosts.shell
                    row.rootAccess.isChecked = host in hosts.root
                    row.shell.isEnabled = enabled
                    row.rootAccess.isEnabled = enabled
                }
            } finally {
                renderingAccess = false
            }
        }
        renderedHosts = hosts
        hostsEnabled = enabled
    }

    private fun currentUserId(): Int {
        return Process.myUid() / 100000
    }

    private fun selectedUser() = getSharedPreferences("settings", Context.MODE_PRIVATE)
        .getInt("tailscale_user", currentUserId())

    private fun userLabel(handle: UserHandle): String {
        val id = handle.hashCode()
        if (id == currentUserId()) return getString(R.string.current_user, id)
        val badged = packageManager.getUserBadgedLabel(getString(R.string.tailscale_profile), handle)
        return getString(R.string.other_user, badged, id)
    }

    private fun availableProfiles(): List<UserHandle> {
        val current = currentUserId()
        return getSystemService(UserManager::class.java)?.userProfiles.orEmpty()
            .sortedBy { if (it.hashCode() == current) Int.MIN_VALUE else it.hashCode() }
    }

    private data class VpnCandidate(val userId: Int, val ip: String, val iface: String)

    private fun vpnCandidates(backend: BackendStatus): List<VpnCandidate> {
        if (!backend.code.startsWith("WAITING_")) return emptyList()
        return backend.fields.drop(1).mapNotNull { entry ->
            val values = entry.split(',')
            if (values.size != 3 || !candidateIp.matches(values[1]) || !candidateInterface.matches(values[2]))
                return@mapNotNull null
            val userId = values[0].toIntOrNull() ?: return@mapNotNull null
            if (userId !in 0..21474) return@mapNotNull null
            VpnCandidate(userId, values[1], values[2])
        }
    }

    private fun selectTailscaleUser(id: Int) {
        val state = State.backend(this).code
        if (TailService.running || State.isBusy(state)) return
        val preferences = getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (preferences.getInt("tailscale_user", currentUserId()) == id) return
        preferences.edit().putInt("tailscale_user", id).apply()
        if (State.isBackendActive(state))
            startService(Intent(this, TailService::class.java).setAction(TailService.ACTION_RESTART))
        render()
    }

    private fun renderVpnCandidates(
        backend: BackendStatus,
        selected: Int,
        enabled: Boolean,
        labelFor: (Int) -> String,
    ) {
        val candidates = vpnCandidates(backend)
        vpnCandidatesCard!!.visibility = if (candidates.isEmpty()) View.GONE else View.VISIBLE
        if (candidates.isEmpty()) return
        vpnCandidatesTitle!!.setText(
            getResources()
                .getQuantityString(
                    R.plurals.vpn_candidates_found,
                    candidates.size,
                    candidates.size,
                ),
        )
        vpnCandidatesMessage!!.setText(
            if (backend.code == "WAITING_MULTIPLE_TAILSCALE") R.string.vpn_candidates_same_user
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
            val selectable = enabled && candidate.userId != selected
            row.isEnabled = enabled
            row.isClickable = selectable
            row.isFocusable = selectable
            row.setStrokeWidth(dp(if (candidate.userId == selected) 2 else 1))
            row.setStrokeColor(
                MaterialColors.getColor(
                    row,
                    if (candidate.userId == selected) androidx.appcompat.R.attr.colorPrimary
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
            val name = text(labelFor(candidate.userId), 15)
            name.setTypeface(medium())
            labels.addView(name)
            val network = note(candidate.ip + "  ·  " + candidate.iface, 13)
            network.setTypeface(Typeface.MONOSPACE)
            network.setPadding(0, dp(2), 0, 0)
            labels.addView(network)
            rowContent.addView(labels, LayoutParams(0, -2, 1f))
            val choice = Chip(this)
            choice.setText(
                if (candidate.userId == selected) R.string.vpn_candidate_selected
                else R.string.vpn_candidate_use,
            )
            choice.setCheckable(false)
            choice.setClickable(false)
            choice.isEnabled = enabled
            rowContent.addView(choice)
            row.addView(rowContent)
            if (selectable) row.setOnClickListener { selectTailscaleUser(candidate.userId) }
            vpnCandidatesList!!.addView(row, rowParams)
        }
    }

    private fun showVpnUserDialog() {
        val profiles = availableProfiles()
        val detected = vpnCandidates(State.backend(this))
        val labels = profiles.map { profile ->
            val label = userLabel(profile)
            val candidate = detected.firstOrNull { it.userId == profile.hashCode() }
            if (candidate == null) label else "$label\n${candidate.ip}  ·  ${candidate.iface}"
        }.toTypedArray()
        val selected = selectedUser()
        val checked = profiles.indexOfFirst { it.hashCode() == selected }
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
        val backend = State.backend(this)
        val code = backend.code
        val detail = backend.detail
        val applyingAccess = TailService.applyingAccess
        val active = code == "LISTENING"
        val busy = State.isBusy(code) || TailService.running
        val started = State.isBackendActive(code)
        if (active && !wasListening) refreshWirelessAdb = true
        wasListening = active
        wirelessStatus.setText(when (State.wirelessAdb) {
            WirelessAdbState.ENABLED -> R.string.wireless_adb_enabled
            WirelessAdbState.DISABLED -> R.string.wireless_adb_disabled
            WirelessAdbState.UNKNOWN -> R.string.wireless_adb_unknown
            WirelessAdbState.ERROR -> R.string.wireless_adb_error
        })
        toggleWirelessAdb.setText(
            if (State.wirelessAdb == WirelessAdbState.ENABLED) R.string.wireless_adb_disable
            else R.string.wireless_adb_enable,
        )
        toggleWirelessAdb.isEnabled = !busy && State.rootAvailable
        checkWirelessAdb.isEnabled = !busy
        autoDisableWirelessAdb.isEnabled = !TailService.running && !State.isTransient(code)
        status!!.setText(if (applyingAccess) R.string.state_applying_access else State.label(code))
        badge!!.setText(R.string.technical)
        val icon: Int =
            if (active) R.drawable.ic_shield
            else (if (code.startsWith("ERROR_")) R.drawable.ic_error else R.drawable.ic_clock)
        shield!!.setImageResource(icon)
        badge!!.setChipIconResource(icon)
        rootState!!.setText(
            when {
                code == "ERROR_ROOT" || code == "ERROR_AUTO_ROOT" -> R.string.state_root
                State.rootAvailable -> R.string.root_allowed
                rootCheckInFlight -> R.string.root_checking
                nextRootCheckAt > 0 -> R.string.state_root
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
        progress!!.visibility = if (busy) View.VISIBLE else View.GONE
        val selected = selectedUser()
        val profiles = availableProfiles()
        val labels = mutableMapOf<Int, String>()
        fun labelFor(id: Int): String = labels.getOrPut(id) {
            profiles.firstOrNull { it.hashCode() == id }?.let { userLabel(it) }
                ?: getString(R.string.android_user_id, id)
        }
        val result = backend.networkResult(selected, State.networkResult(this, selected))
        val checkLabel: Int =
            when (result) {
                "READY" -> R.string.network_verified
                "OTHER_USER" -> R.string.network_other_user
                "MISMATCH" -> R.string.network_mismatch
                "MULTIPLE" -> R.string.state_multiple_tailscale
                "UNAVAILABLE" -> R.string.network_not_connected
                "RECOVERY" -> R.string.state_network_recovery
                "INSPECTION_ERROR" -> R.string.state_network_inspection
                else -> R.string.network_unverified
            }
        networkUser!!.setText(
            getString(R.string.network_user_status, labelFor(selected),
                getString(if (applyingAccess) R.string.state_applying_access else checkLabel)),
        )
        renderDiagnostics(code, detail, checkLabel)
        verifyNetwork!!.isEnabled = !busy
        endpoint!!.text = backend.endpoint?.let { "adb connect $it" } ?: "—"
        copy!!.isEnabled = !applyingAccess && backend.copyableEndpoint(selected, false) != null
        companionCopy!!.isEnabled = !applyingAccess && backend.copyableEndpoint(selected, true) != null
        start!!.isEnabled = !busy && !started
        stop!!.isEnabled = !TailService.running && started
        forceStart.visibility = if (canForceCompatStart(backend)) View.VISIBLE else View.GONE
        port!!.isEnabled = !busy && !started
        requirePairedKey.isEnabled = !busy && !started
        renderVpnCandidates(backend, selected, !busy, ::labelFor)
        val hosts = authorizedHosts()
        renderPeerAccess(TailService.updatingPeer ?: backend, hosts, !busy)
        renderAuthorizedHosts(hosts, !busy)
        vpnUser!!.text = labelFor(selected)
        vpnUser!!.isEnabled = !busy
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
                            if (detail.isNotBlank()) append("\n\n").append(detail)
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
        // 表示中だけ変更通知を受け、通常の状態照会では settings を起動しない。
        refreshWirelessAdb = true
        try {
            contentResolver.registerContentObserver(
                Settings.Global.getUriFor("adb_wifi_enabled"), false, wirelessObserver,
            )
        } catch (_: SecurityException) {
            // 設定の監視が制限された端末でも、画面表示時と手動操作時の照会は続ける。
        }
        statusRefresh =
            StatusRefreshLoop(
                snapshot = { State.backend(this) },
                refresh = { TailService.poll(applicationContext, refreshWirelessAdb) },
                dispatch = { update -> runOnUiThread { update() } },
                commit = { result ->
                    if (registered && !isFinishing && !isDestroyed &&
                        result != null && TailService.commitPoll(applicationContext, result)) {
                        render()
                        if (result.result.wirelessAdb != null) refreshWirelessAdb = false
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
            contentResolver.unregisterContentObserver(wirelessObserver)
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

    // ページ幅を約 640dp に抑え、グループ内の行は細い区切り線で分ける。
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
        // 薄い背景とテーマの強調色を使い、無効なボタンも読み取れるようにする。
        val accent = when (tone) {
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

    /** 長いラベルも折り返せるように高さを内容に合わせる。 */
    private fun action(): LayoutParams {
        val lp = LayoutParams(-1, -2)
        lp.topMargin = dp(6)
        lp.bottomMargin = dp(6)
        return lp
    }

    /** ボタンの内側の余白を相殺して本文の先頭に合わせる。 */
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
        private const val IDLE_GUARD_URL = "https://github.com/Android-Mods-Tools/adb-idle-guard"
        private const val ROOT_RETRY_DELAY_MS = 5_000L
        private var rootCheckInFlight = false
        private var nextRootCheckAt = 0L
        private val candidateIp = Regex("""100\.(?:6[4-9]|[78][0-9]|9[0-9]|1[01][0-9]|12[0-7])\.[0-9]{1,3}\.[0-9]{1,3}""")
        private val candidateInterface = Regex("[A-Za-z0-9_.-]{1,15}")
    }
}

/**
 * アプリ内言語ピッカーで提供するロケール定義と、現在の言語タグの照合ロジック。
 */
internal object AppLanguages {
    /** システム既定を除く 10 言語の (BCP 47 タグ, ネイティブ表記) 一覧。 */
    val entries: List<Pair<String, String>> =
        listOf(
            "en" to "English",
            "ja" to "日本語",
            "ko" to "한국어",
            "zh-CN" to "简体中文",
            "zh-TW" to "繁體中文",
            "ru" to "Русский",
            "pt-BR" to "Português (Brasil)",
            "id" to "Bahasa Indonesia",
            "tr" to "Türkçe",
            "es" to "Español",
        )

    /**
     * 先頭にシステム既定を置いたピッカー選択肢配列（ラベル一覧）を構築する。
     */
    fun buildLabels(systemLanguageLabel: String): Array<String> =
        Array(entries.size + 1) { index ->
            if (index == 0) systemLanguageLabel else entries[index - 1].second
        }

    /**
     * ピッカーの選択インデックスに対応する BCP 47 言語タグ（0 はシステム既定の空文字）を返す。
     */
    fun tagForIndex(index: Int): String =
        if (index in 1..entries.size) entries[index - 1].first else ""

    /**
     * [AppCompatDelegate.getApplicationLocales] の `toLanguageTags()` 文字列から
     * ピッカーの選択インデックス（0 はシステム既定）を判定する。
     * インドネシア語は BCP 47 の `"id"` と Java/Android 旧コードの `"in"` の両方に対応する。
     */
    fun selectedIndex(languageTags: String?): Int {
        val primary =
            languageTags
                ?.split(',')
                ?.firstOrNull()
                ?.trim()
                ?.replace('_', '-')
                ?.lowercase(java.util.Locale.ROOT)
                .orEmpty()
        if (primary.isEmpty()) return 0
        val parts = primary.split('-')
        val canonicalTag =
            when (parts[0]) {
                "en" -> "en"
                "ja" -> "ja"
                "ko" -> "ko"
                "zh" -> {
                    val isTraditional =
                        parts.any { it == "tw" || it == "hk" || it == "mo" || it == "hant" }
                    if (isTraditional) "zh-TW" else "zh-CN"
                }
                "ru" -> "ru"
                "pt" -> "pt-BR"
                // インドネシア語は "id" と旧ロケールコード "in" の両方を受け付ける。
                "id", "in" -> "id"
                "tr" -> "tr"
                "es" -> "es"
                else -> return 0
            }
        val entryIndex = entries.indexOfFirst { it.first == canonicalTag }
        return if (entryIndex >= 0) entryIndex + 1 else 0
    }
}
