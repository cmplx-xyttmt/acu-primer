package xyz.cmplx.recall

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/** The server said no (expired sign-in, bad request...). `status` is the HTTP code. */
class ApiError(val status: Int, message: String) : IOException(message)

/**
 * The calls the app makes, with HttpURLConnection (built into Android, no library).
 * Auth: a Google ID token as `Authorization: Bearer` when signed in (Hacksgiving); otherwise the
 * old author passphrase, so a phone set up before sign-in keeps working until it signs in.
 * Every call blocks until the server answers, so call these from Dispatchers.IO, never the main thread
 * (Android throws NetworkOnMainThreadException if you try).
 */
class Api(baseUrl: String, private val idToken: String?, private val passphrase: String) {
    private val base = baseUrl.trim().trimEnd('/')

    /** `day` is this phone's local date; the reply's reviewedToday counts that day's answers. */
    fun getCards(day: LocalDate): JSONObject = request("GET", "/api/author/cards?day=$day", null)

    /** Per-deck stats (CONTRACT.md > Stats). Returns the raw reply so the Store can cache it as is. */
    fun getStats(day: LocalDate): JSONObject = request("GET", "/api/author/cards/stats?day=$day", null)

    /** Sends up to 200 reviews; returns the cards' states after the server applied them. */
    fun postReviews(reviews: List<Review>): Map<String, CardState> {
        val body = JSONObject().put("reviews", JSONArray().apply { reviews.forEach { put(Json.reviewToJson(it)) } })
        return Json.parseStates(request("POST", "/api/author/cards/reviews", body))
    }

    /** The job agent's ranked list, the last scan and pending company proposals. */
    fun getJobs(): JSONObject = request("GET", "/api/jobs", null)

    /** Sets a job's status: shortlisted, skipped, applied... */
    fun setJobStatus(id: String, status: String): JSONObject =
        request("POST", "/api/jobs/$id/status", JSONObject().put("status", status))

    /** Registers this phone's push token for the signed-in account. */
    fun registerDevice(token: String): JSONObject =
        request("POST", "/api/devices", JSONObject().put("token", token).put("platform", "android"))

    private fun request(method: String, path: String, body: JSONObject?): JSONObject {
        val conn = URL(base + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            if (idToken != null) conn.setRequestProperty("authorization", "Bearer $idToken")
            else conn.setRequestProperty("x-author-passphrase", passphrase)
            conn.setRequestProperty("accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("content-type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val status = conn.responseCode
            // Error bodies come from errorStream, successful ones from inputStream.
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (status !in 200..299) {
                val msg = runCatching { JSONObject(text).optString("error") }.getOrNull().orEmpty()
                throw ApiError(status, msg.ifEmpty { "HTTP $status" })
            }
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }
}
