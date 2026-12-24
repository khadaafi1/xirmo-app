package so.xirmo.auto

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Wuxuu akhriyaa popup-ka USSD-ga KALIYA marka xirmo la dirayo (QueueManager.current != null).
 * Popup leh meel wax lagu qoro → jawaabta xigta ayuu geliyaa oo riixaa Send.
 * Popup aan meel wax lagu qoro lahayn → waa natiijada ugu dambeysa.
 */
class UssdService : AccessibilityService() {

    companion object {
        /** A popup that asks for the PIN (Somali or English operator text). */
        val PIN_ASK = Regex("(?i)\\bpin\\b|lambarka sirta|furaha sirta|number-ka sirta")
        @Volatile var instance: UssdService? = null
            private set
    }

    private val main = Handler(Looper.getMainLooper())
    private var overlay: ProgressOverlay? = null

    fun showProgress(job: QueueManager.Job, operator: String) {
        if (!Prefs(this).showProgress) return
        (overlay ?: ProgressOverlay(this).also { overlay = it }).show(job, operator)
    }
    fun hideProgress(ok: Boolean, reason: String?) { overlay?.finish(ok, reason) }

    /** Popup-ka USSD-ga xir (Cancel) — dealer-ka ayaa joojiyay. */
    fun dismissUssd() {
        main.post {
            clickButton(positive = false)
            main.postDelayed({
                // Haddii popup-ku weli furan yahay (badhan Cancel ma lahayn) → Back
                if (isUssdPackage(rootInActiveWindow?.packageName?.toString() ?: "")) performGlobalAction(GLOBAL_ACTION_BACK)
            }, 500)
        }
    }
    private var lastHandled = ""
    private var lastJob: QueueManager.Job? = null

    private val negativeWords = listOf("cancel", "jooji", "ka noqo", "maya", "no", "baaji")
    private val positiveWords = listOf("send", "dir", "reply", "jawaab", "ok", "gudbi", "haa", "yes", "submit")

    override fun onServiceConnected() {
        instance = this
        Crash.install(this)
        QueueManager.serviceAlive = true
        QueueManager.kick(this)
        SyncManager.start(this) // service-ku wuu nool yahay xitaa marka app-ka la xiro
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null; overlay?.hideNow()
        QueueManager.serviceAlive = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null; overlay?.hideNow()
        QueueManager.serviceAlive = false
        super.onDestroy()
    }

    override fun onInterrupt() {}

