package so.xirmo.auto

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.widget.TextView
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import android.text.InputType
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Calendar

private const val FILTER_USSD_JOBS = "ussd_jobs"

// ===================== Waqtiga =====================

fun dayStart(offsetDays: Int): Long = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    add(Calendar.DAY_OF_YEAR, offsetDays)
}.timeInMillis

fun monthStart(): Long = Calendar.getInstance().apply {
    set(Calendar.DAY_OF_MONTH, 1)
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

private val somaliDays = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
fun dayName(t: Long): String =
    somaliDays[Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.DAY_OF_WEEK) - 1]

/** (icon, midab, magac gaaban) ee status kasta */
fun statusStyle(s: String): Triple<Int, Int, String> = when (s) {
    Status.DONE -> Triple(R.drawable.ic_check, C.SUCCESS, "Sent")
    Status.DEPOSIT -> Triple(R.drawable.ic_money, C.INFO, "Wallet deposit")
    Status.UNKNOWN -> Triple(R.drawable.ic_warning, C.WARNING, "Needs review")
    Status.WAITING -> Triple(R.drawable.ic_hourglass, C.WARNING, "Choose")
    Status.QUEUED -> Triple(R.drawable.ic_queue, C.INFO, "Queue")
    Status.SENDING -> Triple(R.drawable.ic_send, C.INFO, "Dirid…")
    Status.REJECTED -> Triple(R.drawable.ic_error, C.DANGER, "Not sent")
    Status.FORWARD -> Triple(R.drawable.ic_send, C.PURPLE, "La gudbiyay")
    Status.REFUND_QUEUED, Status.REFUNDING -> Triple(R.drawable.ic_history, C.PURPLE, "Refunding…")
    Status.REFUNDED -> Triple(R.drawable.ic_money, C.INFO, "Refunded")
    else -> Triple(R.drawable.ic_sms, C.MUTED, s)
}

// ===================== Dashboard =====================

/** Long technical notes → one short line a dealer understands. */
fun plainReason(note: String, amount: Double = 0.0): String {
    telecomReply(note).takeIf { it.isNotBlank() }?.let { return "Not sent: " + it.take(70) }
    val n = note.substringBefore("— Tallaabooyinka").substringBefore("— USSD steps").substringBefore("\n\n— hore —").substringBefore("\n\n— earlier —").trim()
    Regex("(\\d+) bundles have this price \\(\\$([0-9.]+)\\)").find(n)?.let { return "${it.groupValues[1]} bundles cost $${it.groupValues[2]} — choose one" }
    if (n.contains("Customer not registered")) return "New customer — register & send"
    Regex("Number (\\d+) is (\\w+) but the bundle is (\\w+)").find(n)?.let { return "Number is ${it.groupValues[2]}, bundle is ${it.groupValues[3]} — check" }
    if (n.contains("App is locked")) return "App was locked — " + n.substringAfter("App is locked:").substringBefore(".").trim().ifBlank { "check internet / rental" }
    if (n.contains("third-party") || n.contains("telecom company's system")) return "Telecom system didn't answer — check & resend"
    if (n.contains("USSD service is off")) return "USSD service is off on the phone — Setup check"
    Regex("No bundle costs \\$([0-9.]+)").find(n)?.let { return "No bundle costs $${it.groupValues[1]}" }
    if (n.contains("Possible duplicate")) return "Possible duplicate — same bundle just sent"
    if (n.contains("balance is low") || n.hasAny("Haraag", "balance is low")) return "SIM balance is low — top up"
    if (n.contains("PIN")) return n.substringBefore("\n").take(70)
    if (n.contains("blacklisted")) return "Blacklisted number — decide"
    if (n.contains("limit")) return "Daily limit reached — check"
    return n.substringBefore("\n").substringBefore(" • Paid from").take(80)
}

/** Waiting because the telecom answered with an error (not just a choice to make). */
fun failedSend(t: Txn): Boolean = t.status == Status.WAITING &&
    (t.note.hasAny("Jawaabta:", "Reply:") || t.note.startsAny("Fashil", "Failed") ||
        t.note.hasAny("Tallaabooyinka USSD", "USSD steps") || t.attempts > 0)

fun waitingNextStep(t: Txn): String {
    if (failedSend(t)) return "Check with the customer and operator before sending again; fix the issue or confirm the original send first."
    val note = t.note.lowercase()
    return when {
        "below the customer bundle price" in note -> "Confirm the price and payment before approving a send or refund."
        "customer not registered" in note -> "Register the customer or review the payment and choose a bundle."
        "customer is inactive" in note || "customer is blocked" in note -> "Ask an admin to review the customer's status before sending."
        "no available customer bundle" in note -> "Review the customer's bundles and select an available bundle."
        "balance is low" in note -> "Top up the correct SIM, then review the payment."
        "phone session expired" in note -> "Log in again, then review the payment."
        "possible duplicate" in note -> "Confirm the customer paid twice and did not already receive the bundle."
        "sim" in note || "ussd service" in note -> "Open Setup check and fix the phone or SIM issue before sending."
        else -> "Review the reason and payment details before choosing send, refund or reject."
    }
}

/** The telecom's own reply, e.g. "No subscriber found". */
fun telecomReply(note: String): String =
    note.substringAfter("Reply:", "").ifBlank { note.substringAfter("Jawaabta:", "") }.ifBlank { note.substringAfter("read the reply:", "") }.ifBlank { note.substringAfter("akhri jawaabta:", "") }
        .substringBefore("— Tallaabooyinka").trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()

