package so.xirmo.auto

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import android.view.Gravity
import android.view.View

internal fun whatsappRentUri(): Uri {
    return Uri.Builder().scheme("https").authority("wa.me").appendPath("252710000594")
        .appendQueryParameter("text", "Asc walaal kusoo dhowow shirkada xirmo Data maxaan kaa caawinaa ?")
        .build()
}

internal fun LinearLayout.addNavSections(height: Int): Triple<LinearLayout, LinearLayout, LinearLayout> {
    val left = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    val center = LinearLayout(context).apply { gravity = Gravity.CENTER }
    val right = LinearLayout(context).apply { gravity = Gravity.CENTER }
    addView(left, LinearLayout.LayoutParams(0, height, 1f))
    addView(center, LinearLayout.LayoutParams(context.dp(64), height))
    addView(right, LinearLayout.LayoutParams(0, height, 1f))
    return Triple(left, center, right)
}

class MainActivity : AppCompatActivity() {
    override fun attachBaseContext(base: android.content.Context) { super.attachBaseContext(BigText.wrap(base)) }
    private var bigAt: Boolean? = null
    override fun onUserInteraction() { super.onUserInteraction(); AppLock.touch() }

    private lateinit var content: FrameLayout
    private lateinit var nav: BottomNavigationView
    private lateinit var toolbar: MaterialToolbar
    lateinit var drawer: androidx.drawerlayout.widget.DrawerLayout
    private lateinit var drawerPanel: NestedScrollView
    var insetTop = 0
    var insetBottom = 0
    val currentTab: Int get() = tab

