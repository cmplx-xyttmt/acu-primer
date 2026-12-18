package xyz.cmplx.recall

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.random.Random

/** The tabs in the bottom bar. Review is the default. Jobs is the job agent's list (Hacksgiving). */
enum class Tab(val label: String) { REVIEW("Review"), JOBS("Jobs"), DECKS("Decks"), GAMES("Games"), STATS("Stats") }

/**
 * Which screen is showing. Navigation here is a sealed interface held in the ViewModel's state, rather
 * than the Navigation Compose library: there are only four tabs and two full-screen activities (a deck
 * session and a game), and keeping the screen in the same UiState as everything else means one place
 * decides what's on screen, it survives rotation with the ViewModel, and `when (screen)` in
 * MainActivity must handle every case or the code doesn't compile. Navigation Compose earns its keep
 * with deep links and many screens with arguments; this app has neither yet.
 *
 * A session and a game carry their own progress inside the screen, so leaving the screen drops it.
 */
sealed interface Screen {
    data class Home(val tab: Tab) : Screen
    data class Session(val run: SessionRun) : Screen
    data class Game(val play: GamePlay) : Screen
    /** One job from the Jobs tab, with its skills and scores. */
    data class JobDetail(val id: String) : Screen
    /** The deep dive on one job: a chat with the agent on the Sprite, then the gap plan. */
    data class DiveChat(val id: String) : Screen
    /** The private note to self, a page from the server shown in a WebView. Back returns to `from`. */
    data class Note(val from: Tab) : Screen
}

/** A deck session in progress (CONTRACT.md > Deck sessions). */
data class SessionRun(
    val deck: Deck,
    /** Card ids in session order, fixed when it starts. */
    val order: List<String>,
    /** Position in `order` of the card on screen. */
    val index: Int = 0,
    /** The card on screen, with its current state; null once the session is over. */
    val card: Card? = null,
    val answers: List<Answer> = emptyList(),
    val done: Boolean = false,
    /** The deck's stats for the summary, fetched after the outbox is flushed. */
    val stats: DeckStats? = null,
    val statsNote: String? = null,
    val turn: Int = 0,
)

/** A game in progress. Fields that only one game uses say so. */
data class GamePlay(
    val kind: GameKind,
    val dealt: List<Card>,
    /** The one line saying fallback cards were used, or null. */
    val note: String?,
    /** Patience and Sprint: index in `dealt` of the next card to show. */
    val position: Int = 0,
    /** The card being answered. In Hand, null while you choose which card to play. */
    val current: Card? = null,
    val currentPractice: Boolean = true,
    val answers: List<Answer> = emptyList(),
    /** Hand: the tricks played so far. */
    val tricks: List<Trick> = emptyList(),
    /** Hand: the bot's accuracy per deck, worked out when the hand is dealt. */
    val bot: Map<String, Double> = emptyMap(),
    /** Whether the last answer was right, for the short colour pulse. Null before the first answer. */
    val lastRight: Boolean? = null,
    val done: Boolean = false,
    /** Sprint: when the 60 seconds end (epoch millis), and the best count before this round. */
    val endsAt: Long? = null,
    val previousBest: Int? = null,
    val turn: Int = 0,
)

/** One line of the Decks list. */
data class DeckRow(val deck: Deck, val cards: Int, val due: Int)