fun MainActivity.buildDashboard(col: LinearLayout) {
    val db = Db.get(this)
    val prefs = Prefs(this)
    if (prefs.userRole == "superadmin") { buildRentMode(col); return }
    run {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(22))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF0756A5.toInt(), 0xFF07336B.toInt())).apply {
                cornerRadius = dp(24f)
            }
        }
        col.addView(header, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            topMargin = maxOf(0, insetTop - dp(14))
            bottomMargin = dp(14)
        })
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))
        val mark = android.widget.FrameLayout(this).apply {
            background = GradientDrawable().apply { cornerRadius = dp(15f); setColor(0x26FFFFFF) }
            isClickable = true
            isFocusable = true
            pressAnim(0.92f)
            setOnClickListener { openMoreMenu() }
            addView(android.widget.ImageView(context).apply {
                setImageResource(R.drawable.ic_menu)
                imageTintList = android.content.res.ColorStateList.valueOf(C.WHITE)
                contentDescription = "More menu"
                setPadding(dp(10), dp(10), dp(10), dp(10))
            }, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        }
        top.addView(mark, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) })
        val title = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        top.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
        title.text("USSD CONTROL", 11f, bold = true, color = 0xFFBFDBFE.toInt()).letterSpacing = 0.1f
        title.text("XIRMO DATA BUNDLE APP", 17f, bold = true, color = C.WHITE).maxLines = 2
        title.text("Send bundles · SIM balances", 11.5f, color = alpha(C.WHITE, 220))
        val wn0 = db.count(Status.WAITING)
        val bell = android.widget.FrameLayout(this).apply {
            background = GradientDrawable().apply { cornerRadius = dp(14f); setColor(0x22FFFFFF) }
            isClickable = true; pressAnim(0.92f)
            setOnClickListener { selectTab(R.id.nav_waiting) }
            addView(android.widget.ImageView(context).apply {
                setImageResource(R.drawable.ic_notifications)
                imageTintList = android.content.res.ColorStateList.valueOf(C.WHITE)
                contentDescription = "Notifications"
                setPadding(dp(11), dp(11), dp(11), dp(11))
            }, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
            if (wn0 > 0) addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFEF4444.toInt()); setStroke(dp(2), C.CARD) } },
                android.widget.FrameLayout.LayoutParams(dp(12), dp(12), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(7), dp(7), 0) })
        }
        top.addView(bell, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginStart = dp(8) })
        val settings = android.widget.FrameLayout(this).apply {
            background = GradientDrawable().apply { cornerRadius = dp(14f); setColor(0x22FFFFFF) }
            isClickable = true; isFocusable = true; pressAnim(0.92f)
            contentDescription = "Settings"
            setOnClickListener { startActivity(android.content.Intent(this@buildDashboard, SettingsActivity::class.java)) }
            addView(android.widget.ImageView(context).apply {
                setImageResource(R.drawable.ic_settings)
                imageTintList = android.content.res.ColorStateList.valueOf(C.WHITE)
                contentDescription = "Settings"
                setPadding(dp(11), dp(11), dp(11), dp(11))
            }, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        }
        top.addView(settings, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginStart = dp(6) })
        val simCount = SimHelper.sims(this).size
        val jobCount = db.count(Status.QUEUED) + db.count(Status.SENDING)
        val status = TextView(this).apply {
            text = "${if (simCount == 1) "1 SIM" else "$simCount SIMs"} connected   ·   $jobCount USSD jobs"
            textSize = 11f
            setTextColor(C.WHITE)
            typeface = C.boldFace
            setPadding(dp(11), dp(7), dp(11), dp(7))
            background = GradientDrawable().apply { cornerRadius = dp(20f); setColor(0x20FFFFFF) }
        }
        header.addView(status, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(14) })

        val company = col.card { selectTab(R.id.nav_billing) }
        company.setPadding(dp(14), dp(10), dp(14), dp(10))
        company.row().apply {
            addView(android.widget.ImageView(this@buildDashboard).apply {
                setImageResource(R.drawable.ic_company)
                imageTintList = android.content.res.ColorStateList.valueOf(C.PRIMARY)
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = GradientDrawable().apply { cornerRadius = dp(11f); setColor(0xFFEAF2FC.toInt()) }
            }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(10) })
            val details = LinearLayout(this@buildDashboard).apply { orientation = LinearLayout.VERTICAL }
            addView(details, LinearLayout.LayoutParams(0, WRAP, 1f))
            details.text(prefs.licenseName.ifBlank { "Your company" }, 14f, bold = true).maxLines = 1
            details.text("●  ${if (License.active(prefs)) "Subscription Active" else "Subscription status unavailable"}",
                11f, bold = true, color = if (License.active(prefs)) C.SUCCESS else C.WARNING)
            text("›", 24f, color = C.MUTED)
        }
    }
    if (prefs.deviceRole != "receive") homeBalance(col)
    val today = dayStart(0)
    val (todaySum, todayCount) = db.doneBetween(today, Long.MAX_VALUE)
    val (paymentsToday, paymentsCount) = db.receivedBetween(today, Long.MAX_VALUE)
    val (paymentsYesterday, _) = db.receivedBetween(dayStart(-1), today)
    val paymentHero = col.heroCard()
    paymentHero.setPadding(dp(20), dp(18), dp(18), dp(18))
    paymentHero.background = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(0xFF0756A5.toInt(), 0xFF07336B.toInt())
    ).apply { cornerRadius = dp(22f) }
    paymentHero.clipToOutline = true
    paymentHero.row().apply {
        val total = LinearLayout(this@buildDashboard).apply { orientation = LinearLayout.VERTICAL }
        addView(total, LinearLayout.LayoutParams(0, WRAP, 1f))
        total.text("Today's Payments", 14f, color = alpha(C.WHITE, 225))
        val amount = "$" + "%.2f".format(paymentsToday)
        val amountRow = LinearLayout(this@buildDashboard).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        total.addView(amountRow)
        amountRow.text(amount, fitSize(amount, 32f), bold = true, color = C.WHITE)
        if (paymentsYesterday > 0) {
            val change = (((paymentsToday - paymentsYesterday) / paymentsYesterday) * 100).toInt()
            val badge = TextView(this@buildDashboard).apply {
                text = if (change >= 0) "↑ +$change%" else "↓ $change%"
                textSize = 10f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(0xFFBBF7D0.toInt())
                gravity = Gravity.CENTER
                setPadding(dp(7), dp(3), dp(7), dp(3))
                background = GradientDrawable().apply {
                    cornerRadius = dp(12f)
                    setColor(0x3322C55E)
                }
            }
            amountRow.addView(badge, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) })
        }
        total.text("$paymentsCount payments received", 12f, color = alpha(C.WHITE, 220))
        addView(android.widget.ImageView(this@buildDashboard).apply {
            setImageResource(R.drawable.ic_wallet)
            imageTintList = android.content.res.ColorStateList.valueOf(C.WHITE)
            contentDescription = "Payments"
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x22FFFFFF)
            }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
    }

    // Compact glanceable counters under the payment summary.
    val waitingCount = db.count(Status.WAITING)
    val unknownCount = db.txns(Status.UNKNOWN, 500).size
    val failedCount = db.txns(Status.WAITING, 500).count { failedSend(it) }
    val overviewActions = listOf<() -> Unit>(
        { selectTab(R.id.nav_customers) },
        { historyFilter = Status.DONE; selectTab(R.id.nav_history) },
        { selectTab(R.id.nav_waiting) },
        { historyFilter = FILTER_USSD_JOBS; selectTab(R.id.nav_history) }
    )
    val overview = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    col.addView(overview, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })
    fun overviewRow(values: List<Triple<String, String, Int>>) {
        val icons = listOf(R.drawable.ic_people, R.drawable.ic_check, R.drawable.ic_hourglass, R.drawable.ic_queue)
        values.forEachIndexed { index, value ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14f)
                    setColor(C.CARD)
                    setStroke(dp(1), C.BORDER)
                }
                isClickable = true
                isFocusable = true
                pressAnim(0.97f)
                setOnClickListener {
                    it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                    overviewActions[index]()
                }
            }
            overview.addView(tile, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                if (index > 0) marginStart = dp(7)
            })
            tile.addView(android.widget.ImageView(this).apply {
                setImageResource(icons[index])
                imageTintList = android.content.res.ColorStateList.valueOf(value.third)
                contentDescription = value.second
            }, LinearLayout.LayoutParams(dp(19), dp(19)).apply { bottomMargin = dp(4) })
            tile.text(value.first, 17f, bold = true, color = C.TEXT)
            tile.text(value.second, 9.5f, bold = true, color = C.MUTED).apply {
                setPadding(0, dp(3), 0, 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        }
    }
    overviewRow(listOf(
        Triple("${db.customerCount()}", "Customers", C.PRIMARY),
        Triple("$todayCount", "Delivered", C.SUCCESS),
        Triple("$waitingCount", "Pending", C.WARNING),
        Triple("${db.count(Status.QUEUED) + db.count(Status.SENDING)}", "USSD jobs", C.PURPLE)
    ))

    val monitorChecks = try {
        Health.check(this)
    } catch (e: Exception) {
        Crash.log(this, "automation monitor", e)
        null
    }
    val blocker = monitorChecks?.firstOrNull { it.required && !it.ok }
    val batteryCheck = monitorChecks?.firstOrNull { it.key == "battery" }
    val (pendingSms, lastSmsAt) = db.incomingSmsStats()
    val activeJob = QueueManager.current
    val queuedJobs = db.count(Status.QUEUED)
    val latestTxn = db.txns(limit = 1).firstOrNull()
    val now = System.currentTimeMillis()
    val latestStatus = latestTxn?.status
    val monitorTitle: String
    val monitorDetail: String
    val monitorColor: Int
    when {
        monitorChecks == null -> {
            monitorTitle = "Automation status unavailable"
            monitorDetail = "Open Setup check to inspect permissions and services"
            monitorColor = C.WARNING
        }
        activeJob != null -> {
            monitorTitle = when (activeJob.kind) {
                "refund" -> "Refund in progress"
                "balance" -> "Balance check in progress"
                else -> "USSD send in progress"
            }
            monitorDetail = "Running for ${(now - activeJob.startedAt).coerceAtLeast(0) / 1000}s" +
                (if (activeJob.operator.isNotBlank()) " · ${activeJob.operator}" else "")
            monitorColor = C.PRIMARY
        }
        blocker != null -> {
            monitorTitle = "Automation needs attention"
            monitorDetail = "${blocker.title}: ${blocker.detail}"
            monitorColor = C.DANGER
        }
        queuedJobs > 0 && !QueueManager.serviceAlive -> {
            monitorTitle = "USSD service is inactive"
            monitorDetail = "$queuedJobs matched payment${if (queuedJobs == 1) "" else "s"} waiting to send"
            monitorColor = C.WARNING
        }
        pendingSms > 0 -> {
            monitorTitle = "Incoming SMS processing"
            monitorDetail = "$pendingSms message${if (pendingSms == 1) "" else "s"} waiting to be processed"
            monitorColor = C.PRIMARY
        }
        queuedJobs > 0 -> {
            monitorTitle = "$queuedJobs payment${if (queuedJobs == 1) "" else "s"} queued"
            monitorDetail = "Payment matched and waiting for its USSD turn"
            monitorColor = C.PRIMARY
        }
        batteryCheck?.ok == false -> {
            monitorTitle = "Background reliability can improve"
            monitorDetail = batteryCheck.detail
            monitorColor = C.WARNING
        }
        else -> {
            val statusText = when (latestStatus) {
                Status.DONE -> "Last payment confirmed"
                Status.FORWARD -> "Last payment forwarded"
                Status.WAITING -> "Latest payment needs review"
                Status.UNKNOWN -> "Latest SMS needs review"
                Status.QUEUED -> "Latest payment is queued"
                Status.SENDING -> "USSD send in progress"
                Status.REJECTED -> "Latest payment rejected"
                Status.REFUND_QUEUED -> "Refund is queued"
                Status.REFUNDING -> "Refund in progress"
                Status.REFUNDED -> "Latest refund completed"
                else -> null
            }
            monitorTitle = statusText ?: "Ready for incoming payments"
            monitorDetail = when {
                latestTxn != null -> "Updated ${agoText((now - latestTxn.updated).coerceAtLeast(0))}"
                lastSmsAt > 0 -> "Last SMS received ${agoText((now - lastSmsAt).coerceAtLeast(0))}; no payment matched"
                else -> "Waiting for a payment SMS"
            }
            monitorColor = when (latestStatus) {
                Status.WAITING, Status.UNKNOWN -> C.WARNING
                Status.DONE -> C.SUCCESS
                else -> C.PRIMARY
            }
        }
    }
    val monitorNeedsSetup = monitorChecks == null || blocker != null || batteryCheck?.ok == false ||
        (queuedJobs > 0 && !QueueManager.serviceAlive)
    val monitor = col.card {
        when {
            monitorNeedsSetup -> startActivity(android.content.Intent(this, PermissionsActivity::class.java))
            latestStatus == Status.WAITING || latestStatus == Status.UNKNOWN -> selectTab(R.id.nav_waiting)
            else -> selectTab(R.id.nav_history)
        }
    }
    monitor.setPadding(dp(14), dp(12), dp(14), dp(12))
    monitor.row().apply {
        val indicator = TextView(this@buildDashboard).apply {
            text = "●"
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(monitorColor)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(alpha(monitorColor, 24))
            }
        }
        addView(indicator, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(11) })
        val statusText = LinearLayout(this@buildDashboard).apply { orientation = LinearLayout.VERTICAL }
        addView(statusText, LinearLayout.LayoutParams(0, WRAP, 1f))
        statusText.text("AUTOMATION MONITOR", 10f, bold = true, color = C.MUTED).letterSpacing = 0.06f
        statusText.text(monitorTitle, 14f, bold = true, color = monitorColor).maxLines = 1
        statusText.text(monitorDetail, 11.5f, color = C.MUTED).maxLines = 2
        addView(TextView(this@buildDashboard).apply {
            text = "›"
            textSize = 24f
            setTextColor(C.MUTED)
        })
    }
    val stages = listOf("SMS", "Matched", "USSD", "Confirmed")
    val stageDone = if (pendingSms > 0) listOf(true, false, false, false) else listOf(
        lastSmsAt > 0 || latestTxn != null,
        latestTxn?.bundleId != null || latestStatus in setOf(Status.QUEUED, Status.SENDING, Status.DONE, Status.FORWARD),
        latestStatus == Status.DONE,
        latestStatus == Status.DONE
    )
    val activeStage = when {
        pendingSms > 0 || latestStatus == Status.UNKNOWN -> 1
        latestStatus == Status.QUEUED || latestStatus == Status.SENDING -> 2
        else -> -1
    }
    val stageRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(12), 0, 0)
    }
    monitor.addView(stageRow)
    stages.forEachIndexed { index, label ->
        val done = stageDone[index]
        val active = index == activeStage && !done
        val stageColor = when {
            done -> C.SUCCESS
            active -> C.PRIMARY
            else -> C.MUTED
        }
        val stage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        stageRow.addView(stage, LinearLayout.LayoutParams(0, WRAP, 1f))
        stage.addView(TextView(this).apply {
            text = if (done) "✓" else if (active) "•" else ""
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(C.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (done || active) stageColor else C.BORDER)
            }
        }, LinearLayout.LayoutParams(dp(22), dp(22)))
        stage.text(label, 9.5f, bold = done || active, color = stageColor).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }
    }

    col.row().apply {
        text("Quick Access", 15f, bold = true).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        text("See all  ›", 12f, bold = true, color = C.PRIMARY).setOnClickListener { drawer.openDrawer(androidx.core.view.GravityCompat.START) }
    }.setPadding(dp(2), dp(14), dp(2), dp(8))
    val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    col.addView(actions)
    data class QuickAction(val icon: Int, val label: String, val color: Int, val onClick: () -> Unit)
    listOf(
        QuickAction(R.drawable.ic_add, "Register", C.PRIMARY) { editCustomer(null) },
        QuickAction(R.drawable.ic_people, "Customers", C.PRIMARY) { selectTab(R.id.nav_customers) },
        QuickAction(R.drawable.ic_money, "Payments", C.SUCCESS) { selectTab(R.id.nav_history) }
    ).forEachIndexed { index, action ->
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(14), dp(4), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(14f)
                setColor(if (index == 0) C.PRIMARY else C.CARD)
                if (index != 0) setStroke(dp(1), C.BORDER)
            }
            isClickable = true
            pressAnim(0.96f)
            setOnClickListener { action.onClick() }
        }
        actions.addView(tile, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
            if (index > 0) marginStart = dp(7)
        })
        tile.addView(android.widget.ImageView(this).apply {
            setImageResource(action.icon)
            imageTintList = android.content.res.ColorStateList.valueOf(if (index == 0) C.WHITE else action.color)
            contentDescription = action.label
        }, LinearLayout.LayoutParams(dp(24), dp(24)))
        tile.text(action.label, 10.5f, bold = true, color = if (index == 0) C.WHITE else C.TEXT).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
    }
    // Keep billing details without interrupting the dashboard's reference-matched summary.
    try {
        val bj = org.json.JSONObject(prefs.billingJson)
        val owed = bj.optDouble("owed", 0.0)
        if (owed > 0) {
            val inv = bj.optJSONObject("invoice"); val due = inv?.optLong("due") ?: 0L; val late = due in 1 until System.currentTimeMillis()
            val c = col.card(bg = alpha(if (late) C.DANGER else C.WARNING, if (C.dark) 34 else 22)) { selectTab(R.id.nav_billing) }
            c.text("$" + fmt(owed) + " to pay" + (inv?.optString("no")?.let { "  •  $it" } ?: ""), 15f, bold = true, color = if (late) C.DANGER else C.WARNING)
            c.text((if (late) "Overdue since " else "Due ") + DateFormat.format("dd MMM", due) + "  •  Tap to pay with EVC Plus", 12.5f, color = C.MUTED)
        }
    } catch (e: Exception) {}

    // --- Ogeysiisyo / promotion (superadmin) ---
    Announce.visible(prefs).forEach { a -> Announce.card(this, col, a) { Announce.dismiss(prefs, a.id); refresh() } }

    // --- Digniin: kiradu way dhowdahay ---
    val left = License.daysLeft(prefs)
    val rentShown = try { RentPay.card(this, col, prefs, locked = false) } catch (_: Exception) { false }
    if (!rentShown && prefs.licenseExpires > 0 && left <= 7) {
        val w = col.card(bg = alpha(C.WARNING, 26), stroke = false)
        w.setPadding(dp(14), dp(10), dp(14), dp(10))
        w.row().apply {
            icon(R.drawable.ic_calendar, C.WARNING, 32)
            text(
                "App rental expires $left days from now (${DateFormat.format("dd/MM/yyyy", prefs.licenseExpires)})." +
                    (if (prefs.contact.isNotBlank()) " Contact: ${prefs.contact}" else ""),
                13f, bold = true
            ).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
    }

    // --- Badhammo degdeg ah ---
    run {
        val waitList = db.txns(Status.WAITING, 300)
        val failed = waitList.filter { failedSend(it) }
        val choose = waitList.filter { !failedSend(it) }
        fun needCard(title: String, sub: String, color: Int, btn: String, go: () -> Unit) {
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(12), dp(12))
                background = GradientDrawable().apply { cornerRadius = dp(18f); setColor(alpha(color, if (C.dark) 36 else 20)); setStroke(dp(1.5f).toInt(), alpha(color, 150)) }
                isClickable = true; pressAnim(0.98f); setOnClickListener { it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); go() }
            }
            col.addView(c, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            c.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
            t.text(title, 15f, bold = true)
            t.text(sub, 12.5f, color = if (C.dark) C.shade(color, 0.4f) else C.shade(color, -0.35f)).maxLines = 2
            c.addView(TextView(this).apply { text = L(btn); textSize = 13.5f; setTextColor(C.WHITE); typeface = C.boldFace; setPadding(dp(14), dp(8), dp(14), dp(8))
                background = GradientDrawable().apply { cornerRadius = dp(12f); setColor(color) } })
        }
        if (choose.isNotEmpty()) needCard("${choose.size} payment${if (choose.size == 1) "" else "s"} need you · $" + fmt(Math.round(choose.sumOf { it.amount } * 100) / 100.0),
            "Choose a bundle or reject", 0xFFD97706.toInt(), "Open") { if (choose.size == 1) decide(choose[0]) else selectTab(R.id.nav_waiting) }
        if (failed.isNotEmpty()) needCard("${failed.size} send${if (failed.size == 1) "" else "s"} failed", failed.first().let { (if (it.phone.length == 9) it.phone.chunked(3).joinToString(" ") else it.phone) + " · " + plainReason(it.note, it.amount) },
            C.DANGER, "Check") { if (failed.size == 1) decide(failed[0]) else selectTab(R.id.nav_waiting) }
    }

    // --- Sending now (live USSD steps) ---
    QueueManager.current?.takeIf { it.kind == "send" }?.let { job ->
        val t = db.txn(job.txnId)
        val c = col.card()
        (c.parent as? com.google.android.material.card.MaterialCardView)?.apply { strokeWidth = dp(2); strokeColor = C.PRIMARY }
        c.row().apply {
            addView(TextView(context).apply { text = "📡"; textSize = 17f; gravity = Gravity.CENTER
                background = GradientDrawable().apply { cornerRadius = dp(12f); setColor(alpha(C.PRIMARY, 28)) } },
                LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(12) })
            val tc = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(tc, LinearLayout.LayoutParams(0, WRAP, 1f))
            tc.text("Sending now", 15.5f, bold = true)
            tc.text(listOfNotNull(t?.phone?.let { p -> if (p.length == 9) p.chunked(3).joinToString(" ") else p },
                t?.bundleId?.let { db.bundle(it)?.name }).joinToString(" · ").ifBlank { job.title }, 13f, color = C.MUTED).maxLines = 1
            t?.let { text("$" + fmt(it.amount), 15f, bold = true, color = C.PRIMARY) }
        }
        val labels = listOf("Dial") + (if (job.silent || job.plan.isEmpty()) listOf("Reply") else job.plan.map { r ->
            when { job.mask(r) != r -> "PIN"; r.count { it.isDigit() } >= 7 -> "Number"; r.contains('.') || r.contains('*') -> "Amount"; else -> "Menu" } }) + "Done"
        val doneN = (1 + (job.plan.size - job.replies.size)).coerceIn(1, labels.size - 1)
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = labels.size - 1; progress = doneN; progressTintList = android.content.res.ColorStateList.valueOf(C.PRIMARY)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(C.BORDER)
        }
        c.addView(bar, LinearLayout.LayoutParams(MATCH, dp(10)).apply { topMargin = dp(10) })
        val sr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        c.addView(sr)
        labels.forEachIndexed { i, l -> sr.addView(TextView(this).apply {
            text = (if (i < doneN) "✓ " else if (i == doneN) "● " else "") + l; textSize = 11f; gravity = Gravity.CENTER
            setTextColor(if (i == doneN) C.PRIMARY else C.MUTED); if (i == doneN) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, WRAP, 1f)) }
        val q = db.count(Status.QUEUED)
        c.text((if (q > 0) "$q more in line · about ${q * 20} seconds" else "Nothing else in line") + " · ${(System.currentTimeMillis() - job.startedAt) / 1000}s", 12f, color = C.MUTED).setPadding(0, dp(6), 0, 0)
    }

    // --- Last 7 days ---
    run {
        val days = (6 downTo 0).map { i -> db.doneBetween(dayStart(-i), dayStart(-i + 1)) }
        val prev = db.doneBetween(dayStart(-13), dayStart(-6)).first
        val now7 = days.sumOf { it.first }
        if (now7 > 0 || prev > 0) {
            val c = col.card()
            c.row().apply {
                text("Last 7 days", 15f, bold = true).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                val g0 = if (prev >= 1.0) Math.round((now7 - prev) / prev * 100).toInt() else Int.MAX_VALUE
                if (kotlin.math.abs(g0) <= 500) { val g = g0
                    text((if (g >= 0) "▲ " else "▼ ") + kotlin.math.abs(g) + "%", 13f, bold = true, color = if (g >= 0) C.SUCCESS else C.DANGER) }
                else text("$" + fmt(Math.round(now7 * 100) / 100.0), 13f, bold = true, color = C.PRIMARY)
            }
            val mx = maxOf(0.01, days.maxOf { it.first })
            val bars = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
            c.addView(bars, LinearLayout.LayoutParams(MATCH, dp(70)).apply { topMargin = dp(8) })
            val lab = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            c.addView(lab)
            days.forEachIndexed { i, d ->
                bars.addView(View(this).apply { background = GradientDrawable().apply {
                    cornerRadii = floatArrayOf(dp(6f), dp(6f), dp(6f), dp(6f), 0f, 0f, 0f, 0f); setColor(if (i == 6) C.PRIMARY else alpha(C.PRIMARY, 70)) } },
                    LinearLayout.LayoutParams(0, maxOf(dp(4), (dp(70) * d.first / mx).toInt()), 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
                lab.addView(TextView(this).apply {
                    text = if (i == 6) "Today" else android.text.format.DateFormat.format("EEE", dayStart(-(6 - i))).toString().take(1)
                    textSize = 10.5f; setTextColor(C.MUTED); gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, WRAP, 1f))
            }
        }
    }

    // --- Recent activity ---
    run {
        val recent = db.txns(null, 5)
        val hdr = col.row().apply { setPadding(dp(4), dp(10), dp(4), dp(8)) }
        hdr.text("Recent activity", 17f, bold = true).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        hdr.text("See all", 13.5f, bold = true, color = C.PRIMARY).setOnClickListener { selectTab(R.id.nav_history) }
        if (recent.isEmpty()) col.card(stroke = false).text("No payments yet. Each payment shows here: green = sent, amber = choose, red = not sent.", 13f, color = C.MUTED)
        else {
            val names = db.bundles().associateBy({ it.id }, { it.name })
            val list = col.card()
            list.setPadding(dp(12), dp(4), dp(12), dp(4))
            recent.forEachIndexed { index, t ->
                if (index > 0) list.divider()
                txnRow(list, t, names, showNote = false, compact = true) {
                    if (t.status == Status.WAITING) decide(t) else details(t, names)
                }
            }
        }
    }

    // Automatic OFF or a SIM out of balance → show the control on Home; otherwise it lives in the details
    val autoUp = prefs.deviceRole != "receive" && (!prefs.autoEnabled || Balance.lowOps(prefs).isNotEmpty())
    if (autoUp) autoControl(col)

    // --- More: today's numbers, per operator, reconciliation (collapsed by default) ---
    val more = col.card { dashMore = !dashMore; refresh() }
    more.row().apply {
        icon(R.drawable.ic_trending, C.PRIMARY, 36)
        text(if (dashMore) "Hide today's details" else "Today's details — numbers, operators, balance check", 14f, bold = true).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        text(if (dashMore) "▲" else "▼", 14f, bold = true, color = C.PRIMARY)
    }
    if (!dashMore) return
    if (prefs.deviceRole != "receive" && !autoUp) autoControl(col)

    // --- Iibka shirkad kasta (maanta) ---
    val byOp = db.doneByOperator(today)
    if (byOp.isNotEmpty()) {
        col.sectionTitle("Sales per operator")
        val oc = col.card()
        val mx = byOp.maxOf { it.third }.coerceAtLeast(0.01)
        byOp.forEachIndexed { i, (op, n, sum) ->
            if (i > 0) oc.divider()
            val r = oc.row().apply { setPadding(0, dp(6), 0, dp(6)) }
            r.opBadge(op, 38)
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            r.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
            val l1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            t.addView(l1)
            l1.text(op, 14f, bold = true).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            l1.text("$" + "%.2f".format(sum), 14f, bold = true)
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(5f); setColor(alpha(C.MUTED, 35)) }
            }
            t.addView(bar, LinearLayout.LayoutParams(MATCH, dp(7)).apply { topMargin = dp(5); bottomMargin = dp(3) })
            val k = (sum / mx).toFloat().coerceIn(0.03f, 1f)
            bar.addView(View(this).apply { background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(5f); setColor(OpLogo.color(prefs, op)) } },
                LinearLayout.LayoutParams(0, MATCH, k))
            if (k < 1f) bar.addView(View(this), LinearLayout.LayoutParams(0, MATCH, 1f - k))
            t.text("$n bundles", 11.5f, color = C.MUTED)
        }
    }

    // --- Xisaabta: lacagta (EVC/MyCash) ↔ data (SIM) ---
    run {
        val (inSum, inCount) = db.receivedBetween(today, Long.MAX_VALUE)
        val cost = db.costBetween(today, Long.MAX_VALUE)
        val waitSum = db.txns(Status.WAITING, 500).filter { it.created >= today }.sumOf { it.amount }
        val diff = inSum - todaySum - waitSum
        val x = col.card()
        x.row().apply {
            icon(R.drawable.ic_trending, C.PRIMARY, 38)
            text("Today's balance: money ↔ data", 15f, bold = true).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            pill(if (kotlin.math.abs(diff) < 0.01) "✓ Balanced" else "⚠ Faraq $" + fmt(diff),
                if (kotlin.math.abs(diff) < 0.01) C.SUCCESS else C.WARNING)
        }
        fun line(a: String, b: String, c: Int = C.TEXT) = x.row().apply {
            setPadding(0, dp(6), 0, 0)
            text(a, 13f, color = C.MUTED).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            text(b, 14f, bold = true, color = c)
        }
        line("💵 Payment received (EVC/MyCash) • $inCount", "$" + fmt(inSum))
        line("📶 Data sent (iib)", "$" + fmt(todaySum), C.PRIMARY)
        line("🏷 Kharashka data-da (qiimaha iibsiga)", "$" + fmt(cost))
        line("⏳ Waiting (not sent yet)", "$" + fmt(waitSum), C.WARNING)
        line("📈 Profit", "$" + fmt(todaySum - cost), C.SUCCESS)
        // Haraaga: wallet-ka (SMS-ka ugu dambeeyay) iyo SIM-ka data-da (hubinta haraaga)
        val w = try { org.json.JSONObject(prefs.wallets) } catch (e: Exception) { org.json.JSONObject() }
        val bl = Balance.list(prefs)
        if (w.length() > 0 || bl.isNotEmpty()) {
            x.text("Balance now", 13f, bold = true).setPadding(0, dp(12), 0, 0)
            w.keys().forEach { k -> val o = w.getJSONObject(k)
                line("💳 $k (wallet)", "$" + fmt(o.optDouble("v")) + "  •  " + DateFormat.format("HH:mm", o.optLong("t"))) }
            bl.forEach { (op, v, low) -> line("📶 $op (data/airtime SIM)", v, if (low) C.DANGER else C.TEXT) }
        }
        if (kotlin.math.abs(diff) >= 0.01) x.text("Difference = received − data sent − waiting. Check History (rejected / queue).", 11.5f, color = C.MUTED)
            .setPadding(0, dp(8), 0, 0)
    }

    // --- Update cusub ---
    if (Updater.available(prefs)) {
        val u = col.card(bg = alpha(C.INFO, 26), stroke = false)
        u.row().apply {
            icon(R.drawable.ic_send, C.INFO, 38)
            text("New version: ${Updater.latestVersion(prefs)} (now ${Config.APP_VERSION})", 14f, bold = true)
                .layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
        u.button("Update now", R.drawable.ic_send) { Updater.start(this) }
    }

    // (haraaga SIM-yada → card-yo hero-ga hoostiisa: balanceCards)

    // --- Taleefannada (shirkadda) ---
    run {
        val arr = try { org.json.JSONArray(prefs.devicesJson) } catch (e: Exception) { org.json.JSONArray() }
        if (arr.length() > 0) {
            val hh = col.row().apply { setPadding(dp(2), dp(16), 0, dp(8)) }
            hh.text("PHONES  (${arr.length()})", 12.5f, bold = true, color = C.MUTED).apply { letterSpacing = 0.08f }
            for (i in 0 until arr.length()) {
                val d = arr.getJSONObject(i)
                val ago = System.currentTimeMillis() - d.optLong("lastSeen")
                val on = ago < 120_000 || d.optBoolean("me")
                accentCard(col, if (on) C.SUCCESS else C.MUTED) { c ->
                    val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    c.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
                    t.text(d.optString("model").ifBlank { d.optString("device").take(8) } + if (d.optBoolean("me")) "  (this)" else "", 15f, bold = true)
                    t.text(d.optString("username") + "  •  " + when (d.optString("role")) { "receive" -> "Receives payments"; "send" -> "Sends bundles"; else -> "Receive + send" }, 12f, color = C.MUTED)
                    val b = d.optInt("battery", -1)
                    val r2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
                    t.addView(r2)
                    if (b >= 0) r2.text((if (d.optBoolean("charging")) "⚡ " else "🔋 ") + "$b%", 16f, bold = true,
                        color = if (b <= 15 && !d.optBoolean("charging")) C.DANGER else C.TEXT).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                    else r2.text("🔋 —", 14f, color = C.MUTED).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                    r2.text("🕒 " + agoText(ago), 12f, color = C.MUTED)
                    c.pill(if (on) "ONLINE" else "OFFLINE", if (on) C.SUCCESS else C.MUTED)
                }
            }
        }
    }

    // --- Xaaladda nidaamka ---
    val problems = problems()
    val st = col.card()
    if (problems.isEmpty()) {
        st.row().apply {
            icon(R.drawable.ic_check, C.SUCCESS, 42)
            val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
            t.text("System is running", 15f, bold = true)
            t.text("SMS and USSD are handled automatically", 12f, color = C.MUTED)
        }
    } else {
        st.row().apply {
            icon(R.drawable.ic_warning, C.WARNING, 42)
            text("${problems.size} issues need fixing", 15f, bold = true)
        }
        problems.forEach { (label, action) -> st.button(label, outlined = true) { action() } }
    }
    st.row().apply {
        setPadding(0, dp(8), 0, 0)
        val ok = prefs.lastSyncError.isBlank() && prefs.lastSyncOk > 0
        icon(R.drawable.ic_sms, if (ok) C.SUCCESS else C.WARNING, 28)
        text(
            if (prefs.lastSyncOk > 0) "Portal: ${prefs.userName}  •  sync ${DateFormat.format("HH:mm:ss", prefs.lastSyncOk)}"
            else "Portal: not connected yet…",
            12f, color = C.MUTED
        )
    }

    // --- Jaantuska ---
    col.sectionTitle("Sales, last 7 days")
    val ch = col.card()
    val values = (6 downTo 0).map { db.doneBetween(dayStart(-it), dayStart(-it + 1)).first }
    val labels = (6 downTo 0).map { if (it == 0) "Today" else dayName(dayStart(-it)) }
    ch.addView(BarChartView(this, values, labels))

}