    private fun isUssdPackage(pkg: String): Boolean {
        val p = pkg.lowercase()
        if (p.contains("stk")) return false // SIM Toolkit / flash SMS ee SIM-ka kale — ha taaban
        return p.contains("phone") || p.contains("telecom") || p.contains("telephony") || p.contains("ussd")
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val job = QueueManager.current ?: return
        if (!QueueManager.walletJobActive(this, job)) return
        if (job !== lastJob) { lastJob = job; lastHandled = "" }

        val pkg = e.packageName?.toString() ?: return
        if (!isUssdPackage(pkg)) return

        val root = rootInActiveWindow?.takeIf { isUssdPackage(it.packageName?.toString() ?: "") }
            ?: e.source ?: return
        val nodes = flatten(root)

        // "USSD code running..." — sug
        if (nodes.any { it.className?.toString()?.contains("ProgressBar") == true }) return

        val edit = nodes.firstOrNull { it.isEditable || it.className?.toString() == "android.widget.EditText" }
        val buttons = buttonsOf(nodes)
        val message = nodes
            .filter { !it.isEditable && it !in buttons }
            .mapNotNull { it.text?.toString()?.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString("\n")

        if (message.isBlank() || message == lastHandled) return

        if (edit != null) {
            lastHandled = message
            if (job.kind == "rent" && (PIN_ASK.containsMatchIn(message) || job.replies.firstOrNull() == "{pin}")) {
                if (!PIN_ASK.containsMatchIn(message)) {
                    clickButton(positive = false)
                    QueueManager.finish(this, false, "PIN prompt not recognized")
                    return
                }
                if (job.replies.firstOrNull() == "{pin}") job.replies.removeFirst()
                return
            }
            // no planned answer left but the popup asks for the PIN ("Geli PIN-kaaga", "Enter PIN") → the SIM's saved PIN
            val reply = job.replies.removeFirstOrNull()
                ?: job.pin.takeIf { it.isNotBlank() && PIN_ASK.containsMatchIn(message) && !job.pinUsed && job.pin !in job.plan }?.also { job.pinUsed = true }
            job.step(message, reply ?: "(no reply — cancelled)")
            overlay?.step(message, reply != null)
            if (reply == null) {
                clickButton(positive = false)
                QueueManager.finish(this, false, "USSD asked an unexpected question:\n$message")
                return
            }
            // Ha degdegin: sug inta popup-ku diyaar noqonayo, geli, hubi in si sax ah loo qoray, kadib riix Send
            val wait = Prefs(this).ussdStepMs.toLong()
            main.postDelayed({
                if (QueueManager.current !== job) return@postDelayed
                if (!QueueManager.walletJobActive(this, job)) return@postDelayed
                val ed = freshEdit() ?: edit
                ed.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                setText(ed, reply)
                main.postDelayed({
                    if (QueueManager.current !== job) return@postDelayed
                    if (!QueueManager.walletJobActive(this, job)) return@postDelayed
                    val now = freshEdit()
                    if (now != null && now.text?.toString()?.trim() != reply) {
                        setText(now, reply) // mar kale (keyboard-ka ayaa tirtiray)
                        main.postDelayed({
                            if (QueueManager.current === job && QueueManager.walletJobActive(this, job))
                                clickButton(positive = true)
                        }, 700)
                    } else clickButton(positive = true)
                }, 700)
            }, wait)
        } else if (buttons.isNotEmpty()) {
            // Natiijada ugu dambeysa — in yar sug si qoraalka oo dhan loo akhriyo
            lastHandled = message
            main.postDelayed({
                if (QueueManager.current !== job) return@postDelayed
                if (!QueueManager.walletJobActive(this, job)) return@postDelayed
                val full = rootInActiveWindow?.let { r -> flatten(r).filter { !it.isEditable && it !in buttonsOf(flatten(r)) }
                    .mapNotNull { it.text?.toString()?.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n") }
                    ?.takeIf { it.length >= message.length } ?: message
                job.step(full, null)
                clickButton(positive = true)
                QueueManager.completeOperatorReply(this, job, full)
            }, 600)
        }
    }

    private fun flatten(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
        if (n == null) return emptyList()
        val out = ArrayList<AccessibilityNodeInfo>()
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { add(n) }
        while (stack.isNotEmpty()) {
            val x = stack.removeLast()
            out.add(x)
            for (i in 0 until x.childCount) x.getChild(i)?.let { stack.add(it) }
        }
        return out
    }

    private fun freshEdit(): AccessibilityNodeInfo? =
        rootInActiveWindow?.let { r -> flatten(r).firstOrNull { it.isEditable || it.className?.toString() == "android.widget.EditText" } }

    private fun setText(n: AccessibilityNodeInfo, s: String) {
        n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, s)
        })
    }

    private fun buttonsOf(nodes: List<AccessibilityNodeInfo>) = nodes.filter {
        val cls = it.className?.toString() ?: ""
        val id = it.viewIdResourceName ?: ""
        cls.contains("Button") || id.endsWith("button1") || id.endsWith("button2") || id.endsWith("button3")
    }

    /** positive=true → Send/OK, positive=false → Cancel. Wuxuu dib u akhriyaa shaashadda. */
    private fun clickButton(positive: Boolean) {
        val root = rootInActiveWindow ?: return
        val buttons = buttonsOf(flatten(root))
        if (buttons.isEmpty()) return

        fun txt(n: AccessibilityNodeInfo) = n.text?.toString()?.trim()?.lowercase() ?: ""
        fun id(n: AccessibilityNodeInfo) = n.viewIdResourceName ?: ""

        val target = if (positive) {
            buttons.firstOrNull { id(it).endsWith("button1") }
                ?: buttons.firstOrNull { b -> positiveWords.any { txt(b) == it } }
                ?: buttons.lastOrNull { b -> negativeWords.none { txt(b) == it } }
        } else {
            buttons.firstOrNull { id(it).endsWith("button2") }
                ?: buttons.firstOrNull { b -> negativeWords.any { txt(b) == it } }
        } ?: return

        var n: AccessibilityNodeInfo? = target
        while (n != null && !n.isClickable) n = n.parent
        n?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }
}
