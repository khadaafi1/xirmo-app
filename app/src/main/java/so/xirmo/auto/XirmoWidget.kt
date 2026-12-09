package so.xirmo.auto

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews

/** Home screen widget: today's sales, waiting count, SIM balances and an Auto ON/OFF toggle. */
class XirmoWidget : AppWidgetProvider() {

    companion object {
        const val ACTION_TOGGLE = "so.xirmo.auto.WIDGET_TOGGLE_AUTO"
        private val main = Handler(Looper.getMainLooper())
        @Volatile private var posted = false

        /** Debounced refresh — safe to call often (after every txn change / sync). */
        fun update(ctx: Context) {
            val app = ctx.applicationContext
            if (posted) return
            posted = true
            main.postDelayed({ posted = false; Thread { try { updateNow(app) } catch (_: Exception) {} }.start() }, 800)
        }

        fun updateNow(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, XirmoWidget::class.java))
            if (ids.isEmpty()) return
            val views = build(ctx)
            ids.forEach { mgr.updateAppWidget(it, views) }
        }

        private fun build(ctx: Context): RemoteViews {
            val p = Prefs(ctx)
            val db = Db.get(ctx)
            val v = RemoteViews(ctx.packageName, R.layout.widget_xirmo)
            if (!p.loggedIn) {
                v.setTextViewText(R.id.w_sales, "—")
                v.setTextViewText(R.id.w_line, "Sign in to Xirmo Auto")
                v.setTextViewText(R.id.w_bal, "")
            } else {
                val (sum, n) = db.doneBetween(dayStart(0), Long.MAX_VALUE)
                val waiting = db.count(Status.WAITING)
                v.setTextViewText(R.id.w_sales, "$" + "%.2f".format(sum))
                v.setTextViewText(R.id.w_line, "$n bundle" + (if (n == 1) "" else "s") + " sent  •  " +
                        (if (waiting > 0) "⏳ $waiting waiting" else "0 waiting"))
                val bal = try { Balance.list(p).joinToString("   ") { (op, value, low) -> op + " " + value + (if (low) " ⚠" else "") } } catch (_: Exception) { "" }
                v.setTextViewText(R.id.w_bal, bal)
            }
            val on = p.autoEnabled
            v.setTextViewText(R.id.w_auto, if (on) "AUTO ON" else "AUTO OFF")
            v.setInt(R.id.w_auto, "setBackgroundResource", if (on) R.drawable.widget_btn_on else R.drawable.widget_btn_off)

            val open = PendingIntent.getActivity(ctx, 41,
                Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.w_root, open)
            val toggle = PendingIntent.getBroadcast(ctx, 42,
                Intent(ctx, XirmoWidget::class.java).setAction(ACTION_TOGGLE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.w_auto, if (p.loggedIn) toggle else open)
            return v
        }
    }

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val pr = goAsync()
        Thread { try { updateNow(ctx) } catch (_: Exception) {} finally { pr.finish() } }.start()
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACTION_TOGGLE) {
            val p = Prefs(ctx)
            if (!p.loggedIn) return
            p.autoEnabled = !p.autoEnabled
            try { Audit.log(p, "automatic", (if (p.autoEnabled) "shid" else "dami") + " • widget") } catch (_: Throwable) {}
            if (p.autoEnabled) QueueManager.kick(ctx)
            SyncManager.syncSoon(ctx)
            val pr = goAsync()
            Thread { try { updateNow(ctx) } catch (_: Exception) {} finally { pr.finish() } }.start()
        }
    }
}