/** Saf hal dhaqdhaqaaq ah: icon status, number, xirmo, waqti, lacag. */
fun MainActivity.txnRow(
    parent: LinearLayout, t: Txn, names: Map<Long, String>, showNote: Boolean, compact: Boolean = false, onClick: () -> Unit
) {
    val (ic, color, label) = if (failedSend(t)) Triple(R.drawable.ic_error, C.DANGER, "Not sent") else statusStyle(t.status)
    val r = parent.row()
    r.setPadding(0, dp(if (compact) 3 else 6), 0, dp(if (compact) 3 else 6))
    r.setOnClickListener { onClick() }
    r.icon(ic, color, if (compact) 36 else 42)

    val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    r.addView(mid, LinearLayout.LayoutParams(0, WRAP, 1f))
    mid.text(t.phone.ifBlank { "(no number)" }.let { p -> if (p.length == 9 && p.all { it.isDigit() }) p.chunked(3).joinToString(" ") else p }, if (compact) 15f else 16f, bold = true)
    val bundle = t.bundleId?.let { names[it] } ?: "No bundle chosen"
    val ago = android.text.format.DateUtils.getRelativeTimeSpanString(t.created, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS, android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE)
    mid.text(if (!showNote && (t.status == Status.WAITING || t.status == Status.REJECTED) && t.note.isNotBlank()) plainReason(BundleInfo.mask(Prefs(this), t.note), t.amount)
        else "$bundle  •  $ago", 12.5f, color = C.MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    if (showNote && t.note.isNotBlank()) mid.text(if (t.status == Status.WAITING) plainReason(BundleInfo.mask(Prefs(this), t.note), t.amount) else BundleInfo.mask(Prefs(this), t.note), 12.5f, bold = t.status == Status.WAITING, color = color).apply {
        maxLines = 2; ellipsize = TextUtils.TruncateAt.END
    }

    val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
    r.addView(right, LinearLayout.LayoutParams(WRAP, WRAP))
    right.text("$" + fmt(t.amount), if (compact) 15f else 16f, bold = true).gravity = Gravity.END
    // sold at a customer's special price → show the discount
    if (t.status == Status.DONE && t.amount > 0) t.bundleId?.let { Db.get(this).bundle(it) }?.let { b ->
        val d = b.price - t.amount
        if (d > 0.004) right.text("−$" + fmt(Math.round(d * 100) / 100.0) + " discount", 11.5f, bold = true, color = C.SUCCESS).gravity = Gravity.END
    }
    right.pill(label, color)
}

// ===================== Waiting list & Taariikhda =====================

fun MainActivity.buildTxns(col: LinearLayout, waiting: Boolean) {
    val db = Db.get(this)
    val names = db.bundles().associateBy({ it.id }, { it.name })
    val walletReviews = if (waiting && WalletProtocol.ENABLED)
        WalletStore(db).reviewTransactions(Prefs(this).walletTenantId) else emptyList()
    if (walletReviews.isNotEmpty()) {
        col.text("Wallet renewals to review", 16f, bold = true, color = C.WARNING)
        col.text("Open an item to inspect unverified operator messages. Confirm the outcome in the portal.",
            12f, color = C.MUTED)
        walletReviews.forEach { t ->
            val card = col.card()
            txnRow(card, t, names, showNote = true) { details(t, names) }
        }
    }

    if (!waiting) {
        val search = col.input("Search phone or reference…", historyQuery, InputType.TYPE_CLASS_TEXT)
        val searchHandler = android.os.Handler(android.os.Looper.getMainLooper())
        var task: Runnable? = null
        if (restoreHistorySearch) {
            restoreHistorySearch = false
            search.post {
                search.requestFocus()
                search.setSelection(historySearchCursor.coerceIn(0, search.text?.length ?: 0))
                (getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                    ?.showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                task?.let(searchHandler::removeCallbacks)
                val q = s?.toString()?.trim().orEmpty()
                historySearchCursor = search.selectionStart.coerceAtLeast(0)
                task = Runnable {
                    if (historyQuery != q) { historyQuery = q; restoreHistorySearch = true; refresh() }
                }.also { searchHandler.postDelayed(it, 180) }
            }
        })
        val dateRow = col.row()
        dateRow.text(historyDate?.let { "Date: " + DateFormat.format("dd MMM yyyy", it) } ?: "Date: all",
            13f, bold = true, color = C.PRIMARY).apply {
            setPadding(dp(6), dp(10), dp(16), dp(10))
            setOnClickListener {
                val day = Calendar.getInstance().apply { timeInMillis = historyDate ?: System.currentTimeMillis() }
                android.app.DatePickerDialog(this@buildTxns, { _, year, month, date ->
                    historyDate = Calendar.getInstance().apply {
                        set(year, month, date, 0, 0, 0); set(Calendar.MILLISECOND, 0)
                    }.timeInMillis
                    refresh()
                }, day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH)).show()
            }
        }
        if (historyDate != null) dateRow.text("Clear date", 13f, color = C.MUTED).setOnClickListener {
            historyDate = null; refresh()
        }
        val filters = listOf(
            null to "All", Status.DONE to "Sent", Status.WAITING to "Waiting",
            Status.QUEUED to "Queue", FILTER_USSD_JOBS to "USSD jobs",
            Status.FORWARD to "Forwarded", Status.REFUNDED to "Refunded",
            Status.REJECTED to "Not sent"
        )
        val group = ChipGroup(this).apply { isSingleLine = true; isSingleSelection = true }
        filters.forEach { (st, label) ->
            group.addView(Chip(this).apply {
                text = label
                isCheckable = true
                isChecked = historyFilter == st
                setOnClickListener { historyFilter = st; refresh() }
            })
        }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(group)
        })
    }

    val allItems = when {
        waiting -> db.txns(Status.WAITING)
        else -> {
            val statuses = when (historyFilter) {
                FILTER_USSD_JOBS -> listOf(Status.QUEUED, Status.SENDING)
                null -> null
                else -> listOfNotNull(historyFilter)
            }
            val end = historyDate?.let { Calendar.getInstance().apply { timeInMillis = it; add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis }
            db.searchHistory(statuses, historyQuery, historyDate, end)
        }
    }
    val list = if (waiting && waitFailedOnly) allItems.filter(::failedSend) else allItems
    if (allItems.isEmpty()) {
        if (waiting) {
            if (walletReviews.isEmpty()) col.emptyState(R.drawable.ic_check, "The waiting list is empty",
                "Payments without an available customer bundle come here for your decision.")
        } else if (historyFilter == FILTER_USSD_JOBS) col.emptyState(R.drawable.ic_queue, "No USSD jobs",
            "Queued and active USSD jobs will appear here.")
        else col.emptyState(R.drawable.ic_history, "Nothing found", "No activity in this section yet.")
        return
    }

    if (waiting) {
        val total = allItems.sumOf { it.amount }
        val info = col.card(bg = alpha(C.WARNING, 22), stroke = false)
        info.row().apply {
            icon(R.drawable.ic_hourglass, C.WARNING, 36)
            text("${allItems.size} payments awaiting your decision  •  $${fmt(total)}", 14f, bold = true)
                .layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
        val filters = ChipGroup(this).apply { isSingleLine = true; isSingleSelection = true }
        listOf(false to "All (${allItems.size})", true to "Failed / unconfirmed (${allItems.count(::failedSend)})").forEach { (failed, label) ->
            filters.addView(Chip(this).apply {
                text = label; isCheckable = true; isChecked = waitFailedOnly == failed
                setOnClickListener { waitFailedOnly = failed; waitSelect = false; waitPicked.clear(); refresh() }
            })
        }
        info.addView(filters)
        if (list.isEmpty()) {
            col.emptyState(R.drawable.ic_check, "No failed sends", "Failed and unconfirmed sends will appear here.")
            return
        }
        info.row().apply {
            setPadding(0, dp(8), 0, 0)
            fun chipBtn(t: String, on: Boolean, go: () -> Unit) = addView(TextView(context).apply {
                text = t; textSize = 13f; setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER
                setTextColor(if (on) C.WHITE else C.TEXT); setPadding(dp(12), dp(8), dp(12), dp(8))
                background = GradientDrawable().apply { cornerRadius = dp(12f); setColor(if (on) C.PRIMARY else C.CARD); setStroke(dp(1), C.BORDER) }
                setOnClickListener { go() }
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
            chipBtn(if (waitSelect) "✕ Done selecting" else "☑ Select", waitSelect) { waitSelect = !waitSelect; waitPicked.clear(); refresh() }
            if (waitSelect) chipBtn("All", false) { waitPicked.clear(); waitPicked.addAll(list.map { it.id }); refresh() }
            else chipBtn("Clear list", false) { clearWaitingDialog(list) }
        }
        if (!waitSelect) col.text("← swipe left to reject  ·  swipe right to send →", 12f, color = C.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(8)) }
        if (waitSelect && waitPicked.isNotEmpty()) {
            val picked = list.filter { it.id in waitPicked }
            val sb = col.card(bg = alpha(C.PRIMARY, 18), stroke = false)
            sb.row().apply {
                text("${picked.size} selected · $" + fmt(Math.round(picked.sumOf { it.amount } * 100) / 100.0), 14.5f, bold = true).layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                text("Reject", 14f, bold = true, color = C.DANGER).apply { setPadding(dp(10), dp(6), dp(10), dp(6)); setOnClickListener { waitReject(picked) } }
                text("Send", 14f, bold = true, color = C.WHITE).apply { setPadding(dp(14), dp(8), dp(14), dp(8))
                    background = GradientDrawable().apply { cornerRadius = dp(12f); setColor(C.PRIMARY) }; setOnClickListener { waitSend(picked) } }
            }
        }
    } else {
        col.text("${list.size} payments", 13f, color = C.MUTED).setPadding(dp(4), dp(10), 0, 0)
    }

    var lastDay = ""
    val dayFmt = java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.ENGLISH)
    fun dayKey(ms: Long) = android.text.format.DateFormat.format("yyyyMMdd", ms).toString()
    val today = dayKey(System.currentTimeMillis()); val yday = dayKey(System.currentTimeMillis() - 86_400_000L)
    val byDay = if (waiting) emptyMap() else list.groupBy { dayKey(it.created) }
    for (t in list) {
        if (!waiting) {
            val k = dayKey(t.created)
            if (k != lastDay) {
                lastDay = k
                val day = byDay[k].orEmpty(); val sent = day.filter { it.status == Status.DONE }
                val label = when (k) { today -> "TODAY"; yday -> "YESTERDAY"; else -> dayFmt.format(java.util.Date(t.created)).uppercase() }
                val h = col.row().apply { setPadding(dp(6), dp(if (col.childCount > 2) 16 else 8), dp(6), dp(6)) }
                h.text("$label · ${sent.size} sent" + (if (day.size > sent.size) " · ${day.size - sent.size} other" else ""), 12.5f, bold = true, color = C.MUTED)
                    .apply { letterSpacing = 0.04f }.layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                h.text("$" + fmt(Math.round(sent.sumOf { it.amount } * 100) / 100.0), 13.5f, bold = true, color = C.SUCCESS)
            }
        }
        val c = col.card()
        if (waiting && waitSelect) {
            val on = t.id in waitPicked
            (c.parent as? com.google.android.material.card.MaterialCardView)?.apply { strokeWidth = dp(if (on) 2 else 0); strokeColor = C.PRIMARY }
            txnRow(c, t, names, showNote = true) { if (on) waitPicked.remove(t.id) else waitPicked.add(t.id); refresh() }
            continue
        }
        txnRow(c, t, names, showNote = true) { if (t.status == Status.WAITING) decide(t) else details(t, names) }
        if (waiting) swipeable(c.parent as View, t)
    }
}

/** Which bundle + number a waiting payment would go to without asking (null = the dealer has to choose). */
fun MainActivity.autoChoice(t: Txn): Pair<Xirmo, String>? {
    val db = Db.get(this); val prefs = Prefs(this)
    val payer = t.payer.ifBlank { t.phone }
    val cust = db.customerFor(SmsParser.normalizePhone(prefs, payer))
    val all = db.bundles(true)
    val b = t.bundleId?.let { id -> all.firstOrNull { it.id == id } }
        ?: cust?.allBundles?.mapNotNull { id -> all.firstOrNull { it.id == id } }?.firstOrNull { kotlin.math.abs(cust.priceOf(it) - t.amount) < 0.001 }
        ?: return null
    val num = SomaliPhone.normalize(cust?.dataPhone ?: t.phone.ifBlank { payer })
    return if (SomaliPhone.isValid(num)) b to num else null
}

fun MainActivity.waitSend(list: List<Txn>) {
    val db = Db.get(this); val prefs = Prefs(this)
    val ok = list.mapNotNull { t -> autoChoice(t)?.let { t to it } }
    val retry = ok.count { it.first.attempts > 0 || failedSend(it.first) }
    val underpaid = ok.count { (t, choice) ->
        val customer = db.customerFor(SmsParser.normalizePhone(prefs, t.payer.ifBlank { t.phone }))
        Incoming.underpaid(t.amount, customer?.priceOf(choice.first) ?: choice.first.price)
    }
    val go = {
        ok.forEach { (t, c) -> if (t.attempts > 0) db.bumpAttempts(t.id)
            db.update(t.id, Status.sendStatus(prefs), "Approved by dealer (swipe)", c.first.id, c.second)
            Audit.log(prefs, "dir", "${t.payer.ifBlank { t.phone }} $${fmt(t.amount)} → ${c.second} (${c.first.name})") }
        val skipped = list.size - ok.size
        Toast.makeText(this, L("${ok.size} sent to the queue") + if (skipped > 0) L(" · $skipped need a bundle choice — open them") else "", Toast.LENGTH_LONG).show()
        waitPicked.clear(); waitSelect = false; SyncManager.syncSoon(this); QueueManager.kick(this); refresh()
    }
    if (ok.isEmpty()) { Toast.makeText(this, L("Open each one and choose the bundle"), Toast.LENGTH_LONG).show(); if (list.size == 1) decide(list[0]); return }
    if (retry > 0 || underpaid > 0) MaterialAlertDialogBuilder(this).setTitle(L("Review before sending"))
        .setMessage(listOf(
            if (retry > 0) "$retry were tried before. Check that the bundle did not arrive before resending." else "",
            if (underpaid > 0) "$underpaid payments are below the selected bundle price." else ""
        ).filter { it.isNotBlank() }.joinToString("\n\n"))
        .setPositiveButton(L("Send anyway")) { _, _ -> go() }.setNegativeButton(L("Cancel"), null).show()
    else go()
}

fun MainActivity.waitReject(list: List<Txn>) {
    val db = Db.get(this); val prefs = Prefs(this)
    MaterialAlertDialogBuilder(this).setTitle(L(if (list.size == 1) "Reject this payment?" else "Reject ${list.size} payments?"))
        .setMessage(L("No bundle is sent and the money is not returned automatically."))
        .setPositiveButton(L("Reject")) { _, _ ->
            list.forEach { t -> db.update(t.id, Status.REJECTED, "Rejected by dealer"); Audit.log(prefs, "celi", "${t.payer.ifBlank { t.phone }} $${fmt(t.amount)}"); Notif.cancelPayment(this, t.id) }
            waitPicked.clear(); waitSelect = false; SyncManager.syncSoon(this); refresh()
        }.setNegativeButton(L("Cancel"), null).show()
}

/** Swipe a waiting card: right = send (when the bundle is known), left = reject. A tap still opens it. */
@android.annotation.SuppressLint("ClickableViewAccessibility")
fun MainActivity.swipeable(card: View, t: Txn) {
    val parent = card.parent as? LinearLayout ?: return
    val idx = parent.indexOfChild(card)
    val lp = card.layoutParams
    parent.removeView(card)
    val frame = android.widget.FrameLayout(this)
    val auto = autoChoice(t) != null
    fun side(txt: String, col: Int, g: Int) = TextView(this).apply {
        text = txt; textSize = 15f; setTextColor(C.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD)
        gravity = g or Gravity.CENTER_VERTICAL; setPadding(dp(22), 0, dp(22), 0)
        background = GradientDrawable().apply { cornerRadius = dp(28f); setColor(col) }; visibility = View.INVISIBLE
    }
    val left = side(if (auto) "✓ Send" else "Choose ›", if (auto) C.SUCCESS else C.PRIMARY, Gravity.START)
    val right = side("Reject ✕", C.DANGER, Gravity.END)
    frame.addView(left, android.widget.FrameLayout.LayoutParams(MATCH, MATCH)); frame.addView(right, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
    (card.layoutParams as? LinearLayout.LayoutParams)?.let { card.layoutParams = android.widget.FrameLayout.LayoutParams(MATCH, WRAP) }
    frame.addView(card)
    parent.addView(frame, idx, lp)
    val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
    var x0 = 0f; var dragging = false
    // the row inside the card is the clickable view → it gets the touches
    val target = ((card as? ViewGroup)?.getChildAt(0) as? ViewGroup)?.getChildAt(0) ?: card
    target.setOnTouchListener { v, e ->
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { x0 = e.rawX; dragging = false; false }
            android.view.MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - x0
                if (!dragging && kotlin.math.abs(dx) > slop * 2) { dragging = true; v.parent?.requestDisallowInterceptTouchEvent(true); v.isPressed = false; v.cancelLongPress() }
                if (dragging) { card.translationX = dx; left.visibility = if (dx > 0) View.VISIBLE else View.INVISIBLE; right.visibility = if (dx < 0) View.VISIBLE else View.INVISIBLE }
                dragging
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                if (!dragging) false else {
                    val dx = e.rawX - x0; val w = card.width.coerceAtLeast(1)
                    card.animate().translationX(0f).setDuration(160).withEndAction { left.visibility = View.INVISIBLE; right.visibility = View.INVISIBLE }.start()
                    if (e.actionMasked == android.view.MotionEvent.ACTION_UP) {
                        if (dx > w * 0.35f) { v.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM); if (auto) waitSend(listOf(t)) else decide(t) }
                        else if (dx < -w * 0.35f) { v.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM); waitReject(listOf(t)) }
                    }
                    dragging = false; true
                }
            }
            else -> false
        }
    }
}

