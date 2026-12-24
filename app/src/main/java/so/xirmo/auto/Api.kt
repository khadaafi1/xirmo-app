package so.xirmo.auto

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Wuxuu la hadlaa portal-ka (Apps Script). Apps Script POST-ka wuxuu ku jawaabaa 302 redirect,
 * markaas redirect-ka si gacan ah ayaan u raacaynaa (GET), si jawaabta JSON loo helo.
 * Ha ka wicin main thread.
 */
object Api {
    fun post(url: String, body: JSONObject): JSONObject =
        withFallback(url, body.optString("action")) { postOnce(it, body) }

    internal fun <T> withFallback(url: String, action: String, request: (String) -> T): T {
        if (url != Config.PORTAL_URL || action in setOf("login", "sync", "rentPaid")) return request(url)
        return try { request(url) }
        catch (e: IOException) {
            try { request(Config.LEGACY_URL) } catch (e2: IOException) { throw e }
        }
    }

    private fun postOnce(url: String, body: JSONObject): JSONObject {
        if (!url.startsWith("https://")) throw IOException("The portal link must start with https://")
        var conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            instanceFollowRedirects = false
            connectTimeout = 20000
            readTimeout = 40000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        var code = conn.responseCode
        var hops = 0
        while (code in 301..308 && hops < 5) {
            val loc = conn.getHeaderField("Location") ?: break
            if (body.optString("action") in setOf("login", "sync", "rentPaid")) {
                val destination = URI(loc)
                val origin = URI(url)
                if (destination.scheme != "https" || !destination.host.equals(origin.host, ignoreCase = true) ||
                    destination.userInfo != null) {
                    conn.disconnect()
                    throw IOException("The portal returned an unsafe redirect.")
                }
            }
            conn.disconnect()
            conn = (URL(loc).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 20000
                readTimeout = 40000
            }
            code = conn.responseCode
            hops++
        }
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) throw IOException("The portal returned HTTP $code")
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IOException(
                if (text.contains("<html", ignoreCase = true))
                    "The portal link is wrong, or the deployment's \"Who has access\" is not \"Anyone\""
                else "Unrecognised response from the portal"
            )
        }
    }
}
