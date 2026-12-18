package xyz.cmplx.recall

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate

/**
 * Everything the app keeps on the phone:
 * - settings (server URL, passphrase) and two small counters in SharedPreferences, Android's
 *   built-in key-value store for small settings;
 * - the card cache, the review outbox, the "last seen" times, the last stats reply and this phone's
 *   recent reviews as JSON files in the app's
 *   private files folder (context.filesDir), which no other app can read.
 *
 * All file calls block, so the ViewModel calls them from a background thread (Dispatchers.IO).
 */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("recall", Context.MODE_PRIVATE)
    private val dir = context.filesDir
    private val cardsFile = File(dir, "cards.json")
    private val outboxFile = File(dir, "outbox.json")
    private val seenFile = File(dir, "seen.json")
    private val statsFile = File(dir, "stats.json")
    private val historyFile = File(dir, "history.json")
    private val jobsFile = File(dir, "jobs.json")
    // The private note (GET /api/private/pages/note-to-self), so it opens offline. Deleted on sign-out.
    private val noteFile = File(dir, "note-to-self.html")

    // --- settings -------------------------------------------------------------------------

    var serverUrl: String
        get() = prefs.getString("serverUrl", null) ?: DEFAULT_URL
        set(v) = prefs.edit().putString("serverUrl", v).apply()

    var passphrase: String
        get() = prefs.getString("passphrase", null) ?: ""
        set(v) = prefs.edit().putString("passphrase", v).apply()

    /** Signed in with Google, or set up with the old passphrase. */
    val configured: Boolean get() = prefs.contains("idToken") || prefs.contains("passphrase")

    // --- Google sign-in (Hacksgiving) -------------------------------------------------------
    // The ID token lives in the app's private prefs. It lasts about an hour; MainActivity renews it.

    val idToken: String? get() = prefs.getString("idToken", null)
    val email: String? get() = prefs.getString("email", null)
    val tokenExpiresAt: Long get() = prefs.getLong("tokenExp", 0)

    fun saveSignIn(s: SignedIn) {
        // Signing in replaces the passphrase: the Worker takes the Google token on every route.
        prefs.edit().putString("idToken", s.idToken).putString("email", s.email).putLong("tokenExp", s.expiresAt)
            .remove("passphrase").apply()
    }

    fun signOut() {
        prefs.edit().remove("idToken").remove("email").remove("tokenExp").remove("pushSent").apply()
        noteFile.delete()
    }

    /** The push token the server last accepted, so it's only sent again when Firebase changes it. */
    var pushTokenSent: String?
        get() = prefs.getString("pushSent", null)
        set(v) = prefs.edit().apply { if (v == null) remove("pushSent") else putString("pushSent", v) }.apply()

    // --- today's count from the server (all devices, flags excluded) -------------------------
    // Kept here so the footer still shows it offline. Reviews still in the outbox are added on top.

    fun serverReviewed(today: LocalDate): Int =
        if (prefs.getString("countDay", null) == today.toString()) prefs.getInt("count", 0) else 0

    fun setServerReviewed(day: LocalDate, n: Int) {
        prefs.edit().putString("countDay", day.toString()).putInt("count", n).apply()
    }

    // --- cards cache ------------------------------------------------------------------------

    fun loadCards(): Pair<List<Deck>, List<Card>> {
        val text = read(cardsFile) ?: return emptyList<Deck>() to emptyList()
        return Json.parseCards(JSONObject(text))
    }

    fun saveCards(decks: List<Deck>, cards: List<Card>) = write(cardsFile, Json.cardsToJson(decks, cards).toString())

    // --- outbox -----------------------------------------------------------------------------

    fun loadOutbox(): List<Review> {
        val text = read(outboxFile) ?: return emptyList()
        val arr = JSONArray(text)
        return (0 until arr.length()).mapNotNull { Json.parseReview(arr.getJSONObject(it)) }
    }

    fun saveOutbox(reviews: List<Review>) =
        write(outboxFile, JSONArray().apply { reviews.forEach { put(Json.reviewToJson(it)) } }.toString())

    // --- last seen (epoch millis per card id, for practice order) ------------------------------

    fun loadSeen(): Map<String, Long> {
        val obj = read(seenFile)?.let { JSONObject(it) } ?: return emptyMap()
        return obj.keys().asSequence().associateWith { obj.getLong(it) }
    }

    fun saveSeen(seen: Map<String, Long>) = write(seenFile, JSONObject(seen as Map<*, *>).toString())

    // --- jobs (the last reply from GET /api/jobs, for offline) -----------------------------------

    fun loadJobs(): JobsReply? = read(jobsFile)?.let { runCatching { JobsJson.parse(JSONObject(it)) }.getOrNull() }

    fun saveJobs(raw: JSONObject) = write(jobsFile, raw.toString())

    // --- stats (the last reply from GET /stats, for offline) -------------------------------------

    fun loadStats(): StatsReply? = read(statsFile)?.let { runCatching { Json.parseStats(JSONObject(it)) }.getOrNull() }

    /** Saves the reply with the time it arrived, so the screen can say how old it is. */
    fun saveStats(reply: JSONObject, fetchedAt: Long) = write(statsFile, JSONObject(reply.toString()).put("fetchedAt", fetchedAt).toString())

    // --- history (this phone's reviews of the last 14 days, for the games) -----------------------

    fun loadHistory(): List<Review> {
        val text = read(historyFile) ?: return emptyList()
        val arr = JSONArray(text)
        return (0 until arr.length()).mapNotNull { Json.parseReview(arr.getJSONObject(it)) }
    }

    fun saveHistory(reviews: List<Review>) =
        write(historyFile, JSONArray().apply { reviews.forEach { put(Json.reviewToJson(it)) } }.toString())

    // --- Sprint's best count, on this phone ------------------------------------------------------

    var sprintBest: Int?
        get() = if (prefs.contains("sprintBest")) prefs.getInt("sprintBest", 0) else null
        set(v) = prefs.edit().apply { if (v == null) remove("sprintBest") else putInt("sprintBest", v) }.apply()

    // --- the private note ------------------------------------------------------------------

    fun loadNote(): String? = read(noteFile)

    fun saveNote(html: String) = write(noteFile, html)

    private fun read(f: File): String? = if (f.exists()) f.readText() else null

    /** Write to a temp file and rename, so a crash mid-write never leaves half a file. */
    private fun write(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        tmp.renameTo(f)
    }

    companion object {
        const val DEFAULT_URL = "https://acu-primer.cmplxxyttmt.workers.dev"
    }
}