fun MainActivity.details(t: Txn, names: Map<Long, String>) {
    val (_, _, label) = statusStyle(t.status)
    val note = BundleInfo.mask(Prefs(this), t.note).trim()
    val walletReceipt = WalletStore(Db.get(this)).receipt(t.id)
    val evidence = if (WalletProtocol.ENABLED && walletReceipt?.tenant == Prefs(this).walletTenantId)
        WalletStore(Db.get(this)).evidence(walletReceipt.tenant, t.id) else emptyList()
    MaterialAlertDialogBuilder(this)
        .setTitle("#${t.id}  •  $label")
        .setIcon(statusStyle(t.status).first)
        .setMessage(buildString {
            append(
            "Number: ${t.phone.ifBlank { "—" }}\nLacag: $${fmt(t.amount)}\n" +
                "Bundle: ${t.bundleId?.let { names[it] } ?: "—"}\nTransaction: ${walletReceipt?.reference ?: t.txid}"
            )
            if (note.isNotBlank()) {
                append("\n\n").append(note.take(220))
                if (note.length > 220) append("…")
            }
            if (t.sms.isNotBlank()) {
                append("\n\nSMS: ").append(t.sms.take(120))
                if (t.sms.length > 120) append("…")
            }
            if (evidence.isNotEmpty()) {
                append("\n\nUnverified messages from the same SIM (not proof of this renewal):")
                evidence.forEach {
                    append("\n\n").append(it.sender).append(" • ")
                        .append(DateFormat.format("dd MMM yyyy HH:mm", it.receivedAt))
                        .append("\n").append(it.body)
                }
            }
        })
        .setPositiveButton("Close", null)
        .apply {
            if (t.status == Status.DONE || (t.status == Status.DEPOSIT && walletReceipt?.confirmed == true)) {
                setNegativeButton(L("La wadaag e-rasiidka")) { _, _ -> shareReceipt(t) }
            }
            val b = t.bundleId?.let { id -> Db.get(this@details).bundles(true).firstOrNull { it.id == id } }
            if (t.status == Status.DONE && walletReceipt == null &&
                WalletStore(Db.get(this@details)).commandForTxn(t.id) == null) {
                setNeutralButton("More actions") { _, _ ->
                    val actions = mutableListOf("Prepare customer SMS")
                    if (t.phone.isNotBlank()) actions.add("Send bundle again")
                    MaterialAlertDialogBuilder(this@details)
                        .setTitle("More actions")
                        .setItems(actions.toTypedArray()) { _, which ->
                            if (which == 0) customerMessage(t)
                            else manualSend(b, t.phone)
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
        }
        .show()
}

internal object CustomerMessage {
    fun recipients(t: Txn): List<Pair<String, String>> {
        val payer = SomaliPhone.normalize(t.payer).takeIf(SomaliPhone::isValid)
        val bundle = SomaliPhone.normalize(t.phone).takeIf(SomaliPhone::isValid)
        return when {
            payer != null && payer == bundle -> listOf("Payment / bundle number" to payer)
            else -> listOfNotNull(payer?.let { "Payment number" to it }, bundle?.let { "Bundle number" to it })
        }
    }

    fun body(company: String, contact: String) =
        "Hello, $company: your bundle order is marked sent. Contact us: $contact"
}

private fun MainActivity.customerMessage(t: Txn) {
    val prefs = Prefs(this)
    val owner = ReceiptBranding.owner(prefs)
    val contact = prefs.receiptContact.trim()
    if (owner == null || contact.isBlank() || prefs.licenseTenant.isBlank()) {
        Toast.makeText(this, L("Sign in, sync your company and set its receipt contact in Settings first."), Toast.LENGTH_LONG).show()
        return
    }
    val recipients = CustomerMessage.recipients(t)
    if (recipients.isEmpty()) {
        Toast.makeText(this, L("No valid customer number is available for this transaction."), Toast.LENGTH_LONG).show()
        return
    }
    val tenant = prefs.licenseTenant
    MaterialAlertDialogBuilder(this)
        .setTitle("Choose the customer number")
        .setItems(recipients.map { "${it.first}: ${it.second}" }.toTypedArray()) { _, index ->
            val number = recipients[index].second
            MaterialAlertDialogBuilder(this)
                .setTitle("Prepare customer SMS?")
                .setMessage("Company: ${owner.company}\nTo: $number\n\nOnly continue if this transaction belongs to this company and the customer agreed to receive this message. SMS charges may apply.\n\nYour messaging app will open with a draft. You must review and send it there; sending or delivery is not tracked.")
                .setPositiveButton("Open SMS draft") { _, _ ->
                    val current = Db.get(this).txn(t.id)
                    if (ReceiptBranding.owner(prefs) != owner || prefs.licenseTenant != tenant ||
                        prefs.receiptContact.trim() != contact || current?.status != Status.DONE ||
                        CustomerMessage.recipients(current).none { it.second == number }) {
                        Toast.makeText(this, L("The company or transaction changed. Open the transaction again."), Toast.LENGTH_LONG).show()
                    } else {
                        val intent = android.content.Intent(android.content.Intent.ACTION_SENDTO,
                            android.net.Uri.fromParts("smsto", number, null))
                            .putExtra("sms_body", CustomerMessage.body(owner.company, contact))
                        try {
                            startActivity(intent)
                        } catch (e: android.content.ActivityNotFoundException) {
                            android.util.Log.e("CustomerMessage", "No SMS app is available", e)
                            Toast.makeText(this, L("No SMS app is available to open the draft."), Toast.LENGTH_LONG).show()
                        } catch (e: SecurityException) {
                            android.util.Log.e("CustomerMessage", "Cannot open the SMS app", e)
                            Toast.makeText(this, L("Could not open the SMS app."), Toast.LENGTH_LONG).show()
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        .setNegativeButton("Cancel", null)
        .show()
}

fun MainActivity.shareReceipt(t: Txn) {
    val prefs = Prefs(this)
    val walletReceipt = WalletStore(Db.get(this)).receipt(t.id)
    if (walletReceipt != null && (!walletReceipt.confirmed || walletReceipt.tenant != prefs.walletTenantId)) {
        Toast.makeText(this, L("This wallet receipt is not confirmed for the current company."), Toast.LENGTH_LONG).show()
        return
    }
    if (t.status != Status.DONE && !(t.status == Status.DEPOSIT && walletReceipt?.confirmed == true)) return
    val company = prefs.licenseName.trim()
    val contact = prefs.receiptContact
    if (company != prefs.licenseName.trim()) {
        Toast.makeText(this, L("Company changed. Please try sharing again."), Toast.LENGTH_LONG).show()
        return
    }
    if (company.isBlank() || prefs.userLogin.isBlank() || contact.isBlank()) {
        MaterialAlertDialogBuilder(this)
            .setTitle(L("Set up your receipt"))
            .setMessage(L(if (company.isBlank()) "Sync your company name, then set the receipt contact in Settings."
                else "Add $company's customer-facing contact in Settings before sharing a receipt."))
            .setPositiveButton(L("Settings")) { _, _ -> startActivity(android.content.Intent(this, SettingsActivity::class.java)) }
            .setNegativeButton(L("Cancel"), null).show()
        return
    }
    val db = Db.get(this)
    val customer = db.customerFor(SmsParser.normalizePhone(prefs, t.payer.ifBlank { t.phone }))?.name
        ?.takeIf { it.isNotBlank() && !it.startsWith("Customer ") }
    val phone = SomaliPhone.normalize(t.phone).takeIf(SomaliPhone::isValid)?.chunked(3)?.joinToString(" ") ?: t.phone
    val bundle = t.bundleId?.let { db.bundle(it)?.name }?.takeIf { it.isNotBlank() } ?: "—"
    val date = DateFormat.format("dd MMM yyyy, HH:mm", t.updated.takeIf { it > 0 } ?: t.created).toString()
    try {
        val receiptTxn = if (walletReceipt?.reference != null) t.copy(txid = walletReceipt.reference) else t
        val file = ReceiptImage.save(this, receiptTxn, customer ?: "Customer", phone, bundle, date, company, contact,
            walletReceipt?.kind ?: ReceiptImage.Kind.PAYMENT)
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", file)
        val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            putExtra(android.content.Intent.EXTRA_TEXT, "$company • ${bundle} • $${fmt(t.amount)}")
            clipData = android.content.ClipData.newUri(contentResolver, "Receipt", uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(android.content.Intent.createChooser(share, L("La wadaag e-rasiidka")))
    } catch (e: android.content.ActivityNotFoundException) {
        android.util.Log.e("ReceiptShare", "No app is available to share the e-receipt", e)
        Toast.makeText(this, L("Ma jiro app lagu wadaagi karo e-rasiidka."), Toast.LENGTH_LONG).show()
    } catch (e: java.io.IOException) {
        android.util.Log.e("ReceiptShare", "Could not create the e-receipt image", e)
        Toast.makeText(this, L("E-rasiidka lama diyaarin karin"), Toast.LENGTH_LONG).show()
    } catch (e: SecurityException) {
        android.util.Log.e("ReceiptShare", "Could not access the e-receipt image", e)
        Toast.makeText(this, L("E-rasiidka lama diyaarin karin"), Toast.LENGTH_LONG).show()
    } catch (e: IllegalArgumentException) {
        android.util.Log.e("ReceiptShare", "Invalid e-receipt file location", e)
        Toast.makeText(this, L("E-rasiidka lama diyaarin karin"), Toast.LENGTH_LONG).show()
    }
}

/**
 * Dealer-ka ayaa go'aan ka gaaraya (kadib marka uu macmiilka la xaqiijiyo ama fariinta shirkadda arko):
 *  • Dir / Dir mar kale (retry)  • Waa la diray (xaqiijin, dib ha loo dirin)
 *  • Celi + lacag celi (USSD → number-kii lacagta soo diray)  • Celi oo keliya
 */
fun MainActivity.decideSheet(t: Txn) {
    val db = Db.get(this)
    val prefs = Prefs(this)
    val bundles = db.bundles(true)
    val payer = t.payer.ifBlank { t.phone }
    val retry = t.attempts > 0 || t.note.hasAny("Fashil", "Failed") || t.note.hasAny("lama hubin", "unconfirmed") || t.note.hasAny("Jawaabta:", "Reply:")
    val f = FormSheet(this, "Payment received", "From $payer" + Operators.walletLabel(prefs, t.sms, payer).let { if (it.isNotBlank()) " ($it)" else "" } + "  •  ${DateFormat.format("dd/MM HH:mm", t.created)}",
        R.drawable.ic_money, C.WARNING, badge = "$" + fmt(t.amount))
    if (t.note.isNotBlank()) {
        f.info("Why it's waiting: " + plainReason(BundleInfo.mask(Prefs(this), t.note), t.amount), C.WARNING, bold = true)
        f.info(BundleInfo.mask(Prefs(this), t.note.substringBefore("— Tallaabooyinka").trim()), C.MUTED)
    }
    if (retry) f.info("⚠️ Already attempted${if (t.attempts > 0) " (${t.attempts + 1}×)" else ""}. First check with the customer or the operator message that the bundle wasn't delivered.", C.DANGER, bold = true)
    if (t.sms.isNotBlank()) f.info("💬 " + t.sms, C.MUTED)
    // Haddii lacag-bixiyaha hadda la diiwaangeliyay → number-ka datadiisa iyo xirmadiisa ayaa hore loo doortaa
    val cust = db.customerFor(SmsParser.normalizePhone(prefs, payer))
    if (cust != null) f.info("✅ Registered customer: ${cust.name.ifBlank { cust.dataPhone }} → ${cust.dataPhone}" +
        (cust.bundleId?.let { id -> bundles.firstOrNull { it.id == id }?.let { " • ${it.name}" } } ?: ""), C.SUCCESS, bold = true)
    val phone = f.field("Data number to load", cust?.dataPhone ?: t.phone, PHONE, SomaliPhone.HINT, R.drawable.ic_people)
    f.section("Choose a bundle")
    val preId = t.bundleId ?: cust?.bundleId?.takeIf { id -> bundles.any { it.id == id && kotlin.math.abs(it.price - t.amount) < 0.001 } }
    val pick = f.bundlePicker(bundles, bundles.indexOfFirst { it.id == preId }, allowAuto = false)
    val known = db.customerFor(SmsParser.normalizePhone(prefs, payer)) != null
    val hasAtPrice = cust?.allBundles?.any { id -> db.bundle(id)?.let { kotlin.math.abs(cust.priceOf(it) - t.amount) < 0.001 } == true } == true
    val reg = if (!known) f.body.check("👤 Register customer — $${fmt(t.amount)} → this bundle, automatically next time", true)
        else if (!hasAtPrice) f.body.check("💾 Remember for this customer: $${fmt(t.amount)} → this bundle, always", true) else null
    f.actions(if (retry) "Send again" else if (reg != null) "Register & send" else "Send bundle", R.drawable.ic_send, onPrimary = {
        val num = SomaliPhone.normalize(phone.text.toString())
        val b = bundles.getOrNull(pick())
        when {
            !SomaliPhone.isValid(num) -> { f.error("📞 ${SomaliPhone.ERROR}"); false }
            b == null -> { f.error("🏷 Choose a bundle"); false }
            else -> {
                MaterialAlertDialogBuilder(this)
                    .setTitle(if (retry) "Resend?" else "Confirm")
                    .setMessage("Send ${b.name} to $num?" + if (retry) "\n\nMake sure it didn't go out the first time — otherwise the customer gets two bundles." else "")
                    .setPositiveButton("Yes, send") { _, _ ->
                        if (retry) db.bumpAttempts(t.id)
                        if (reg?.isChecked == true) registerCustomer(SmsParser.normalizePhone(prefs, payer), num, b.id)
                        db.update(t.id, Status.sendStatus(prefs), if (retry) "Dealer: resent (retry)" else "Approved by dealer", b.id, num); Notif.cancelPayment(this, t.id)
                        Audit.log(prefs, if (retry) "retry" else "dir", "$payer $${fmt(t.amount)} → $num (${b.name})")
                        // Customer just saved → their other waiting payments go out too (this one is no longer Waiting)
                        if (reg?.isChecked == true) try { Incoming.recheckUnregistered(this) } catch (_: Exception) {}
                        SyncManager.syncSoon(this); QueueManager.kick(this); refresh()
                        f.dlg.dismiss()
                    }
                    .setNegativeButton("No", null).show()
                false
            }
        }
    }, secondary = "More…" to { moreActions(t, payer) })
    f.show()
}

/** Waa la diray • Celi + lacag celi • Celi oo keliya */
fun MainActivity.moreActions(t: Txn, payer: String) {
    val db = Db.get(this)
    val prefs = Prefs(this)
    val canRefund = Refund.pick(this, prefs, t) != null && prefs.deviceRole != "send"
    val items = mutableListOf(
        "✓  Sent (confirmed by operator message)" to {
            confirm("Mark as sent?", "This order won't be resent. Only do this if you're sure the customer received the bundle.") {
                db.update(t.id, Status.DONE, "Dealer: manually confirmed (sent)"); Notif.cancelPayment(this, t.id)
                Audit.log(prefs, "xaqiiji", "$payer $${fmt(t.amount)} — sent")
                val reply = lastUssdReply(t.note)
                if (reply.length >= 6 && UssdErrors.explain(reply) == null) learnSuccessDialog(reply)
            }
        },
        (if (canRefund) "↩  Reject + refund $payer ($${fmt(t.amount)})"
         else "↩  Reject + refund (portal Settings: refund not set up)") to {
            if (!canRefund) {
                android.widget.Toast.makeText(this, L("The admin must set up \"Refund\" (portal → Settings)"), android.widget.Toast.LENGTH_LONG).show()
            } else confirm("Refund $${fmt(t.amount)} to $payer?",
                "The money is refunded via USSD (${Operators.of(prefs, payer) ?: ""}) with your PIN. Check the number and amount.") {
                db.update(t.id, Status.REFUND_QUEUED, "Dealer: refund"); Notif.cancelPayment(this, t.id)
                Audit.log(prefs, "celi+lacag", "$payer $${fmt(t.amount)}")
            }
        },
        "✕  Reject only (no refund)" to {
            confirm("Reject this payment?", "No bundle will be sent and the money won't be refunded automatically.") {
                db.update(t.id, Status.REJECTED, "Rejected by dealer"); Notif.cancelPayment(this, t.id)
                Audit.log(prefs, "celi", "$payer $${fmt(t.amount)}")
            }
        }
    )
    MaterialAlertDialogBuilder(this)
        .setTitle("$payer • $${fmt(t.amount)}")
        .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
        .setNegativeButton("Close", null)
        .show()
}

private fun MainActivity.confirm(title: String, msg: String, ok: () -> Unit) {
    MaterialAlertDialogBuilder(this).setTitle(title).setMessage(msg)
        .setPositiveButton("Yes") { _, _ -> ok(); SyncManager.syncSoon(this); QueueManager.kick(this); refresh() }
        .setNegativeButton("No", null)
        .show()
}

fun MainActivity.manualSend(pre: Xirmo? = null, prePhone: String = "") {
    if (!Prefs(this).can("send")) { android.widget.Toast.makeText(this, L("You don't have permission to send bundles by hand"), android.widget.Toast.LENGTH_LONG).show(); return }
    val bundles = Db.get(this).bundles(true)
    if (bundles.isEmpty()) {
        MaterialAlertDialogBuilder(this).setMessage("Add a bundle first (Bundles).")
            .setPositiveButton("OK") { _, _ -> selectTab(R.id.nav_bundles) }.show()
        return
    }
    val prefs = Prefs(this)
    val f = FormSheet(this, if (prePhone.isNotBlank()) "Send again" else "Send bundle",
        if (prePhone.isNotBlank()) "Same customer, same bundle — check and send" else "Send manually to a customer", R.drawable.ic_send)
    val phone = f.field("Customer number", prePhone, PHONE, SomaliPhone.HINT, R.drawable.ic_people)
    // ⚡ quick picks: paste, recent numbers, top bundles
    val db0 = Db.get(this)
    val names0 = db0.customers().associateBy({ it.dataPhone }, { it.name })
    val done = db0.txns(Status.DONE, 400)
    val recent = done.map { SomaliPhone.normalize(it.phone) }.filter(SomaliPhone::isValid).distinct().take(6)
    val since = System.currentTimeMillis() - 30L * 86_400_000L
    val top = done.filter { it.created >= since && it.bundleId != null }.groupingBy { it.bundleId!! }.eachCount()
        .entries.sortedByDescending { it.value }.mapNotNull { e -> bundles.firstOrNull { it.id == e.key } }.take(4)
    fun quickChip(group: com.google.android.material.chip.ChipGroup, label: String, tint: Int, tap: () -> Unit) = group.addView(Chip(this).apply {
        text = label; textSize = 12.5f; setTypeface(typeface, android.graphics.Typeface.BOLD); chipMinHeight = dp(34f)
        chipBackgroundColor = android.content.res.ColorStateList.valueOf(alpha(tint, if (C.dark) 50 else 26)); setTextColor(if (C.dark) C.TEXT else tint)
        chipStrokeWidth = 0f; setOnClickListener { it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); tap() } })
    val numRow = com.google.android.material.chip.ChipGroup(this).apply { chipSpacingHorizontal = dp(6); chipSpacingVertical = dp(2) }
    f.body.addView(numRow)
    quickChip(numRow, "📋 Paste", C.PRIMARY) {
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        val txt = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        val digits = SomaliPhone.normalize(txt)
        if (SomaliPhone.isValid(digits)) { phone.setText(digits); phone.setSelection(digits.length) }
        else android.widget.Toast.makeText(this, L(SomaliPhone.ERROR), android.widget.Toast.LENGTH_LONG).show()
    }
    recent.forEach { n -> quickChip(numRow, n + (names0[n]?.takeIf { it.isNotBlank() && !it.startsWith("Customer ") }?.let { " · " + it.split(" ").first() } ?: ""), C.PRIMARY) { phone.setText(n); phone.setSelection(n.length) } }
    f.section("Choose a bundle")
    val topRow = com.google.android.material.chip.ChipGroup(this).apply { chipSpacingHorizontal = dp(6); chipSpacingVertical = dp(2) }
    if (top.isNotEmpty()) f.body.addView(topRow)
    val pick = f.bundlePicker(bundles, bundles.indexOfFirst { it.id == pre?.id }, allowAuto = false)
    top.forEach { b -> quickChip(topRow, "⭐ " + b.name + "  $" + fmt(b.price), C.WARNING) { f.pickBundle?.invoke(bundles.indexOf(b)) } }
    var dupOk = ""
    f.actions("Send now", R.drawable.ic_send, onPrimary = {
        val num = SomaliPhone.normalize(phone.text.toString())
        val b = bundles.getOrNull(pick())
        val prev = if (b != null && SomaliPhone.isValid(num)) Db.get(this).recentSendTo(num, b.id, -1L) else null
        when {
            !SomaliPhone.isValid(num) -> { f.error("📞 ${SomaliPhone.ERROR}"); false }
            b == null -> { f.error("🏷 Choose a bundle"); false }
            prev != null && dupOk != "$num:${b.id}" -> {
                dupOk = "$num:${b.id}"
                f.error("⚠️ ${b.name} was sent to $num ${((System.currentTimeMillis() - prev.updated) / 1000).coerceAtLeast(1)}s ago. Tap \"Send now\" again to send it twice.")
                false
            }
            else -> {
                Db.get(this).insertTxn("M" + System.currentTimeMillis(), num, b.price, b.id, Status.sendStatus(prefs), if (prev != null) "Manual (dealer) — confirmed twice" else "Manual (dealer)", "")
                Audit.log(prefs, "dir:gacan", "$num → ${b.name}")
                SyncManager.syncSoon(this); QueueManager.kick(this); refresh()
                android.widget.Toast.makeText(this, L("➤ ${b.name} → $num"), android.widget.Toast.LENGTH_SHORT).show()
                true
            }
        }
    })
    f.show()
}

// ===================== Xirmooyinka =====================

fun MainActivity.buildBundles(col: LinearLayout) {
    val prefs = Prefs(this)
    val bundles = Db.get(this).bundles()
    col.button("Add bundle", R.drawable.ic_add) { editBundle(null) }
    col.text("", 4f)

    if (prefs.bundleErrors.isNotBlank()) {
        val e = col.card(bg = alpha(C.DANGER, 26))
        e.row().apply {
            icon(R.drawable.ic_error, C.DANGER, 36)
            text("The portal rejected:\n${prefs.bundleErrors}", 13f, bold = true, color = C.DANGER)
                .layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
        e.button("Got it", outlined = true) { prefs.bundleErrors = ""; refresh() }
    }
    val pending = try { org.json.JSONArray(prefs.pendingBundleOps).length() } catch (e: Exception) { 0 }
    if (pending > 0) col.text("⏳ $pending changes waiting to be sent to the portal (sync)", 12f, color = C.MUTED)

    if (bundles.isEmpty()) {
        col.emptyState(R.drawable.ic_tag, "No bundles yet",
            "Tap \"Add bundle\": name, operator, amount and the USSD used to send it.")
    }
    // Shaandhee shirkad (chips) — logo + tirada
    val ops = bundles.map { it.operator }.distinct()
    val sel = prefs.bundleFilter.takeIf { it in ops } ?: ""
    if (ops.size > 1) {
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val cg = ChipGroup(this).apply { isSingleLine = true; isSingleSelection = true }
        hs.addView(cg); col.addView(hs)
        (listOf("") + ops).forEach { op ->
            cg.addView(Chip(this).apply {
                text = (if (op.isBlank()) "Dhammaan" else op) + " (" + bundles.count { op.isBlank() || it.operator == op } + ")"
                isCheckable = true; isChecked = op == sel
                if (op.isNotBlank()) {
                    OpLogo.bitmap(this@buildBundles, prefs, op)?.let { chipIcon = android.graphics.drawable.BitmapDrawable(resources, it); isChipIconVisible = true }
                        ?: run { chipIcon = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(OpLogo.color(prefs, op)); setSize(dp(14), dp(14)) }; isChipIconVisible = true }
                }
                setOnClickListener { prefs.bundleFilter = op; refresh() }
            })
        }
    }
    // Kaararka xirmooyinka: laba-laba (grid), shirkad kasta qayb gaar ah
    bundles.filter { sel.isBlank() || it.operator == sel }.groupBy { it.operator }.forEach { (op, list) ->
        val hdr = col.row().apply { setPadding(dp(2), dp(14), 0, dp(10)) }
        hdr.opBadge(op.ifBlank { "Bundle" }, 28)
        hdr.text(op.ifBlank { "No operator" } + "  ·  ${list.size}", 16f, bold = true)
        list.chunked(2).forEach { pair ->
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }
            }
            col.addView(r)
            pair.forEachIndexed { i, b -> bundleTile(r, b, i == 0) }
            if (pair.size == 1) r.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(6) })
        }
    }

    col.sectionTitle("Help")
    val h = col.card(bg = alpha(C.INFO, 18))
    h.text(
        "{phone} = customer number   {pin} = your PIN\n" +
            "{amount} = the amount (0.10)   {amount*} = USSD amount (0*10)\n\n" +
            "One step (no popup):  *928*{phone}*{amount*}#\n" +
            "Menu:  USSD = *707#   Replies = 2|1|{phone}|{pin}\n\n" +
            "The USSD must start with * and end with #. Test each bundle first with \"Send bundle\" to your own number.",
        13f
    )
}

/** Kaar xirmo (grid): logo-ga shirkadda, magaca, qiimaha — midabka shirkadda (asal khafiif ah). */
fun MainActivity.bundleTile(row: LinearLayout, b: Xirmo, first: Boolean, onClick: (() -> Unit)? = null) {
    val prefs = Prefs(this)
    val oc = OpLogo.color(prefs, b.operator)
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(14))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(18f)
            setColor(if (b.active) alpha(oc, if (C.dark) 40 else 18) else alpha(C.MUTED, 30))
            setStroke(dp(1), alpha(if (b.active) oc else C.MUTED, if (C.dark) 80 else 50))
        }
        isClickable = true; isFocusable = true
        setOnClickListener { if (onClick != null) onClick() else editBundle(b) }
        layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (first) marginEnd = dp(5) else marginStart = dp(5) }
    }
    row.addView(col)
    val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    col.addView(top)
    top.opBadge(b.operator.ifBlank { "Bundle" }, 30)
    top.text(b.operator.ifBlank { "Bundle" }, 12f, bold = true, color = C.MUTED).apply { maxLines = 1 }
        .layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
    top.addView(View(this).apply {
        background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(if (b.active) C.SUCCESS else C.MUTED) }
    }, LinearLayout.LayoutParams(dp(9), dp(9)))
    col.text(b.name, 18f, bold = true).apply {
        setPadding(0, dp(12), 0, dp(2)); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; letterSpacing = -0.01f
    }
    col.text("$" + "%.2f".format(b.price), 21f, bold = true, color = if (b.active) oc else C.MUTED)
    col.text(when {
        !b.active -> "Dansan"
        b.cost > 0 -> "Faa'iido +$" + fmt(b.price - b.cost)
        else -> "Tap to send"
    }, 11.5f, bold = true, color = if (b.active && b.cost > 0) C.SUCCESS else C.MUTED)
}