    private var tab = R.id.nav_dashboard
    private var lastTab = -1
    private lateinit var scroll: NestedScrollView
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var fab: ExtendedFloatingActionButton
    private var rentWhatsapp: View? = null
    var historyFilter: String? = null
    var historyQuery = ""
    var dashMore: Boolean
        get() = Prefs(this).dashMore
        set(v) { Prefs(this).dashMore = v }
    var custSeg = "all"
    /** Customer saved a moment ago → shown first and highlighted. */
    var justAdded = ""
    var demoShow: String? = null
    /** Waiting list: select several → send / reject together. */
    var waitSelect = false
    val waitPicked = mutableSetOf<Long>()
    var justAddedAt = 0L
    internal var refreshCustomersInPlace: (() -> Boolean)? = null
    internal var refreshHistoryInPlace: (() -> Boolean)? = null

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 30000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()                 // splash screen (Android 12+ API)
        Crash.install(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()                    // edge-to-edge: app-ku wuxuu buuxiyaa shaashadda oo dhan
        C.init(this)
        if (BuildConfig.DEBUG) intent?.getStringExtra("demo")?.let { Demo.seed(this); demoShow = it }
        if (!Prefs(this).loggedIn) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        if (!Prefs(this).setupDone) startActivity(Intent(this, PermissionsActivity::class.java)) // marka ugu horeysa: hage ogolaanshaha
        AppLock.install(application)
        SavedLogin.tidy(Prefs(this))
        try { Nightly.schedule(this) } catch (_: Throwable) {}
        setContentView(R.layout.activity_main)
        applyScreenBackground()
        content = findViewById(R.id.content)
        nav = findViewById(R.id.nav)
        toolbar = findViewById(R.id.toolbar)
        drawer = findViewById(R.id.drawer)
        drawerPanel = findViewById(R.id.drawerPanel)
        drawer.setScrimColor(alpha(0xFF000000.toInt(), 110))
        toolbar.navigationIcon = ContextCompat.getDrawable(this, R.drawable.ic_menu)?.mutate()?.apply { setTint(C.TEXT) }
        toolbar.setNavigationOnClickListener { buildDrawer(drawerPanel); drawer.openDrawer(androidx.core.view.GravityCompat.START) }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (drawer.isDrawerOpen(androidx.core.view.GravityCompat.START)) drawer.closeDrawers()
                else if (tab != R.id.nav_dashboard) selectTab(R.id.nav_dashboard)
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
            }
        })

        // Status bar-ka → toolbar-ka ayaa hoos u dhaca (edge-to-edge)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            toolbar.setPadding(0, b.top, 0, 0)
            val changed = insetBottom != maxOf(b.bottom, threeButtonNavHeight())
            insetTop = b.top; insetBottom = maxOf(b.bottom, threeButtonNavHeight())   // bottom bar sits above the phone's navigation buttons
            applyScreenBackground()
            if (changed) v.post { try { refresh() } catch (_: Exception) {} }
            insets
        }

        // Pull-to-refresh + bog scroll ah oo joogto ah
        scroll = NestedScrollView(this).apply { clipToPadding = false; setPadding(0, 0, 0, dp(80)) }
        swipe = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(C.PRIMARY)
            setProgressBackgroundColorSchemeColor(C.CARD)
            addView(scroll)
            setOnRefreshListener {
                SyncManager.syncNow(this@MainActivity)
                QueueManager.kick(this@MainActivity)
                handler.postDelayed({ refresh(); isRefreshing = false }, 1500)
            }
        }
        content.addView(swipe)

        // Badhanka sabaynaya (Extended FAB): dir xirmo gacanta
        fab = ExtendedFloatingActionButton(this).apply {
            text = "Send bundle"
            icon = ContextCompat.getDrawable(context, R.drawable.ic_send)
            isAllCaps = false
            setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); manualSend() }
        }
        content.addView(fab, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END).apply { setMargins(dp(16), dp(16), dp(16), dp(16)) })
        scroll.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { _, _, y, _, oldY ->
            if (y > oldY + 6 && fab.isExtended) fab.shrink() else if (y < oldY - 6 && !fab.isExtended) fab.extend()
        })

        toolbar.inflateMenu(R.menu.top_menu)
        toolbar.menu.findItem(R.id.action_settings).icon?.setTint(C.TEXT)
        toolbar.setOnMenuItemClickListener {
            if (it.itemId == R.id.action_settings) startActivity(Intent(this, SettingsActivity::class.java))
            true
        }
        for (i in 0 until nav.menu.size()) nav.menu.getItem(i).let { it.title = L(it.title.toString()) }
        nav.setOnItemSelectedListener {
            when (it.itemId) {
                R.id.nav_center -> false
                R.id.nav_more -> { buildDrawer(drawerPanel); drawer.openDrawer(androidx.core.view.GravityCompat.START); false }
                else -> { tab = it.itemId; refresh(); true }
            }
        }
        findViewById<View>(R.id.centerFab).setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); manualSend()
        }
        handleIntent(intent)
        SyncManager.start(this)
        SmsReceiver.resumePending(this)
        Updater.check(this, silent = true) { refresh() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i?.getStringExtra("tab") == "waiting") selectTab(R.id.nav_waiting)
        if (i?.getStringExtra("tab") == "history") selectTab(R.id.nav_history)
        if (i?.getBooleanExtra("askPin", false) == true) pinSheet()
        val dId = i?.getLongExtra("decide", -1L) ?: -1L
        if (dId > 0) {
            i?.removeExtra("decide")
            Notif.cancelPayment(this, dId)
            val t = Db.get(this).txn(dId)
            if (t != null && t.status == Status.WAITING) window.decorView.post { openPayment(t) }
            else android.widget.Toast.makeText(this, L("This payment was already handled"), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private var tileBar: LinearLayout? = null
    /** Match the system navigation area to the app bar so rounded screen corners don't show a mismatched color. */
    private fun navIcons(barShown: Boolean) {
        window.navigationBarColor = when {
            !barShown -> C.BG
            else -> 0xFF0A284D.toInt()
        }
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightNavigationBars = !C.dark && !barShown
            isAppearanceLightStatusBars = !C.dark
        }
    }

    private fun applyScreenBackground() {
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(C.BG))
        findViewById<View>(R.id.root).setBackgroundColor(C.BG)
    }

    private fun drawTileNav(waiting: Int) {
        val wrap = findViewById<FrameLayout>(R.id.navWrap)
        val bar = tileBar ?: LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            elevation = dp(12f)
        }.also { b -> tileBar = b; wrap.addView(b, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)) }
        bar.setPadding(dp(8), dp(8), dp(8), insetBottom + dp(if (insetBottom > dp(30)) 6 else 12))
        bar.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xFF0A284D.toInt())
            val r = dp(22f); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        bar.removeAllViews()
        val height = dp(if (Prefs(this).bigText) 82 else 72)
        val (left, center, right) = bar.addNavSections(height)
        data class T(val id: Int, val icon: Int, val label: String)
        val items = listOf(
            T(R.id.nav_dashboard, R.drawable.ic_home, "Home"),
            T(R.id.nav_waiting, R.drawable.ic_hourglass, "Waiting"),
            T(0, R.drawable.ic_send, "Send"),
            T(R.id.nav_customers, R.drawable.ic_people, "Customers"))
        for (it in items) {
            val send = it.id == 0
            val on = it.id == tab
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                isClickable = true; isFocusable = true
                contentDescription = L(if (it.id == R.id.nav_waiting && waiting > 0) "Waiting, $waiting pending" else it.label)
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(alpha(C.WHITE, 35)),
                    android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(16f)
                        setColor(if (on && !send) 0xFF214C7F.toInt() else android.graphics.Color.TRANSPARENT)
                    },
                    null
                )
            }
            when (it.id) {
                R.id.nav_dashboard, R.id.nav_waiting -> left.addView(cell, LinearLayout.LayoutParams(0, height, 1f))
                0 -> center.addView(cell, LinearLayout.LayoutParams(dp(64), height))
                else -> right.addView(cell, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height))
            }
            val tileBox = FrameLayout(this)
            cell.addView(tileBox, LinearLayout.LayoutParams(dp(if (send) 48 else 42), dp(if (send) 48 else 34)))
            tileBox.addView(android.widget.ImageView(this).apply {
                setImageResource(it.icon)
                imageTintList = android.content.res.ColorStateList.valueOf(if (send || on) C.WHITE else 0xFFC7D8EC.toInt())
                if (send) {
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(0xFF0878D1.toInt())
                    }
                    elevation = dp(3f)
                }
            }, FrameLayout.LayoutParams(dp(if (send) 48 else 24), dp(if (send) 48 else 24), Gravity.CENTER))
            if (it.id == R.id.nav_waiting && waiting > 0) tileBox.addView(TextView(this).apply {
                text = if (waiting > 99) "99+" else waiting.toString(); textSize = 10f; setTextColor(C.WHITE); typeface = C.boldFace
                gravity = Gravity.CENTER; setPadding(dp(4), 0, dp(4), 0); minWidth = dp(20)
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(10f); setColor(C.DANGER) }
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, dp(20), Gravity.TOP or Gravity.END))
            cell.addView(TextView(this).apply {
                text = L(it.label); textSize = 12f; typeface = C.boldFace; gravity = Gravity.CENTER; maxLines = 1
                setTextColor(if (send || on) C.WHITE else 0xFFC7D8EC.toInt())
                androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 9, if (Prefs(context).bigText) 16 else 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(if (Prefs(this).bigText) 24 else 20)))
            cell.setOnClickListener { v ->
                v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                when (it.id) {
                    0 -> manualSend()
                    R.id.nav_more -> { buildDrawer(drawerPanel); drawer.openDrawer(androidx.core.view.GravityCompat.START) }
                    else -> selectTab(it.id)
                }
            }
        }
        bar.clipChildren = false; wrap.clipChildren = false
    }

    fun selectTab(id: Int) {
        if (id == R.id.nav_history || id == R.id.nav_billing || id == R.id.nav_bundles) { // not in the bottom bar
            nav.menu.setGroupCheckable(0, true, false)
            for (i in 0 until nav.menu.size()) nav.menu.getItem(i).isChecked = false
            nav.menu.setGroupCheckable(0, true, true)
            tab = id; refresh(); return
        }
        nav.selectedItemId = id
    }

    fun openMoreMenu() {
        buildDrawer(drawerPanel)
        drawer.openDrawer(androidx.core.view.GravityCompat.START)
    }

    private var createdLang = ""
    private var createdTheme = ""

    override fun onResume() {
        super.onResume()
        XirmoApp.ensureZone()
        AutoUpdate.onScreen = true
        Prefs(this).bigText.let { bt -> if (bigAt == null) bigAt = bt else if (bigAt != bt) { bigAt = bt; recreate(); return } }
        if (createdLang.isNotEmpty() && createdLang != Prefs(this).lang) { C.init(this); recreate(); return }
        createdLang = Prefs(this).lang
        if (createdTheme.isNotEmpty() && createdTheme != Prefs(this).theme) { createdTheme = Prefs(this).theme; C.init(this); recreate(); return }
        createdTheme = Prefs(this).theme
        val pp = Prefs(this)
        if (pp.loggedIn && pp.sessionEnds > 0 && System.currentTimeMillis() > pp.sessionEnds) {   // the person's session ended → log in again (phone keeps sending)
            pp.logout()
            startActivity(Intent(this, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            finish(); return
        }
        handler.post(ticker)
        QueueManager.kick(this)
        askPinIfMissing()
        if (!AppLock.check(this)) return
        XirmoWidget.update(this)
        demoShow?.let { d -> demoShow = null
            handler.postDelayed({
                if (d == "home") { QueueManager.demoJob(this); refresh() }
                when (d) {
                    "waiting" -> selectTab(R.id.nav_waiting)
                    "customers" -> selectTab(R.id.nav_customers)
                    "history" -> selectTab(R.id.nav_history)
                    "bundles" -> selectTab(R.id.nav_bundles)
                    "pay" -> Db.get(this).txns(Status.WAITING, 5).lastOrNull()?.let { decide(it) }
                    "add" -> { selectTab(R.id.nav_customers); editCustomer(null) }
                    "send" -> manualSend()
                    "setup" -> startActivity(Intent(this, PermissionsActivity::class.java))
                    "settings" -> startActivity(Intent(this, SettingsActivity::class.java))
                    "login" -> startActivity(Intent(this, LoginActivity::class.java))
                    "big" -> { val pp = Prefs(this); if (!pp.bigText) { pp.bigText = true; recreate() } else selectTab(R.id.nav_waiting) }
                    "profile" -> Db.get(this).customerGroups().firstOrNull { it.name == "Mustaf Ali" }?.let { showCustomer(it) }
                    "rent", "rentsheet", "rentwait", "rentlock" -> { RentPay.demo(this, d); refresh(); if (d == "rentsheet") handler.postDelayed({ RentPay.openSheet(this) }, 500) }
                    "select" -> { waitSelect = true; Db.get(this).txns(Status.WAITING, 5).take(2).forEach { waitPicked.add(it.id) }; selectTab(R.id.nav_waiting) }
                }
            }, 600) }
    }

    private var pinAsked = false
    /** PIN la'aan (app cusub / dib-u-rakibid) → isla markiiba weydii, si dealer-ku uusan Settings u raadin. */
    private fun askPinIfMissing() {
        val p = Prefs(this)
        if (BuildConfig.DEBUG && getSharedPreferences("demo", MODE_PRIVATE).getBoolean("seeded", false)) return   // screenshots: no PIN sheet
        if (pinAsked || !p.loggedIn || p.deviceRole == "receive" || p.userRole == "superadmin" || !p.setupDone) return
        if (SimHelper.missingPins(this, p).isEmpty()) return
        pinAsked = true
        pinSheet()
    }

    @Suppress("unused")
    private fun askPinOld() {
        val p = Prefs(this)
        val inp = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = L("Mobile money PIN (EVC, eDahab…)")
        }
        val box = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(dp(22), dp(6), dp(22), 0); addView(inp) }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(L("🔐 Enter PIN"))
            .setMessage(L("To send bundles automatically the SIM PIN is needed. It is stored only on this phone (encrypted), never sent to the server, and kept after logout."))
            .setView(box)
            .setPositiveButton(L("Save")) { _, _ ->
                val v = inp.text.toString().trim()
                if (v.length >= 3) { p.pin = v; android.widget.Toast.makeText(this, L("✅ PIN saved"), android.widget.Toast.LENGTH_SHORT).show(); refresh() }
            }
            .setNegativeButton(L("Not now"), null).show()
    }

    override fun onPause() {
        super.onPause()
        AutoUpdate.onScreen = false
        handler.removeCallbacks(ticker)
    }

    fun refresh() {
        if (!Prefs(this).loggedIn) { // fadhigu wuu dhacay → login
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        applyScreenBackground()
        val keepY = if (tab == lastTab) scroll.scrollY else 0
        lastTab = tab

        val prefs = Prefs(this)
        val lic = License.state(prefs)
        val rentEnded = lic == License.State.EXPIRED && prefs.removedMsg.isBlank()
        scroll.setPadding(0, 0, 0, if (rentEnded) insetBottom + dp(96) else dp(80))
        if (lic != License.State.EXPIRED || prefs.removedMsg.isNotBlank()) {
            rentWhatsapp?.let { content.removeView(it) }
            rentWhatsapp = null
        }
        if (lic == License.State.OK && tab == R.id.nav_customers && refreshCustomersInPlace?.invoke() == true) {
            updateWaitingNavigation()
            return
        }
        if (lic == License.State.OK && tab == R.id.nav_history && refreshHistoryInPlace?.invoke() == true) {
            updateWaitingNavigation()
            return
        }
        scroll.removeAllViews()
        if (lic != License.State.OK) {      // 🔒 kirada ama internet
            nav.visibility = android.view.View.GONE
            findViewById<View>(R.id.navWrap).visibility = View.GONE
            navIcons(false)
            fab.visibility = View.GONE
            toolbar.title = "Xirmo Data"
            drawer.setDrawerLockMode(androidx.drawerlayout.widget.DrawerLayout.LOCK_MODE_LOCKED_CLOSED)
            lockScreen(prefs, lic)
            return
        }
        nav.visibility = android.view.View.GONE
        findViewById<View>(R.id.centerRing).visibility = View.GONE
        findViewById<View>(R.id.navWrap).visibility = View.VISIBLE
        navIcons(true)
        drawer.setDrawerLockMode(androidx.drawerlayout.widget.DrawerLayout.LOCK_MODE_UNLOCKED)
        fab.visibility = View.GONE // "Send bundle" → badhanka dhexe ee bar-ka hoose
        if (tab == R.id.nav_customers) {
            fab.text = L("Add customer"); fab.icon = ContextCompat.getDrawable(this, R.drawable.ic_add)
            fab.setOnClickListener { editCustomer(null) }; fab.visibility = View.VISIBLE
            (fab.layoutParams as FrameLayout.LayoutParams).bottomMargin = dp(20)
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(24))
        }
        scroll.addView(col)
        val sv = scroll

        toolbar.title = L(when (tab) {
            R.id.nav_waiting -> "Waiting list"
            R.id.nav_history -> "Taariikhda"
            R.id.nav_bundles -> "Bundles"
            R.id.nav_billing -> "Billing"
            R.id.nav_customers -> "Customers"
            else -> ""
        })
        toolbar.subtitle = null
        // Home draws its own header (avatar, greeting, bell) like the approved design
        toolbar.visibility = if (tab == R.id.nav_dashboard) View.GONE else View.VISIBLE
        when (tab) {
            R.id.nav_waiting -> buildTxns(col, waiting = true)
            R.id.nav_history -> buildTxns(col, waiting = false)
            R.id.nav_bundles -> buildBundles2(col)
            R.id.nav_billing -> buildBilling(col)
            R.id.nav_customers -> buildCustomers(col)
            else -> buildDashboard(col)
        }

        updateWaitingNavigation()
        sv.post { sv.scrollTo(0, keepY) }
        // 2.0: offer the new unlock (fingerprint / face / passcode) once
        val sp = getSharedPreferences("ui2", MODE_PRIVATE)
        if (!prefs.appLock && !sp.getBoolean("lockOffer", false)) {
            sp.edit().putBoolean("lockOffer", true).apply()
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(L("Protect XIRMO DATA"))
                .setMessage(L("Open the app with your fingerprint, face or a 4-digit passcode — like a bank app."))
                .setPositiveButton(L("Turn on")) { _, _ -> AppLock.confirmEnable(this) { ok -> if (ok) { prefs.appLock = true; refresh() } } }
                .setNegativeButton(L("Not now"), null).show()
        }
    }

    private fun updateWaitingNavigation() {
        val waiting = Db.get(this).count(Status.WAITING)
        nav.getOrCreateBadge(R.id.nav_waiting).apply {
            isVisible = waiting > 0
            number = waiting
        }
        drawTileNav(waiting)
    }

    private fun lockScreen(prefs: Prefs, s: License.State) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(48), dp(24), dp(24))
        }
        scroll.addView(col)
        col.icon(if (s == License.State.OFFLINE) R.drawable.ic_sms else R.drawable.ic_error, C.DANGER, 88)
            .apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = 0 }
        val ended = s == License.State.EXPIRED && prefs.removedMsg.isBlank()
        col.text(if (ended) "Rent has ended" else License.title(s), 22f, bold = true).apply {
            gravity = android.view.Gravity.CENTER; setPadding(0, dp(20), 0, dp(8))
        }
        if (ended) {
            col.text("Bundles are not being sent. Payments wait in the Waiting list until the rent is paid.", 15f, color = C.MUTED).gravity = android.view.Gravity.CENTER
            col.text(prefs.licenseName.ifBlank { "" } + (if (prefs.licenseExpires > 0) "  ·  ended " + android.text.format.DateFormat.format("d MMM yyyy", prefs.licenseExpires) else ""),
                13f, bold = true, color = C.MUTED).apply { gravity = android.view.Gravity.CENTER; setPadding(0, dp(6), 0, dp(10)) }
            try { RentPay.lockPay(this, col, prefs) } catch (_: Exception) {}
            val widget = rentWhatsapp ?: rentWhatsappWidget(this) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, whatsappRentUri()))
                } catch (_: ActivityNotFoundException) {
                    android.widget.Toast.makeText(this, "No app can open the WhatsApp link.", android.widget.Toast.LENGTH_LONG).show()
                }
            }.also { rentWhatsapp = it; content.addView(it) }
            widget.layoutParams = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END).apply {
                setMargins(dp(16), dp(16), dp(16), insetBottom + dp(16))
            }
        } else {
            col.text(License.message(prefs, s), 15f, color = C.MUTED).gravity = android.view.Gravity.CENTER
        }
        Announce.visible(prefs).forEach { a -> Announce.card(this, col, a, null) }
        col.button("Try again", R.drawable.ic_history, outlined = true) {
            SyncManager.syncNow(this)
            android.widget.Toast.makeText(this, L("Checking…"), android.widget.Toast.LENGTH_SHORT).show()
            handler.postDelayed({ refresh() }, 4000)
        }
        col.button("Log out", R.drawable.ic_error, outlined = true) {
            prefs.logoutByUser()
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
        }
    }

    // ---------- Hubinta nidaamka ----------

    fun perms(): Array<String> {
        val p = mutableListOf(
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE
        )
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
        return p.toTypedArray()
    }

    private fun allPermsGranted() = perms().all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun a11yEnabled(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return QueueManager.serviceAlive || s.contains("$packageName/")
    }

    private fun batteryOk(): Boolean =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    /** Arrimaha u baahan in la saxo: (qoraal, ficil) */
    @SuppressLint("BatteryLife")
    fun problems(): List<Pair<String, () -> Unit>> {
        val prefs = Prefs(this)
        val db = Db.get(this)
        val out = mutableListOf<Pair<String, () -> Unit>>()
        if (!allPermsGranted()) out.add("Grant permissions (SMS, Call, Phone)" to {
            ActivityCompat.requestPermissions(this, perms(), 1)
        })
        val sends = prefs.deviceRole != "receive"
        if (sends && !a11yEnabled()) out.add("Enable USSD access (Accessibility)" to {
            startActivity(Intent(this, PermissionsActivity::class.java))
        })
        if (!batteryOk()) out.add("Battery: don't stop the app" to {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        })
        if (sends && prefs.pinBlocked) out.add("🔑 Wrong PIN — sending paused. Tap to fix" to { pinSheet { refresh() } })
        if (sends) SimHelper.missingPins(this, prefs).takeIf { it.isNotEmpty() }?.let { miss ->
            out.add("🔑 Set the PIN: ${miss.joinToString()}" to { pinSheet { refresh() } }) }
        if (prefs.deviceRole != "send" && prefs.senderList().isEmpty()) out.add("Enter the operator's short code" to {
            startActivity(Intent(this, AdvancedSettingsActivity::class.java))
        })
        if (sends) db.bundles(true).map { it.operator }.filter { it.isNotBlank() }.distinct().forEach { op ->
            if (SimHelper.simFor(this, op) == null) out.add("No $op SIM found — insert a $op SIM or change the bundles" to {
                startActivity(Intent(this, SettingsActivity::class.java))
            })
        }
        if (db.bundles(true).isEmpty()) out.add("No bundles — add them" to { selectTab(R.id.nav_bundles) })
        if (prefs.lastSyncError.isNotBlank()) out.add("Portal: ${prefs.lastSyncError}" to {
            SyncManager.syncNow(this)
        })
        return out
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }
}
