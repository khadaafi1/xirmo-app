package so.xirmo.auto

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer

/** Cash sound when money arrives, short buzz when a send fails. Quiet 22:00–06:00 if asked. */
object Sounds {
    val CHOICES = listOf("kaching" to "Ka-ching", "coin" to "Coin", "bell" to "Soft bell")

    private fun res(name: String) = when (name) {
        "coin" -> R.raw.cash_coin; "bell" -> R.raw.cash_bell; "fail" -> R.raw.send_fail; "ok" -> R.raw.send_ok; else -> R.raw.cash_kaching
    }
    private fun quiet(p: Prefs): Boolean {
        if (!p.quietNight) return false
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return h >= 22 || h < 6
    }
    fun play(ctx: Context, name: String) {
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            ctx.applicationContext.resources.openRawResourceFd(res(name)).use { fd -> mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length) }
            mp.setOnCompletionListener { it.release() }
            mp.setOnErrorListener { m, _, _ -> m.release(); true }
            mp.prepare(); mp.start()
        } catch (_: Exception) { }
    }
    fun cash(ctx: Context) { val p = Prefs(ctx); if (p.cashSound.isNotBlank() && !quiet(p) && !BuildConfig.RENTAL) play(ctx, p.cashSound) }
    fun success(ctx: Context) { val p = Prefs(ctx); if (p.okSound && !quiet(p)) play(ctx, "ok") }
    fun fail(ctx: Context) { val p = Prefs(ctx); if (p.failSound && !quiet(p)) play(ctx, "fail") }
}

/** Big text mode: every screen is drawn with larger letters. */
object BigText {
    fun wrap(base: Context): Context {
        val on = try { Prefs(base).bigText } catch (_: Exception) { false }
        if (!on) return base
        val cfg = android.content.res.Configuration(base.resources.configuration)
        cfg.fontScale = (cfg.fontScale * 1.25f).coerceAtMost(1.6f)
        return base.createConfigurationContext(cfg)
    }
}