fun validUssd(s: String) = Regex("^[*#].*#$").matches(s.replace(" ", ""))

fun MainActivity.editBundle(b: Xirmo?) {
    val prefs = Prefs(this)
    val db = Db.get(this)
    val f = FormSheet(this, if (b == null) "New bundle" else "Edit bundle",
        "Customer payment → bundle sent by USSD", R.drawable.ic_tag)
    val name = f.field("Bundle name", b?.name ?: "", InputType.TYPE_CLASS_TEXT, "1GB 30 days", R.drawable.ic_tag)
    f.section("Operator (sending SIM)")
    val ops = listOf("") + Operators.list(prefs).map { it.name }
    val opPick = f.chips(ops.map { it.ifBlank { "Default SIM" } }, ops.indexOf(b?.operator ?: "").coerceAtLeast(0))
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    f.body.addView(row)
    val price = f.field("Amount (USD)", b?.price?.let { fmt(it) } ?: "", NUM_DECIMAL, "1", R.drawable.ic_money)
    val cost = f.field("Purchase cost", b?.cost?.takeIf { it > 0 }?.let { fmt(it) } ?: "", NUM_DECIMAL, "0.90", R.drawable.ic_trending,
        helper = "Used to calculate profit")
    // labada goobood isku saf
    listOf(price, cost).forEach { e ->
        val til = (e.parent?.parent as? View) ?: return@forEach
        f.body.removeView(til)
        row.addView(til, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (e === price) marginEnd = dp(6) else marginStart = dp(6); topMargin = dp(10) })
    }
    val hide = !BundleInfo.canSeeUssd(prefs)
    val ussd = f.field("USSD code", if (hide) "" else b?.ussd ?: "", InputType.TYPE_CLASS_TEXT, if (hide) "Hidden — leave empty to keep" else "*928*{phone}*{amount*}#", R.drawable.ic_send,
        helper = "{phone} number  •  {amount*} amount (0*10)  •  {pin} PIN")
    val replies = f.field("Popup replies (optional)", if (hide) "" else b?.replies ?: "", InputType.TYPE_CLASS_TEXT, if (hide) "Hidden — leave empty to keep" else "{pin}  ama  1|{phone}|{pin}", R.drawable.ic_sms,
        helper = "Separate with |  — empty if it's a one-step code")
    if (hide) listOf(ussd, replies).forEach { e -> ((e.parent?.parent as? View) ?: e).visibility = View.GONE }
    if (b != null && !prefs.can("b_price") && prefs.userRole != "superadmin") price.isEnabled = false
    if (b == null && !BundleInfo.canSeeUssd(prefs)) f.info("The USSD code is added by Xirmo when the bundle is approved.", C.INFO)
    if (!BundleInfo.canSeeUssd(prefs)) f.info(if (b == null) "New bundles are sent to Xirmo for approval before phones use them." else "Changes to the name, price or USSD are sent to Xirmo for approval. The bundle keeps working as it is until then.", C.INFO)
    f.section("Delivery confirmation (this phone only)")
    val selectedType = b?.let { db.deliveryType(prefs.licenseTenant, it.id) } ?: DeliveryType.LEGACY
    val deliveryTypes = listOf(DeliveryType.LEGACY, DeliveryType.DATA, DeliveryType.AIRTIME, DeliveryType.TRANSFER) +
        if (selectedType == DeliveryType.REVIEW) listOf(DeliveryType.REVIEW) else emptyList()
    val deliveryLabels = listOf("Existing rules", "Data bundle", "Airtime sale", "MyCash transfer") +
        if (selectedType == DeliveryType.REVIEW) listOf("Review required") else emptyList()
    val deliveryPick = f.chips(deliveryLabels, deliveryTypes.indexOf(selectedType))
    val deliverySender = f.field("Confirmation SMS sender (optional)",
        b?.let { db.deliverySmsSender(prefs.licenseTenant, it.id) }.orEmpty(), InputType.TYPE_CLASS_TEXT,
        "Exact operator sender name or short code", R.drawable.ic_sms,
        helper = "Must also be in trusted SMS senders. Blank disables SMS confirmation for this type.")
    f.info("Data bundles remain unconfirmed until a verified receipt format is available. Typed SMS confirmations are checked only while sending. Set this separately on each phone.", C.INFO)
    val active = f.body.check("On — used automatically", b?.active ?: true)

    f.actions("Save bundle", R.drawable.ic_check, onPrimary = {
        val p = price.text.toString().replace(",", ".").toDoubleOrNull()
        val cst = cost.text.toString().replace(",", ".").toDoubleOrNull() ?: 0.0
        val u = if (hide) b?.ussd ?: "" else ussd.text.toString().replace(" ", "").trim()
        val rp = if (hide) b?.replies ?: "" else replies.text.toString().trim()
        val op = ops.getOrElse(opPick()) { "" }
        val nm = name.text.toString().trim()
        val deliveryType = deliveryTypes.getOrElse(deliveryPick()) { DeliveryType.LEGACY }
        val sender = deliverySender.text.toString().trim()
        val problem = when {
            nm.isBlank() -> "Enter the bundle name"
            p == null || p <= 0 -> "Enter the amount (e.g. 1 or 0.10)"
            !hide && !validUssd(u) -> "The USSD must start with * and end with # — e.g. *928*{phone}*{amount*}#"
            deliveryType != DeliveryType.LEGACY && prefs.licenseTenant.isBlank() -> "Connect to the portal before setting the delivery type"
            deliveryType == DeliveryType.REVIEW -> "Choose a delivery type after reviewing this bundle"
            sender.length > 64 || sender.any { it.isISOControl() } -> "Enter a valid confirmation SMS sender"
            b == null && !BundleInfo.canSeeUssd(prefs) && deliveryType != DeliveryType.LEGACY ->
                "Save and sync this bundle before choosing its delivery type"
            else -> null
        }
        if (problem != null) { f.error("⚠️ $problem"); return@actions false }
        val isNew = b == null
        val id = b?.id ?: (1_000_000L + (System.currentTimeMillis() % 1_000_000L))
        val x = Xirmo(id, nm, p!!, u, rp, active.isChecked, op, cst)
        val approval = !BundleInfo.canSeeUssd(prefs)
        if (!approval) db.saveBundle(x)
        if (prefs.licenseTenant.isNotBlank()) db.setDeliveryType(prefs.licenseTenant, id, deliveryType, sender)
        if (prefs.loggedIn) queueBundleOp(prefs, org.json.JSONObject()
            .put("op", "save").put("id", if (isNew || id >= 1_000_000L) 0 else id).put("localId", id)
            .put("name", x.name).put("price", x.price).put("cost", x.cost).put("ussd", x.ussd)
            .put("replies", x.replies).put("active", x.active).put("operator", x.operator))
        Audit.log(prefs, if (isNew) "xirmo:cusub" else "xirmo:beddel", "${x.name} $${fmt(x.price)}")
        android.widget.Toast.makeText(this, L(if (approval) "Sent for approval" else "Saved"), android.widget.Toast.LENGTH_SHORT).show()
        refresh()
        true
    }, danger = b?.let { bb -> "Delete" to {
        MaterialAlertDialogBuilder(this)
            .setMessage("Are you sure you want to delete ${bb.name}?")
            .setPositiveButton("Delete") { _, _ ->
                db.deleteBundle(bb.id)
                if (prefs.loggedIn) queueBundleOp(prefs, org.json.JSONObject().put("op", "del").put("id", bb.id).put("localId", bb.id))
                Audit.log(prefs, "xirmo:tirtir", bb.name)
                refresh()
            }
            .setNegativeButton("No", null).show()
    } })
    f.show()
}

