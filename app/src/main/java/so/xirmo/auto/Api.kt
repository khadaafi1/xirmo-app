package so.xirmo.auto

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Wuxuu la hadlaa portal-ka (Apps Script). Apps Script POST-ka wuxuu ku jawaabaa 302 redirect,
 * markaas redirect-ka si gacan ah ayaan u raacaynaa (GET), si jawaabta JSON loo helo.
 * Ha ka wicin main thread.
 */
object Api {
    fun post(url: String, body: JSONObject): JSONObject {
        if (!url.startsWith("https://")) throw IOException("Link-ga portal-ka waa inuu ku bilaabmaa https://")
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
        if (code !in 200..299) throw IOException("Portal-ku wuxuu soo celiyay HTTP $code")
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IOException(
                if (text.contains("<html", ignoreCase = true))
                    "Link-ga portal-ka ma saxna, ama Deploy-ga \"Who has access\" ma aha \"Anyone\""
                else "Jawaab aan la fahmin oo ka timid portal-ka"
            )
        }
    }
}