/** Converting between the API's JSON and the data classes in Leitner.kt, with org.json (built into Android). */
object Json {
    fun parseCards(obj: JSONObject): Pair<List<Deck>, List<Card>> {
        val decks = obj.optJSONArray("decks")?.objects()?.map {
            Deck(it.getString("id"), it.optString("title", it.getString("id")), it.optBoolean("work", false))
        } ?: emptyList()
        val cards = obj.optJSONArray("cards")?.objects()?.mapNotNull { parseCard(it) } ?: emptyList()
        return decks to cards
    }

    private fun parseCard(o: JSONObject): Card? {
        val id = o.optString("id").ifEmpty { return null }
        return Card(
            id = id,
            deck = o.optString("deck"),
            type = o.optString("type", "self"),
            prompt = o.optString("prompt"),
            // A number card's answer may come as a JSON number; toString keeps it readable either way.
            answer = o.opt("answer")?.takeIf { it != JSONObject.NULL }?.toString() ?: "",
            tolerance = o.optDouble("tolerance", 0.0).let { if (it.isNaN()) 0.0 else it },
            options = o.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            correct = o.optInt("correct", -1),
            why = o.optStringOrNull("why"),
            source = o.optStringOrNull("source"),
            state = CardState(
                box = o.optInt("box", 1),
                due = o.optStringOrNull("due")?.let(LocalDate::parse) ?: LocalDate.now(),
                flagged = o.optBoolean("flagged", false),
            ),
            lastSeen = o.optStringOrNull("lastSeen")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() },
        )
    }

    fun cardsToJson(decks: List<Deck>, cards: List<Card>): JSONObject = JSONObject().apply {
        put("decks", JSONArray().apply {
            decks.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("work", it.work)) }
        })
        put("cards", JSONArray().apply {
            cards.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id); put("deck", c.deck); put("type", c.type); put("prompt", c.prompt)
                    put("answer", c.answer); put("tolerance", c.tolerance)
                    put("options", JSONArray(c.options)); put("correct", c.correct)
                    c.why?.let { put("why", it) }; c.source?.let { put("source", it) }
                    put("box", c.state.box); put("due", c.state.due.toString()); put("flagged", c.state.flagged)
                    c.lastSeen?.let { put("lastSeen", Instant.ofEpochMilli(it).toString()) }
                })
            }
        })
    }

    /** The reply from GET /stats (plus the fetchedAt the Store adds when caching it). */
    fun parseStats(obj: JSONObject): StatsReply = StatsReply(
        decks = obj.optJSONArray("decks")?.objects()?.map { parseDeckStats(it) } ?: emptyList(),
        total = obj.optJSONObject("total")?.let { parseDeckStats(it) } ?: parseDeckStats(JSONObject()),
        fetchedAt = obj.optLong("fetchedAt", System.currentTimeMillis()),
    )

    private fun parseDeckStats(o: JSONObject) = DeckStats(
        id = o.optStringOrNull("id"),
        title = o.optStringOrNull("title"),
        cards = o.optInt("cards"),
        seen = o.optInt("seen"),
        known = o.optInt("known"),
        boxes = o.optJSONArray("boxes")?.let { a -> (0 until 5).map { a.optInt(it) } } ?: List(5) { 0 },
        answers14 = o.optInt("answers14"),
        recalled14 = o.optInt("recalled14"),
        hard14 = o.optInt("hard14"),
        lastReviewed = o.optStringOrNull("lastReviewed")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() },
    )

    /** The `{ "cards": [{ id, box, due, flagged }] }` reply from POST /reviews. */
    fun parseStates(obj: JSONObject): Map<String, CardState> =
        obj.optJSONArray("cards")?.objects()?.associate {
            it.getString("id") to CardState(it.optInt("box", 1), LocalDate.parse(it.getString("due")), it.optBoolean("flagged"))
        } ?: emptyMap()

    fun reviewToJson(r: Review): JSONObject = JSONObject().apply {
        put("id", r.id); put("card", r.card); put("grade", r.grade.wire); put("practice", r.practice)
        put("day", r.day.toString()); put("at", r.at); put("device", r.device)
        r.note?.let { put("note", it) }
    }

    fun parseReview(o: JSONObject): Review? {
        val grade = Grade.fromWire(o.optString("grade")) ?: return null
        return Review(
            id = o.getString("id"), card = o.getString("card"), grade = grade,
            practice = o.optBoolean("practice"), day = LocalDate.parse(o.getString("day")),
            at = o.getString("at"), device = o.optString("device", "pixel"), note = o.optStringOrNull("note"),
        )
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).ifEmpty { null }
}