private fun MainActivity.queueBundleOp(prefs: Prefs, op: org.json.JSONObject) {
    val old = try { org.json.JSONArray(prefs.pendingBundleOps) } catch (e: Exception) { org.json.JSONArray() }
    // Xirmo cusub oo weli portal-ka aan la gaarsiin → isbeddelkii hore beddel (ha labo noqon)
    val lid = op.optLong("localId", -1)
    val arr = org.json.JSONArray()
    for (i in 0 until old.length()) {
        val o = old.getJSONObject(i)
        if (lid >= 1_000_000L && o.optLong("localId", -2) == lid && o.optString("op") == "save") continue
        arr.put(o)
    }
    if (!(op.optString("op") == "del" && lid >= 1_000_000L)) arr.put(op)
    prefs.pendingBundleOps = arr.toString()
    SyncManager.syncSoon(this)
}

fun simLabel(ctx: android.content.Context, slot: Int): String {
    val s = SimHelper.sims(ctx).firstOrNull { it.slot == slot }
    return "SIM ${slot + 1}" + (s?.let { " · ${it.carrier.ifBlank { it.display }}" } ?: "")
}

/** SIM 1 / SIM 2 / Auto — dealer-ku app-ka dhexdiisa ayuu ka beddelaa. */
fun MainActivity.simSwitcher(col: LinearLayout) {
    val prefs = Prefs(this)
    val sims = SimHelper.sims(this)
    val c = col.card(stroke = true)
    c.row().apply {
        icon(R.drawable.ic_send, C.PRIMARY, 34)
        text("SIM used for bundles", 15f, bold = true)
    }
    val cg = ChipGroup(this).apply { isSingleSelection = true; isSelectionRequired = true }
    val opts = listOf(-1 to "Auto") + (sims.map { it.slot }.ifEmpty { listOf(0, 1) }).map { it to simLabel(this, it) }
    opts.forEach { (slot, label) ->
        cg.addView(Chip(this).apply {
            text = label; isCheckable = true; isChecked = prefs.simIndex == slot || (slot == -1 && prefs.simIndex < 0)
            setOnClickListener {
                if (prefs.simIndex == slot) return@setOnClickListener
                prefs.simIndex = slot
                Audit.log(prefs, "sim", label)
                android.widget.Toast.makeText(this@simSwitcher,
                    if (slot < 0) "Auto: each bundle uses its operator's SIM" else "Bundles will be sent from $label",
                    android.widget.Toast.LENGTH_SHORT).show()
                refresh()
            }
        })
    }
    c.addView(cg)
    c.text(if (prefs.simIndex < 0) "Auto: Somtel bundle → Somtel SIM, Hormuud → Hormuud SIM."
        else "All bundles are sent from ${simLabel(this, prefs.simIndex)}.", 12f, color = C.MUTED)
}


