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

    /** The deep dive on one job, or null when there isn't one yet. */
    fun getDive(id: String): JSONObject? = try {
        request("GET", "/api/jobs/$id/dive", null)
    } catch (e: ApiError) {
        if (e.status == 404) null else throw e
    }

    /**
     * One deep-dive turn: null starts (or restarts) the dive. Claude Code answers on the Sprite, which
     * takes 20 to 60 seconds, so this call waits up to four minutes.
     */
    fun postDive(id: String, message: String?): JSONObject =
        request("POST", "/api/jobs/$id/dive", JSONObject().put("message", message ?: JSONObject.NULL), readTimeoutMs = 240_000)

    /** What the turn running on the Sprite has done so far: the lines the dive screen shows while it waits. */
    fun getDiveProgress(id: String): List<String> {
        val steps = request("GET", "/api/jobs/$id/dive/progress", null).optJSONArray("steps") ?: return emptyList()
        return (0 until steps.length()).map { steps.getJSONObject(it).optString("text") }
    }

    /** A private page's HTML (the note to self). Google sign-in only: the passphrase gets a 401. */
    fun getPage(slug: String): String = requestText("GET", "/api/private/pages/$slug", null, accept = "text/html")

    /** Registers this phone's push token for the signed-in account. */
    fun registerDevice(token: String): JSONObject =
        request("POST", "/api/devices", JSONObject().put("token", token).put("platform", "android"))

    private fun request(method: String, path: String, body: JSONObject?, readTimeoutMs: Int = 20_000): JSONObject =
        JSONObject(requestText(method, path, body, readTimeoutMs))

    private fun requestText(
        method: String,
        path: String,
        body: JSONObject?,
        readTimeoutMs: Int = 20_000,
        accept: String = "application/json",
    ): String {
        val conn = URL(base + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 10_000
            conn.readTimeout = readTimeoutMs
            if (idToken != null) conn.setRequestProperty("authorization", "Bearer $idToken")
            else conn.setRequestProperty("x-author-passphrase", passphrase)
            conn.setRequestProperty("accept", accept)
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
            return text
        } finally {
            conn.disconnect()
        }
    }
}
