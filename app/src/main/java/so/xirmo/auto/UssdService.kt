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

    private val main = Handler(Looper.getMainLooper())
    private var lastHandled = ""
    private var lastJobId = -1L

    private val negativeWords = listOf("cancel", "jooji", "ka noqo", "maya", "no", "baaji")
    private val positiveWords = listOf("send", "dir", "reply", "jawaab", "ok", "gudbi", "haa", "yes", "submit")

    override fun onServiceConnected() {
        QueueManager.serviceAlive = true
        QueueManager.kick(this)
        SyncManager.start(this) // service-ku wuu nool yahay xitaa marka app-ka la xiro
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        QueueManager.serviceAlive = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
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
        if (job.txnId != lastJobId) { lastJobId = job.txnId; lastHandled = "" }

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
            val reply = job.replies.removeFirstOrNull()
            job.step(message, reply ?: "(jawaab ma jirto — waa la joojiyay)")
            if (reply == null) {
                clickButton(positive = false)
                QueueManager.finish(this, false, "USSD-gu wuxuu weydiiyay su'aal aan la filayn:\n$message")
                return
            }
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, reply)
            }
            edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            main.postDelayed({ clickButton(positive = true) }, 500)
        } else if (buttons.isNotEmpty()) {
            // Natiijada ugu dambeysa
            lastHandled = message
            val low = message.lowercase()
            val ok = job.successWords.any { low.contains(it) }
            job.step(message, null)
            clickButton(positive = true)
            QueueManager.finish(this, ok, message)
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