/** Waiting-ka nadiifi: dhammaan, ama kuwa $0 ah, ama kuwa ka da' weyn 24 saac. */
fun MainActivity.clearWaitingDialog(list: List<Txn>) {
    val db = Db.get(this)
    val prefs = Prefs(this)
    val zero = list.count { it.amount <= 0 }
    val f = FormSheet(this, "Clear the waiting list", "${list.size} payment • $${fmt(list.sumOf { it.amount })}", R.drawable.ic_hourglass, C.WARNING)
    f.info("Cleared items move to History (\"Rejected\"). No bundle is sent and no money is refunded automatically. The portal is updated too.", C.INFO)
    val opts = mutableListOf("All (${list.size})")
    if (zero > 0) opts.add("Only \$0 ones ($zero)")
    val pick = f.chips(opts, 0)
    f.actions("Clear", R.drawable.ic_check, onPrimary = {
        val onlyZero = opts.getOrNull(pick())?.startsWith("Only") == true
        val n = db.clearWaiting(onlyZero, "Dealer: waiting list cleared")
        Audit.log(prefs, "waiting:nadiifi", "$n" + if (onlyZero) " ($0)" else "")
        SyncManager.syncSoon(this); refresh()
        android.widget.Toast.makeText(this, L("✓ $n cleared"), android.widget.Toast.LENGTH_SHORT).show()
        true
    })
    f.show()
}

/** Jawaabta ugu dambeysa ee USSD-ga (sadarka ▸ ee ugu dambeeya ee note-ka). */
fun lastUssdReply(note: String): String {
    val steps = note.lines().filter { it.trimStart().startsWith("▸") }
    val last = steps.lastOrNull()?.trimStart()?.removePrefix("▸")?.trim()
    return (last ?: note.substringAfter("Reply:", "").ifBlank { note.substringAfter("Jawaabta:", "") }.substringBefore("—").trim()).replace(" / ", " ").take(160)
}


/** Jawaabta shirkadda (guul) baro → mar dambe si toos ah "Waa la diray ✅" ayay noqonaysaa. */
fun MainActivity.learnSuccessDialog(reply: String) {
    val prefs = Prefs(this)
    val words = reply.replace(Regex("[0-9+*#.,:;()\\[\\]\"'!?-]"), " ").split(Regex("\\s+")).filter { it.length > 1 }
    val guess = words.take(4).joinToString(" ").lowercase()
    val f = FormSheet(this, "Learn this reply?", "Next time it will be recognised automatically as sent", R.drawable.ic_check, C.SUCCESS)
    f.info("💬 $reply", C.MUTED)
    val phrase = f.field("Success words (part of the reply)", guess, android.text.InputType.TYPE_CLASS_TEXT, "", R.drawable.ic_sms,
        helper = "Use words that always appear in the success reply but never in error replies.")
    f.actions("Learn", R.drawable.ic_check, onPrimary = {
        val p = phrase.text.toString().trim()
        if (p.length < 4) { f.error("At least 4 characters"); false }
        else {
            prefs.learnSuccess(p)
            android.widget.Toast.makeText(this, L("✓ Learned: \"$p\""), android.widget.Toast.LENGTH_LONG).show()
            true
        }
    }, secondary = "No" to {})
    f.show()
}


/** Habka kirada (superadmin): SMS-ka lacagta dukaamada → portal-ka → kirada ayaa la kordhinayaa. */
fun MainActivity.buildRentMode(col: LinearLayout) {
    val prefs = Prefs(this)
    val hero = col.heroCard()
    hero.row().apply { icon(R.drawable.ic_money, C.WHITE, 38); text("Habka kirada (Superadmin)", 15f, bold = true, color = C.WHITE) }
    hero.text("When a shop sends the rental payment (EVC, eDahab…) to this number, its rental is extended automatically and a receipt is sent on Telegram.",
        13f, color = alpha(C.WHITE, 225)).setPadding(0, dp(8), 0, 0)
    val pend = try { org.json.JSONArray(prefs.pendingRent).length() } catch (e: Exception) { 0 }
    if (pend > 0) col.card(bg = alpha(C.WARNING, 24)).text("⏳ $pend payments waiting to be sent to the portal (internet)", 13f, bold = true)
    val st = col.card()
    st.text("Shuruudaha", 15f, bold = true)
    st.text("• The shop number (Companies → Phone) must match the number the payment comes from.\n" +
        "• Months = amount ÷ (yearly rental ÷ 12). Example $120/sanad → $10 = 1 bil, $30 = 3 months.\n" +
        "• Settings → Operator short code: enter the payment SMS senders (EVCPlus, eDahab…).", 13f, color = C.MUTED)
    col.sectionTitle("Latest rental payments")
    val log = try { org.json.JSONArray(prefs.rentLog) } catch (e: Exception) { org.json.JSONArray() }
    if (log.length() == 0) col.emptyState(R.drawable.ic_money, "No rent payments yet", "When a shop sends money, it shows here.")
    val c = col.card()
    for (i in log.length() - 1 downTo 0) {
        val r = log.getJSONObject(i)
        val ok = r.optBoolean("ok")
        c.row().apply {
            setPadding(0, dp(6), 0, dp(6))
            icon(if (ok) R.drawable.ic_check else R.drawable.ic_warning, if (ok) C.SUCCESS else C.WARNING, 36)
            val t = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
            t.text(r.optString("tenant").ifBlank { r.optString("txid") }, 14f, bold = true)
            t.text(if (ok) (if (r.optBoolean("dup")) "Already recorded" else "+${r.optInt("months")} months")
                else r.optString("message"), 12f, color = if (ok) C.MUTED else C.WARNING)
            text(DateFormat.format("dd/MM HH:mm", r.optLong("time")).toString(), 12f, color = C.MUTED)
        }
    }
}


/** Macmiil cusub (Waiting-ka): number lacag → number data + xirmadiisa. */
fun MainActivity.registerCustomer(payer: String, dataPhone: String, bundleId: Long?) {
    val prefs = Prefs(this)
    val db = Db.get(this)
    val canonicalPayer = SomaliPhone.normalize(payer)
    val canonicalDataPhone = SomaliPhone.normalize(dataPhone)
    if (!SomaliPhone.isValid(canonicalPayer) || !SomaliPhone.isValid(canonicalDataPhone)) {
        android.widget.Toast.makeText(this, L(SomaliPhone.ERROR), android.widget.Toast.LENGTH_LONG).show()
        return
    }
    db.customerFor(canonicalPayer)?.let { cust ->
        // already a customer: add this bundle to their list if no bundle of theirs has this price yet
        val b = bundleId?.let { db.bundle(it) } ?: return
        if (cust.allBundles.any { id -> db.bundle(id)?.let { kotlin.math.abs(it.price - b.price) < 0.001 } == true }) return
        val grp = db.customerGroups().firstOrNull { it.key == cust.key } ?: return
        val ids = grp.bundleIds + b.id
        db.saveCustomerGroup(grp.key, grp.payPhones.map { Customer(it, grp.dataPhone, grp.name, ids.first(), grp.custId, grp.status, ids, grp.prices) })
        val arr = try { org.json.JSONArray(prefs.pendingCustomerOps) } catch (e: Exception) { org.json.JSONArray() }
        arr.put(org.json.JSONObject().put("op", "save").put("id", grp.custId).put("name", grp.name).put("dataPhone", grp.dataPhone).put("status", grp.status)
            .put("bundleId", ids.first()).put("bundleIds", org.json.JSONArray(ids)).put("payPhones", org.json.JSONArray(grp.payPhones)))
        prefs.pendingCustomerOps = arr.toString()
        return
    }
    val id = java.util.UUID.randomUUID().toString().take(8)
    val payers = listOf(canonicalPayer, canonicalDataPhone).distinct().filter { db.customerFor(it) == null }
    val nm = nextCustomerName(db, prefs)
    Regex("(\\d+)$").find(nm)?.groupValues?.get(1)?.toIntOrNull()?.let { prefs.custNo = it }
    db.saveCustomerGroup(null, payers.map { Customer(it, canonicalDataPhone, nm, bundleId, id, "active") })
    val arr = try { org.json.JSONArray(prefs.pendingCustomerOps) } catch (e: Exception) { org.json.JSONArray() }
    arr.put(org.json.JSONObject().put("op", "save").put("id", id).put("name", nm).put("dataPhone", canonicalDataPhone).put("status", "active")
        .put("bundleId", bundleId ?: "").put("bundleIds", org.json.JSONArray(listOfNotNull(bundleId))).put("payPhones", org.json.JSONArray(payers)))
    prefs.pendingCustomerOps = arr.toString()
    Audit.log(prefs, "macmiil", "${payers.joinToString(",")} → $canonicalDataPhone (Waiting)")
}