/** Everything the screens need to draw. The UI reads this and never changes it directly. */
data class UiState(
    val screen: Screen = Screen.Home(Tab.REVIEW),
    val deckRows: List<DeckRow> = emptyList(),
    val stats: StatsReply? = null,
    val statsLoading: Boolean = false,
    val statsMessage: String? = null,
    val loaded: Boolean = false,
    val configured: Boolean = false,
    val editingSettings: Boolean = false,
    val serverUrl: String = Store.DEFAULT_URL,
    val passphrase: String = "",
    val decks: Map<String, Deck> = emptyMap(),
    val pick: Pick? = null,
    /** Goes up by one per card shown, so the card UI resets even when practice repeats a card. */
    val turn: Int = 0,
    val dueCount: Int = 0,
    val reviewedToday: Int = 0,
    /** The day Isaac chose "Keep going" past the daily goal; null until he does. */
    val keepGoingDay: java.time.LocalDate? = null,
    val waiting: Int = 0,
    val syncing: Boolean = false,
    val message: String? = null,
    // --- Google sign-in (Hacksgiving) ---
    /** The signed-in Google account, or null on the old passphrase. */
    val email: String? = null,
    /** The token ran out or the server refused it: MainActivity tries a silent sign-in. */
    val needsSignIn: Boolean = false,
    /** Silent sign-in failed, so the sign-in screen shows with this reason. */
    val signInError: String? = null,
    // --- the job agent ---
    val jobs: List<JobPosting> = emptyList(),
    val lastRun: RunInfo? = null,
    val jobsLoading: Boolean = false,
    val jobsMessage: String? = null,
    // --- the deep dive on screen ---
    val dive: Dive? = null,
    /** A turn is running on the Sprite. */
    val diveBusy: Boolean = false,
    /** What the agent has done so far in the running turn ("Searching the web: ..."), newest last. */
    val diveSteps: List<String> = emptyList(),
    val diveError: String? = null,
    // --- the note to self ---
    /** The note's HTML: the copy saved on this phone, replaced by the server's when it loads. */
    val noteHtml: String? = null,
    val noteLoading: Boolean = false,
    val noteMessage: String? = null,
) {
    /** The sign-in screen shows when nobody is set up, or a silent renewal failed. */
    val showSignIn: Boolean get() = !configured || signInError != null
}

/**
 * A ViewModel outlives the screen it serves: Android destroys and recreates the Activity when the phone
 * rotates or the theme changes, but the ViewModel (and the cards in memory) survives. viewModelScope runs
 * coroutines that are cancelled when the ViewModel finally goes away.
 *
 * The in-memory lists below are only touched on the main thread; disk and network work hops to
 * background threads with withContext and comes back.
 */
class RecallViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)

    // One disk writer at a time, in order, so an older save can never land after a newer one.
    private val disk = Dispatchers.IO.limitedParallelism(1)
    // One sync (flush or pull) at a time.
    private val syncLock = Mutex()

    private var decks: List<Deck> = emptyList()
    private var cards: List<Card> = emptyList()
    private var outbox: List<Review> = emptyList()
    private var seen: MutableMap<String, Long> = mutableMapOf()
    // This phone's reviews of the last 14 days; the games use them (Rounds.kt > Games).
    private var history: List<Review> = emptyList()
    private var sprintTimer: Job? = null
    // Set when a session or game records an answer, so Review picks its card again when it comes back.
    private var reviewStale = false
    private val random = Random.Default
    // The deck of the card just answered, so the next due card comes from another deck.
    private var lastDeck: String? = null

    // StateFlow is an observable value: the UI collects it and recomposes whenever it changes.
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        _state.update {
            it.copy(configured = store.configured, serverUrl = store.serverUrl, passphrase = store.passphrase, email = store.email)
        }
        // Load the cache under the sync lock, so a refresh that starts meanwhile waits for it.
        viewModelScope.launch {
            syncLock.withLock {
                withContext(disk) {
                    val (d, c) = runCatching { store.loadCards() }.getOrDefault(emptyList<Deck>() to emptyList())
                    decks = d; cards = c
                    outbox = runCatching { store.loadOutbox() }.getOrDefault(emptyList())
                    seen = runCatching { store.loadSeen() }.getOrDefault(emptyMap()).toMutableMap()
                    history = runCatching { store.loadHistory() }.getOrDefault(emptyList())
                    val stats = runCatching { store.loadStats() }.getOrNull()
                    val jobs = store.loadJobs()
                    _state.update { it.copy(stats = stats, jobs = jobs?.jobs.orEmpty(), lastRun = jobs?.lastRun) }
                }
                _state.update { it.copy(loaded = true) }
                showNext()
            }
        }
    }

    // --- settings ---------------------------------------------------------------------------

    fun openSettings() = _state.update { it.copy(editingSettings = true) }

    fun closeSettings() = _state.update { it.copy(editingSettings = false) }

    // --- Google sign-in ------------------------------------------------------------------------

    /** MainActivity got a token (from the button, or silently): keep it and sync with it. */
    fun signedIn(s: SignedIn) {
        store.saveSignIn(s)
        _state.update {
            it.copy(configured = true, editingSettings = false, needsSignIn = false, signInError = null,
                email = s.email, passphrase = "", message = null)
        }
        refresh()
        loadJobs()
        registerPush()
        // The note screen was waiting for a fresh token.
        if (_state.value.screen is Screen.Note) loadNote()
    }

    /**
     * Sends this phone's push token to the server, once per token. Runs after sign-in and on each
     * start (MainActivity), and quietly does nothing offline or on the old passphrase setup.
     */
    fun registerPush() {
        if (store.idToken == null || !tokenOk()) return
        viewModelScope.launch {
            runCatching {
                val token = Push.token()
                if (token != store.pushTokenSent) {
                    withContext(Dispatchers.IO) { api().registerDevice(token) }
                    store.pushTokenSent = token
                }
            }
        }
    }

    /** The button flow was cancelled or failed; or a silent renewal failed (then the sign-in screen shows). */
    fun signInFailed(reason: String, silent: Boolean) {
        _state.update { it.copy(needsSignIn = false, signInError = if (silent) "Your sign-in ran out. Sign in again." else reason) }
    }

    fun signOut() {
        store.signOut()
        _state.update { it.copy(configured = store.configured, email = null, editingSettings = false, noteHtml = null) }
    }

    /**
     * Before any network call: a Google token that has run out (or will within two minutes) is
     * renewed first. Returns false and asks MainActivity to sign in silently; the call is retried
     * from [signedIn]. Passphrase setups always pass.
     */
    private fun tokenOk(): Boolean {
        if (store.idToken == null) return true
        if (store.tokenExpiresAt - 120_000 > System.currentTimeMillis()) return true
        _state.update { it.copy(needsSignIn = true) }
        return false
    }

    fun saveServerUrl(url: String) {
        store.serverUrl = url.trim().ifEmpty { Store.DEFAULT_URL }
        _state.update { it.copy(serverUrl = store.serverUrl, editingSettings = false) }
        refresh()
    }

    fun saveSettings(url: String, passphrase: String) {
        store.serverUrl = url.trim().ifEmpty { Store.DEFAULT_URL }
        store.passphrase = passphrase
        _state.update {
            it.copy(configured = true, editingSettings = false, serverUrl = store.serverUrl, passphrase = passphrase, message = null)
        }
        refresh()
    }

    // --- reviewing ----------------------------------------------------------------------------

    /** Records the answer to the card on screen, moves to the next card, and tries to send it. */
    fun answer(grade: Grade, note: String? = null) {
        val pick = _state.value.pick ?: return
        record(pick.card, grade, pick.practice, note)
        lastDeck = pick.card.deck
        showNext()
    }

    /**
     * The one place an answer is recorded, from Review, a deck session or a game: applies the Leitner
     * rules locally (practice answers change nothing), queues the review for the server, and tries to send it.
     */
    private fun record(card: Card, grade: Grade, practice: Boolean, note: String? = null) {
        val today = LocalDate.now()
        // A flag is never sent as practice: it doesn't move box or due anyway, and it must stick.
        val asPractice = practice && grade != Grade.FLAG
        val review = Review(
            id = UUID.randomUUID().toString(),
            card = card.id,
            grade = grade,
            practice = asPractice,
            day = today,
            at = ISO.format(Instant.now()),
            note = note?.trim()?.ifEmpty { null },
        )
        cards = cards.map { if (it.id == review.card) it.copy(state = Leitner.apply(it.state, grade, today, asPractice)) else it }
        outbox = outbox + review
        history = History.trim(history + review, today)
        seen[review.card] = System.currentTimeMillis()
        if (_state.value.screen !is Screen.Home) reviewStale = true
        saveAll()
        publishCounts()
        flush()
    }

    // --- navigation ---------------------------------------------------------------------------

    /** Past the daily goal: show cards again for the rest of today. */
    fun keepGoing() = _state.update { it.copy(keepGoingDay = java.time.LocalDate.now()) }

    fun selectTab(tab: Tab) {
        _state.update { it.copy(screen = Screen.Home(tab)) }
        if (tab == Tab.STATS || tab == Tab.DECKS) loadStats()
        if (tab == Tab.JOBS) loadJobs()
        // A session or game may have answered the card Review was showing, so pick again.
        if (tab == Tab.REVIEW && reviewStale) { reviewStale = false; showNext() }
    }

    /** The system back gesture: stops a session or game (to its summary), closes a summary, or goes to Review. */
    fun back(): Boolean {
        when (val s = _state.value.screen) {
            is Screen.Session -> if (s.run.done) closeSession() else stopSession()
            is Screen.Game -> if (s.play.done) closeGame() else stopGame()
            is Screen.JobDetail -> selectTab(Tab.JOBS)
            is Screen.DiveChat -> openJob(s.id)
            is Screen.Note -> selectTab(s.from)
            is Screen.Home -> if (s.tab != Tab.REVIEW) selectTab(Tab.REVIEW) else return false
        }
        return true
    }

    // --- stats --------------------------------------------------------------------------------

    /** Sends waiting reviews (so the numbers include them), then fetches the stats and caches them. */
    fun loadStats() {
        if (!store.configured || !tokenOk()) return
        viewModelScope.launch { fetchStats() }
    }

    private suspend fun fetchStats(): StatsReply? {
        _state.update { it.copy(statsLoading = true) }
        val reply = syncLock.withLock {
            flushLocked()
            try {
                val now = System.currentTimeMillis()
                val raw = withContext(Dispatchers.IO) { api().getStats(LocalDate.now()) }
                withContext(disk) { store.saveStats(raw, now) }
                Json.parseStats(raw).copy(fetchedAt = now).also {
                    _state.update { s -> s.copy(stats = it, statsMessage = null) }
                }
            } catch (e: Exception) {
                _state.update { s -> s.copy(statsMessage = statsError(e)) }
                null
            }
        }
        _state.update { it.copy(statsLoading = false) }
        publishCounts()
        return reply
    }

    private fun statsError(e: Exception) = when {
        e is ApiError && e.status == 401 -> "The server refused this sign-in. Sign in again in Settings."
        e is ApiError && e.status == 404 -> "The server doesn't have the stats endpoint yet."
        e is ApiError -> "Server error ${e.status}: ${e.message}"
        e is IOException -> "Offline. Showing the last stats saved on this phone."
        else -> "Couldn't load stats: ${e.message}"
    }

    // --- the job agent ------------------------------------------------------------------------

    /** Fetches the ranked list the agent on the Sprite wrote, and caches it for offline. */
    fun loadJobs() {
        if (!store.configured || !tokenOk()) return
        if (store.idToken == null) {
            _state.update { it.copy(jobsMessage = "Sign in with Google (Settings) to see jobs.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(jobsLoading = true) }
            try {
                val raw = withContext(Dispatchers.IO) { api().getJobs() }
                withContext(disk) { store.saveJobs(raw) }
                val reply = JobsJson.parse(raw)
                _state.update { it.copy(jobs = reply.jobs, lastRun = reply.lastRun, jobsMessage = null) }
            } catch (e: Exception) {
                if (e is ApiError && e.status == 401) _state.update { it.copy(needsSignIn = true) }
                _state.update {
                    it.copy(jobsMessage = when {
                        e is ApiError && e.status == 401 -> "Signing in again…"
                        e is ApiError -> "Server error ${e.status}: ${e.message}"
                        e is IOException -> "Offline. Showing the jobs saved on this phone."
                        else -> "Couldn't load jobs: ${e.message}"
                    })
                }
            }
            _state.update { it.copy(jobsLoading = false) }
        }
    }

    fun openJob(id: String) = _state.update { it.copy(screen = Screen.JobDetail(id)) }

    // --- the note to self ---------------------------------------------------------------------

    /**
     * Opens the note: from the Friday push, or from the bottom of the Stats tab. Shows the copy saved
     * on this phone at once, then fetches the server's and saves it, so it opens offline next time.
     */
    fun openNote(from: Tab) {
        _state.update { it.copy(screen = Screen.Note(from), noteMessage = null) }
        viewModelScope.launch {
            val saved = withContext(disk) { runCatching { store.loadNote() }.getOrNull() }
            if (saved != null && _state.value.noteHtml == null) _state.update { it.copy(noteHtml = saved) }
            loadNote()
        }
    }

    private fun loadNote() {
        if (store.idToken == null) {
            _state.update { it.copy(noteMessage = "Sign in with Google (Settings) to load the note.") }
            return
        }
        if (!tokenOk()) return // signedIn() calls this again with the new token
        viewModelScope.launch {
            _state.update { it.copy(noteLoading = true) }
            try {
                val html = withContext(Dispatchers.IO) { api().getPage("note-to-self") }
                withContext(disk) { store.saveNote(html) }
                _state.update { it.copy(noteHtml = html, noteMessage = null) }
            } catch (e: Exception) {
                if (e is ApiError && e.status == 401) _state.update { it.copy(needsSignIn = true) }
                _state.update {
                    it.copy(noteMessage = when {
                        e is ApiError && e.status == 401 -> "Signing in again…"
                        e is ApiError && e.status == 404 -> "The note isn't on the server yet."
                        e is ApiError -> "Server error ${e.status}: ${e.message}"
                        e is IOException -> if (it.noteHtml != null) "Offline. Showing the copy saved on this phone." else "Offline, and no copy saved on this phone yet."
                        else -> "Couldn't load the note: ${e.message}"
                    })
                }
            }
            _state.update { it.copy(noteLoading = false) }
        }
    }

    // --- deep dives ---------------------------------------------------------------------------

    /** Opens the dive screen: loads an existing dive, or starts one if there's none. */
    fun openDive(id: String) {
        _state.update { it.copy(screen = Screen.DiveChat(id), dive = null, diveError = null) }
        if (!tokenOk()) return
        viewModelScope.launch {
            _state.update { it.copy(diveBusy = true) }
            try {
                val existing = withContext(Dispatchers.IO) { api().getDive(id) }
                if (existing != null) _state.update { it.copy(dive = DiveJson.parse(existing)) }
                else runTurn(id, null)
            } catch (e: Exception) {
                _state.update { it.copy(diveError = diveError(e)) }
            }
            _state.update { it.copy(diveBusy = false) }
        }
    }

    /** Sends an answer (or null to start over). Shows it at once; the agent's reply follows. */
    fun diveSend(id: String, message: String?) {
        if (_state.value.diveBusy || !tokenOk()) return
        val text = message?.trim()?.ifEmpty { null }
        _state.update { s ->
            s.copy(
                dive = if (text == null) null else s.dive?.let { it.copy(messages = it.messages + DiveMessage(false, text)) },
                diveError = null,
            )
        }
        viewModelScope.launch {
            _state.update { it.copy(diveBusy = true) }
            try {
                runTurn(id, text)
            } catch (e: Exception) {
                _state.update { it.copy(diveError = diveError(e)) }
            }
            _state.update { it.copy(diveBusy = false) }
        }
    }

    private suspend fun runTurn(id: String, message: String?) {
        // While the turn runs on the Sprite, ask every two seconds what it has done so far.
        val poll = viewModelScope.launch {
            _state.update { it.copy(diveSteps = emptyList()) }
            delay(1500)
            while (true) {
                runCatching { withContext(Dispatchers.IO) { api().getDiveProgress(id) } }
                    .onSuccess { steps -> _state.update { it.copy(diveSteps = steps) } }
                delay(2000)
            }
        }
        val reply = try {
            withContext(Dispatchers.IO) { api().postDive(id, message) }
        } finally {
            poll.cancel()
            _state.update { it.copy(diveSteps = emptyList()) }
        }
        val dive = DiveJson.parse(reply)
        _state.update { s ->
            s.copy(dive = dive, jobs = if (dive.done) s.jobs.map { if (it.id == id) it.copy(status = "dived") else it } else s.jobs)
        }
    }

    private fun diveError(e: Exception) = when {
        e is ApiError && e.status == 401 -> { _state.update { it.copy(needsSignIn = true) }; "Signing in again. Send it once more." }
        e is ApiError && e.status == 409 -> "The agent is still on your last answer. Give it a moment."
        e is ApiError -> e.message ?: "Server error ${e.status}"
        e is java.net.SocketTimeoutException -> "The agent took too long. Try sending again."
        e is IOException -> "Offline. Your answer wasn't sent."
        else -> "Something went wrong: ${e.message}"
    }

    /** Shortlist, skip...: shown at once, then sent; put back if the server refuses. */
    fun setJobStatus(id: String, status: String) {
        val before = _state.value.jobs
        _state.update { s -> s.copy(jobs = s.jobs.map { if (it.id == id) it.copy(status = status) else it }) }
        if (!tokenOk()) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { api().setJobStatus(id, status) }
            } catch (e: Exception) {
                _state.update { it.copy(jobs = before, jobsMessage = "Couldn't save that: ${e.message}") }
            }
        }
    }

    // --- deck sessions ------------------------------------------------------------------------

    fun startSession(deckId: String) {
        val deck = decks.firstOrNull { it.id == deckId } ?: return
        val order = DeckSession.order(cards, deckId).map { it.id }
        val run = SessionRun(deck, order)
        _state.update { it.copy(screen = Screen.Session(advance(run, 0))) }
    }

    /** Moves the session to the first unflagged card at or after `from`, or ends it. */
    private fun advance(run: SessionRun, from: Int): SessionRun {
        var i = from
        while (i < run.order.size) {
            val c = cards.firstOrNull { it.id == run.order[i] && !it.state.flagged }
            if (c != null) return run.copy(index = i, card = c, turn = run.turn + 1)
            i++
        }
        return run.copy(index = run.order.size, card = null)
    }

    /** Session answers always count (practice = false): full-effort retrievals, due or not. */
    fun sessionAnswer(grade: Grade, note: String? = null) {
        val run = (_state.value.screen as? Screen.Session)?.run ?: return
        val card = run.card ?: return
        record(card, grade, practice = false, note = note)
        val next = advance(run.copy(answers = run.answers + Answer(card, grade, false)), run.index + 1)
        _state.update { it.copy(screen = Screen.Session(next)) }
        if (next.card == null) stopSession()
    }

    /** Ends the session (on Stop, or after the last card): shows the summary and fetches the deck's stats. */
    fun stopSession() {
        val run = (_state.value.screen as? Screen.Session)?.run ?: return
        if (run.done) return
        _state.update { it.copy(screen = Screen.Session(run.copy(done = true, card = null, statsNote = "Loading the deck's stats."))) }
        viewModelScope.launch {
            val reply = fetchStats()
            val stats = (reply ?: _state.value.stats)?.decks?.firstOrNull { it.id == run.deck.id }
            val note = when {
                reply != null -> null
                stats != null -> "Offline. These are the last stats saved on this phone, from before this session."
                else -> "Offline. The stats will load when the phone is back online."
            }
            _state.update { s ->
                val cur = (s.screen as? Screen.Session)?.run
                if (cur == null || cur.deck.id != run.deck.id) s
                else s.copy(screen = Screen.Session(cur.copy(stats = stats, statsNote = note)))
            }
        }
    }

    fun closeSession() = selectTab(Tab.DECKS)

    // --- games --------------------------------------------------------------------------------

    fun startGame(kind: GameKind) {
        sprintTimer?.cancel()
        val today = LocalDate.now()
        val deal = when (kind) {
            GameKind.HAND -> Games.hand(cards, today, seen)
            GameKind.PATIENCE -> Games.patience(cards, history, seen, today)
            GameKind.SPRINT -> Games.sprint(cards, history, seen, today)
        }
        var play = GamePlay(kind = kind, dealt = deal.cards, note = Games.fallbackNote(kind, deal))
        when (kind) {
            GameKind.HAND -> play = play.copy(
                bot = deal.cards.map { it.deck }.distinct().associateWith { Games.botAccuracy(it, _state.value.stats, cards, history, today) },
            )
            GameKind.PATIENCE -> play = nextCard(play)
            GameKind.SPRINT -> {
                play = nextCard(play).copy(
                    endsAt = System.currentTimeMillis() + Games.SPRINT_SECONDS * 1000L,
                    previousBest = store.sprintBest,
                )
                if (deal.cards.isNotEmpty()) {
                    sprintTimer = viewModelScope.launch {
                        delay(Games.SPRINT_SECONDS * 1000L)
                        stopGame()
                    }
                }
            }
        }
        if (deal.cards.isEmpty()) play = play.copy(done = true)
        _state.update { it.copy(screen = Screen.Game(play)) }
    }

    /** Patience and Sprint: puts the next dealt card on screen, or ends the round when they're all played. */
    private fun nextCard(play: GamePlay): GamePlay {
        val card = play.dealt.getOrNull(play.position)?.let { fresh(it) }
            ?: return play.copy(current = null, done = true)
        return play.copy(
            current = card,
            currentPractice = Games.practice(play.kind, card, LocalDate.now()),
            position = play.position + 1,
            turn = play.turn + 1,
        )
    }

    /** The card as it is now (an earlier answer may have moved it), or the dealt copy if it's gone. */
    private fun fresh(card: Card) = cards.firstOrNull { it.id == card.id } ?: card

    /** Hand: turns over the chosen card so it can be answered. */
    fun playCard(cardId: String) {
        val play = (_state.value.screen as? Screen.Game)?.play ?: return
        if (play.kind != GameKind.HAND || play.current != null || play.done) return
        val card = play.dealt.firstOrNull { it.id == cardId }?.let { fresh(it) } ?: return
        if (play.tricks.any { it.card.id == cardId }) return
        val next = play.copy(current = card, currentPractice = Games.practice(GameKind.HAND, card, LocalDate.now()), turn = play.turn + 1)
        _state.update { it.copy(screen = Screen.Game(next)) }
    }

    fun gameAnswer(grade: Grade) {
        val play = (_state.value.screen as? Screen.Game)?.play ?: return
        val card = play.current ?: return
        if (play.done) return
        record(card, grade, play.currentPractice)
        val right = Games.won(grade)
        var next = play.copy(answers = play.answers + Answer(card, grade, play.currentPractice), lastRight = right)
        next = when (play.kind) {
            GameKind.HAND -> {
                val bot = Games.botAnswers(play.bot[card.deck] ?: Games.DEFAULT_BOT, random)
                val tricks = play.tricks + Trick(card, grade, right, bot)
                next.copy(tricks = tricks, current = null, done = tricks.size >= play.dealt.size, turn = play.turn + 1)
            }
            GameKind.PATIENCE, GameKind.SPRINT -> nextCard(next)
        }
        _state.update { it.copy(screen = Screen.Game(next)) }
        if (next.done) finishGame()
    }

    /** Stop button, back gesture, or Sprint's 60 seconds running out. The card on screen is left unanswered. */
    fun stopGame() {
        val play = (_state.value.screen as? Screen.Game)?.play ?: return
        if (play.done) return
        _state.update { it.copy(screen = Screen.Game(play.copy(done = true, current = null))) }
        finishGame()
    }

    private fun finishGame() {
        sprintTimer?.cancel()
        val play = (_state.value.screen as? Screen.Game)?.play ?: return
        if (play.kind == GameKind.SPRINT) {
            val right = Games.sprintRight(play.answers)
            if (Games.isNewBest(play.previousBest, right)) store.sprintBest = right
        }
    }

    fun closeGame() {
        sprintTimer?.cancel()
        selectTab(Tab.GAMES)
    }

    /** Pull on open and on the Sync button: send waiting reviews first, then fetch the cards. */
    fun refresh() {
        if (!store.configured || !tokenOk()) return
        viewModelScope.launch {
            _state.update { it.copy(syncing = true) }
            syncLock.withLock {
                if (flushLocked()) pullLocked()
            }
            _state.update { it.copy(syncing = false) }
            showNext(keepCurrent = true)
        }
    }

    private fun flush() {
        if (!store.configured || !tokenOk()) return
        viewModelScope.launch {
            syncLock.withLock { flushLocked() }
            publishCounts()
        }
    }

    /** Sends the outbox in batches of up to 200. Returns false if a batch failed (offline, server error). */
    private suspend fun flushLocked(): Boolean {
        while (outbox.isNotEmpty()) {
            val batch = outbox.take(200)
            val states = try {
                withContext(Dispatchers.IO) { api().postReviews(batch) }
            } catch (e: Exception) {
                report(e)
                return false
            }
            val sent = batch.map { it.id }.toSet()
            outbox = outbox.filterNot { it.id in sent }
            // The server now counts these, so move today's ones from "waiting" into the server's count.
            val today = LocalDate.now()
            val counted = batch.count { it.day == today && it.grade != Grade.FLAG }
            if (counted > 0) store.setServerReviewed(today, store.serverReviewed(today) + counted)
            // Take the server's state for each card, except cards answered again while this batch
            // was in flight: their local state already includes the newer, unsent review.
            val pending = outbox.map { it.card }.toSet()
            cards = cards.map { c -> states[c.id]?.takeIf { c.id !in pending }?.let { c.copy(state = it) } ?: c }
            saveAll()
        }
        _state.update { it.copy(message = null) }
        return true
    }

    private suspend fun pullLocked() {
        try {
            val today = LocalDate.now()
            val reply = withContext(Dispatchers.IO) { api().getCards(today) }
            val (d, c) = Json.parseCards(reply)
            if (reply.has("reviewedToday")) store.setServerReviewed(today, reply.optInt("reviewedToday"))
            decks = d
            cards = Leitner.replay(c, outbox) // normally empty: flushLocked just ran
            saveAll()
            _state.update { it.copy(message = null) }
        } catch (e: Exception) {
            report(e)
        }
    }

    private fun report(e: Exception) {
        if (e is ApiError && e.status == 401 && store.idToken != null) _state.update { it.copy(needsSignIn = true) }
        val msg = when {
            e is ApiError && e.status == 401 && store.idToken != null -> "Signing in again…"
            e is ApiError && e.status == 401 -> "The server rejected the passphrase. Sign in with Google in Settings."
            e is ApiError -> "Server error ${e.status}: ${e.message}"
            e is IOException -> "Offline. Showing saved cards; reviews will sync later."
            else -> "Sync failed: ${e.message}"
        }
        _state.update { it.copy(message = msg) }
    }

    private fun api() = Api(store.serverUrl, store.idToken, store.passphrase)

    private fun saveAll() {
        val d = decks; val c = cards; val o = outbox; val s = seen.toMap(); val h = history
        viewModelScope.launch(disk) {
            store.saveCards(d, c)
            store.saveOutbox(o)
            store.saveSeen(s)
            store.saveHistory(h)
        }
    }

    /**
     * Picks the next card. With keepCurrent (after a sync) the card on screen stays, refreshed with
     * any edits from the server, unless it was flagged or deleted meanwhile.
     */
    private fun showNext(keepCurrent: Boolean = false) {
        val today = LocalDate.now()
        val current = _state.value.pick
        val fresh = current?.let { p -> cards.firstOrNull { it.id == p.card.id && !it.state.flagged } }
        val pick = if (keepCurrent && current != null && fresh != null) {
            current.copy(card = fresh)
        } else {
            Queue.next(cards, today, seen, lastDeck)
        }
        val newCard = pick?.card?.id != current?.card?.id || !keepCurrent
        _state.update {
            it.copy(
                decks = decks.associateBy { d -> d.id },
                pick = pick,
                turn = if (newCard) it.turn + 1 else it.turn,
            )
        }
        publishCounts()
    }

    private fun publishCounts() {
        val today = LocalDate.now()
        _state.update {
            it.copy(
                dueCount = Queue.due(cards, today).size,
                // The server's count for today plus this phone's answers it hasn't received yet.
                reviewedToday = store.serverReviewed(today) + outbox.count { r -> r.day == today && r.grade != Grade.FLAG },
                waiting = outbox.size,
                deckRows = decks.sortedBy { d -> d.title.lowercase() }.map { d ->
                    val inDeck = cards.filter { c -> c.deck == d.id && !c.state.flagged }
                    DeckRow(d, inDeck.size, inDeck.count { c -> c.state.due <= today })
                },
            )
        }
    }

    companion object {
        private val ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
    }
}