/** Hadafka iibka maalintii (USD). */
fun MainActivity.setGoalDialog() {
    val prefs = Prefs(this)
    val inp = android.widget.EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        hint = "Example 10"; if (prefs.dailyGoal > 0) setText(fmt(prefs.dailyGoal.toDouble()))
        setPadding(dp(20), dp(14), dp(20), dp(14))
    }
    MaterialAlertDialogBuilder(this)
        .setTitle(L("🎯 Daily sales goal"))
        .setMessage(L("How many dollars do you want to sell per day? The dashboard shows your progress."))
        .setView(inp)
        .setPositiveButton(L("Save")) { _, _ -> prefs.dailyGoal = inp.text.toString().toFloatOrNull()?.coerceAtLeast(0f) ?: 0f; refresh() }
        .setNeutralButton(L("Ka saar")) { _, _ -> prefs.dailyGoal = 0f; refresh() }
        .setNegativeButton(L("Cancel"), null).show()
}


/** Kaar cad oo xariiq midab leh dhinaca bidix (haraaga, taleefannada). */
/** Haraaga SIM kasta — card gradient ah (midabka shirkadda), 2 column. Riix → hubi haraaga. */
/** Home (2.5): SIM balances for bundles + money wallets (from the last payment SMS), 2 per row. Tap → check now. */
fun MainActivity.homeBalance(col: LinearLayout) {
    val prefs = Prefs(this)
    val sims = SimHelper.sims(this)
    val checks = Balance.checks(prefs)
    val bundleOps = Db.get(this).bundles().map { it.operator.trim() }.filter { it.isNotBlank() }.distinct()
    val hh = col.row().apply { setPadding(dp(4), dp(16), 0, dp(8)) }
    hh.text("SIM BALANCES", 11.5f, bold = true, color = C.MUTED).apply { letterSpacing = 0.08f }.layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)

    val simRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) }
    }
    col.addView(simRow)
    for (slot in 0..1) {
        val sim = sims.firstOrNull { it.slot == slot }
        val configuredOp = checks.firstOrNull { SimHelper.simFor(this, it.operator)?.slot == slot }?.operator
        val bundleOp = bundleOps.firstOrNull { SimHelper.simFor(this, it)?.slot == slot }
        val operator = configuredOp ?: bundleOp ?: sim?.carrier?.ifBlank { sim.display }?.takeIf { it.isNotBlank() }.orEmpty()
        val hasCheck = checks.any { it.operator.equals(operator, true) }
        val low = operator.isNotBlank() && Balance.isLow(prefs, operator)
        val value = if (operator.isNotBlank()) Balance.valueText(prefs, operator) else "—"
        val checkedAt = if (operator.isNotBlank()) Balance.time(prefs, operator) else 0L
        val reading = when {
            sim == null -> "SIM not detected"
            operator.isBlank() -> "Company not identified"
            !hasCheck -> "Balance check not configured"
            checkedAt > 0 -> "${Balance.sourceText(prefs, operator)} · ${agoText(System.currentTimeMillis() - checkedAt)}"
            else -> "Waiting for SMS or USSD balance"
        }
        val sendsHere = if (prefs.simIndex >= 0) prefs.simIndex == slot
            else bundleOps.any { SimHelper.simFor(this, it)?.slot == slot }
        val route = when {
            sim == null && sendsHere -> "Selected for sending · SIM not detected"
            sim == null -> "No sending SIM detected"
            prefs.simIndex >= 0 && sendsHere -> "All bundles send from this SIM"
            prefs.simIndex >= 0 -> "Bundles send from SIM ${prefs.simIndex + 1}"
            sendsHere -> "Operator bundles send from this SIM"
            else -> "No bundle operator mapped here"
        }
        val company = operator.ifBlank { "SIM ${slot + 1}" }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(18f)
                setColor(if (low) alpha(C.DANGER, if (C.dark) 40 else 18) else C.CARD)
                setStroke(dp(1), if (low) alpha(C.DANGER, 150) else C.BORDER)
            }
            isClickable = true
            pressAnim(0.98f)
            setOnClickListener {
                it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                if (hasCheck) {
                    if (Balance.force(this@homeBalance, operator))
                        android.widget.Toast.makeText(this@homeBalance, L("Checking $company balance…"), android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    android.widget.Toast.makeText(this@homeBalance, L("Set a balance check for this company in the portal first"), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        simRow.addView(card, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
            if (slot > 0) marginStart = dp(9)
        })
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        card.addView(top)
        if (sim != null && operator.isNotBlank()) top.opBadge(operator, 34)
        else top.icon(R.drawable.ic_sim, if (sim == null) C.MUTED else C.INFO, 34)
        val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        top.addView(labels, LinearLayout.LayoutParams(0, WRAP, 1f))
        labels.text("SIM ${slot + 1}", 10.5f, bold = true, color = C.MUTED)
        labels.text(company, 13f, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        if (sendsHere) {
            val badge = TextView(this).apply {
                text = "SEND"
                textSize = 9f
                typeface = C.boldFace
                setTextColor(C.SUCCESS)
                setPadding(dp(6), dp(4), dp(6), dp(4))
                background = GradientDrawable().apply { cornerRadius = dp(9f); setColor(alpha(C.SUCCESS, 25)) }
            }
            top.addView(badge, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(4) })
        }
        card.text(value, fitSize(value, 23f), bold = true, color = if (low) C.DANGER else C.TEXT)
            .apply { setPadding(0, dp(10), 0, dp(2)); maxLines = 1 }
        card.text(if (low) "LOW · $reading" else reading, 10.5f, bold = low, color = if (low) C.DANGER else C.MUTED)
            .apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        card.text(if (hasCheck) "Check this SIM only ›" else "Balance check not configured", 10f,
            bold = hasCheck, color = if (hasCheck) C.PRIMARY else C.MUTED).apply {
            setPadding(0, dp(5), 0, 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        card.text(route, 10f, color = C.MUTED).apply {
            setPadding(0, dp(5), 0, 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
    }

    val wallets = Wallets.list(prefs)
    if (wallets.isNotEmpty()) {
        col.text("WALLET BALANCES", 10.5f, bold = true, color = C.MUTED)
            .apply { letterSpacing = 0.08f; setPadding(dp(4), dp(4), 0, dp(7)) }
        wallets.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) }
            }
            col.addView(row)
            pair.forEachIndexed { index, (name, value, time) ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(11), dp(10), dp(10), dp(10))
                    background = GradientDrawable().apply { cornerRadius = dp(15f); setColor(C.CARD); setStroke(dp(1), C.BORDER) }
                }
                row.addView(card, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (index > 0) marginStart = dp(9) })
                card.opBadge(name, 28)
                val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                card.addView(labels, LinearLayout.LayoutParams(0, WRAP, 1f))
                labels.text(name, 11.5f, bold = true).maxLines = 1
                labels.text("$value · " + DateFormat.format("HH:mm", time), 10f, color = C.MUTED).maxLines = 1
            }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(9) })
        }
    }
}

fun MainActivity.balanceCards(col: LinearLayout) {
    val prefs = Prefs(this)
    val sims = SimHelper.sims(this)
    // Shirkadaha: kuwa haraag-hubinta leh + SIM-yada taleefanka ku jira
    val ops = (Balance.checks(prefs).map { it.operator } + sims.map { it.carrier }.filter { it.isNotBlank() })
        .distinctBy { it.lowercase().filter { ch -> ch in 'a'..'z' } }
    if (ops.isEmpty()) return
    val hh = col.row().apply { setPadding(dp(2), dp(4), 0, dp(8)) }
    hh.text("SIM BALANCE", 12f, bold = true, color = C.MUTED).apply { letterSpacing = 0.08f }.layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
    hh.text("Check all ›", 12.5f, bold = true, color = C.PRIMARY).setOnClickListener {
        Balance.forceAll(this); android.widget.Toast.makeText(this, L("Checking configured balances one by one…"), android.widget.Toast.LENGTH_SHORT).show()
    }
    ops.chunked(2).forEach { pair ->
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) } }
        col.addView(r)
        pair.forEachIndexed { i, op ->
            val low = Balance.isLow(prefs, op)
            val has = Balance.checks(prefs).any { it.operator.equals(op, true) }
            val base = if (low) 0xFFDC2626.toInt() else OpLogo.color(prefs, op)
            val sim = SimHelper.simFor(this, op)
            // quiet card: company colour only as a stripe + logo (the hero stays the one bold colour)
            val outer = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = GradientDrawable().apply { cornerRadius = dp(18f); setColor(C.CARD); setStroke(dp(1), if (low) alpha(C.DANGER, 140) else C.BORDER) }
                clipToOutline = true; isClickable = true; pressAnim(0.97f)
                setOnClickListener {
                    it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                    Balance.forceAll(this@balanceCards); android.widget.Toast.makeText(this@balanceCards, L("Checking balances…"), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            outer.addView(View(this).apply { setBackgroundColor(base) }, LinearLayout.LayoutParams(dp(4), MATCH))
            val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12)) }
            outer.addView(card, LinearLayout.LayoutParams(0, WRAP, 1f))
            r.addView(outer, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (i == 1) marginStart = dp(10) })
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            card.addView(top)
            top.addView(TextView(this).apply {
                text = op.filter { it.isLetter() }.take(2).uppercase(); textSize = 11.5f; gravity = Gravity.CENTER
                setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(C.WHITE)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(base) }
            }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(8) })
            val nm = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            top.addView(nm, LinearLayout.LayoutParams(0, WRAP, 1f))
            nm.text(op.replaceFirstChar { it.uppercase() }, 13.5f, bold = true, color = C.TEXT).maxLines = 1
            nm.text(sim?.let { "SIM ${it.slot + 1}" } ?: "No SIM here", 11f, color = C.MUTED).maxLines = 1
            card.text(Balance.valueText(prefs, op), 22f, bold = true, color = if (low) C.DANGER else C.TEXT).apply { setPadding(0, dp(10), 0, 0); maxLines = 1 }
            val t = Balance.time(prefs, op)
            card.text(when {
                low -> "⚠ Low — top up"
                !has -> "Balance check not set"
                t > 0 -> "Checked " + agoText(System.currentTimeMillis() - t)
                else -> "Not checked yet"
            }, 11f, bold = low, color = if (low) C.DANGER else C.MUTED).maxLines = 1
        }
        if (pair.size == 1) r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(10) })
    }
}

fun MainActivity.accentCard(col: LinearLayout, accent: Int, body: (LinearLayout) -> Unit) {
    val outer = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        background = GradientDrawable().apply { cornerRadius = dp(16f); setColor(C.CARD) }
        elevation = dp(1f); clipToOutline = true
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) }
    }
    col.addView(outer)
    outer.addView(View(this).apply { setBackgroundColor(accent) }, LinearLayout.LayoutParams(dp(5), MATCH))
    val inner = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)) }
    outer.addView(inner, LinearLayout.LayoutParams(0, WRAP, 1f))
    body(inner)
}

fun agoText(ms: Long): String {
    val s = ms / 1000
    return when { s < 60 -> "hadda"; s < 3600 -> "${s / 60} daq kahor"; s < 86400 -> "${s / 3600} saac kahor"; else -> "${s / 86400} maalmood kahor" }
}


/** Kaarka "Automatic": shid/dami guud ahaan, shirkad kasta (Hormuud/Somtel…), iyo digniinta haraag dhammaaday. */
fun MainActivity.autoControl(col: LinearLayout) {
    val prefs = Prefs(this)
    val on = prefs.autoEnabled
    val low = Balance.lowOps(prefs)
    // Haraag dhammaaday → banner cas + "Waan ku shubay"
    low.forEach { op ->
        accentCard(col, C.DANGER) { c ->
            c.opBadge(op, 38)
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            c.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
            t.text("⛔ Balance $op ran out", 14.5f, bold = true, color = C.DANGER)
            t.text("Automation for $op stopped — new payments go to Waiting. Top up, then resume.", 12f, color = C.MUTED)
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
            t.addView(r)
            r.addView(com.google.android.material.button.MaterialButton(this).apply {
                text = L("✅ I topped up — resume"); isAllCaps = false; textSize = 12.5f
                setOnClickListener { Balance.resume(this@autoControl, op); android.widget.Toast.makeText(this@autoControl, L("Automation for $op started"), android.widget.Toast.LENGTH_SHORT).show(); refresh() }
            })
        }
    }
    // Shid / dami
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14))
        // neutral card; only the status word + dot carry the colour (green = ON, red = OFF)
        background = GradientDrawable().apply { cornerRadius = dp(18f); setColor(C.CARD)
            setStroke(dp(1), if (on) C.BORDER else alpha(C.DANGER, 120)) }
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }
    }
    col.addView(card)
    val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    card.addView(top)
    top.icon(if (on) R.drawable.ic_check else R.drawable.ic_warning, if (on) C.SUCCESS else C.DANGER, 40)
    val tt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    top.addView(tt, LinearLayout.LayoutParams(0, WRAP, 1f))
    tt.addView(TextView(this).apply {
        val st = if (on) "ON" else "OFF"; val col = if (on) C.SUCCESS else C.DANGER
        text = android.text.SpannableStringBuilder(L("Automatic") + "  ● " + st).apply {
            setSpan(android.text.style.ForegroundColorSpan(col), length - st.length - 2, length, 0) }
        textSize = 16f; setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(C.TEXT)
    })
    tt.text(if (on) "Every payment → bundle is sent automatically" else "No bundles sent — payments go to Waiting", 12f, color = C.MUTED)
    top.addView(com.google.android.material.materialswitch.MaterialSwitch(this).apply {
        isChecked = on
        setOnCheckedChangeListener { _, c ->
            prefs.autoEnabled = c; Audit.log(prefs, "automatic", if (c) "shid" else "dami")
            if (c) QueueManager.kick(this@autoControl)
            android.widget.Toast.makeText(this@autoControl, L(if (c) "✅ Automatic turned on" else "⏸ Automatic turned off"), android.widget.Toast.LENGTH_SHORT).show()
            refresh()
        }
    })
    // Shirkad kasta (haddii ay jiraan xirmooyin shirkado kala duwan)
    val ops = Db.get(this).bundles(true).map { it.operator }.filter { it.isNotBlank() }.distinct()
    if (on && ops.size > 1) {
        card.text("Per operator:", 12f, bold = true, color = C.MUTED).setPadding(0, dp(10), 0, dp(2))
        val cg = ChipGroup(this)
        card.addView(cg)
        val paused = prefs.pausedOps
        ops.forEach { op ->
            cg.addView(Chip(this).apply {
                val off = op.lowercase() in paused
                text = (if (off) "⏸ " else "✅ ") + op; isCheckable = true; isChecked = !off
                setOnClickListener {
                    prefs.pausedOps = if (off) paused - op.lowercase() else paused + op.lowercase()
                    Audit.log(prefs, "automatic", op + if (off) " shid" else " dami")
                    if (off) QueueManager.kick(this@autoControl)
                    refresh()
                }
            })
        }
    }
}
