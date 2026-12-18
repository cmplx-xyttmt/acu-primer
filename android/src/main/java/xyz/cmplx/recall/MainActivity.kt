package xyz.cmplx.recall

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import xyz.cmplx.recall.ui.BottomBar
import xyz.cmplx.recall.ui.DecksScreen
import xyz.cmplx.recall.ui.DiveScreen
import xyz.cmplx.recall.ui.GameScreen
import xyz.cmplx.recall.ui.GamesScreen
import xyz.cmplx.recall.ui.JobDetailScreen
import xyz.cmplx.recall.ui.JobsScreen
import xyz.cmplx.recall.ui.NoteScreen
import xyz.cmplx.recall.ui.Notes
import xyz.cmplx.recall.ui.RecallTheme
import xyz.cmplx.recall.ui.ReviewScreen
import xyz.cmplx.recall.ui.SessionScreen
import xyz.cmplx.recall.ui.SetupScreen
import xyz.cmplx.recall.ui.StatsScreen

/**
 * The app's single Activity (an Activity is one screen Android can launch). With Compose there is no
 * XML layout: setContent hands Android a composable function, and the screens below switch on state.
 * Which screen shows is `state.screen` (see Screen in RecallViewModel.kt for why it lives there).
 */
class MainActivity : ComponentActivity() {
    /** Set when a notification tap opened (or brought back) the app: which screen to show. */
    private var openFromPush by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFromPush = intent.getStringExtra(Push.EXTRA_OPEN)
    }

    @OptIn(ExperimentalLayoutApi::class) // WindowInsets.isImeVisible
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Draw behind the status and navigation bars; the Column below pads itself with safeDrawingPadding.
        enableEdgeToEdge()
        Push.createChannel(this)
        openFromPush = intent?.getStringExtra(Push.EXTRA_OPEN)
        setContent {
            RecallTheme {
                // viewModel() returns the same RecallViewModel across rotations, creating it the first time.
                val vm: RecallViewModel = viewModel()
                // collectAsStateWithLifecycle turns the StateFlow into Compose state, and stops
                // collecting while the app is in the background.
                val state by vm.state.collectAsStateWithLifecycle()
                val scope = rememberCoroutineScope()

                // Sign in with Google needs an Activity, so it runs here and hands the token to the ViewModel.
                fun signIn(silent: Boolean) = scope.launch {
                    try {
                        vm.signedIn(GoogleAuth.signIn(this@MainActivity, silent))
                    } catch (e: Exception) {
                        vm.signInFailed(e.message ?: "Sign-in didn't finish.", silent)
                    }
                }

                // Android 13+ asks before showing notifications. Ask once signed in, since that's when
                // the job agent's notifications start to mean something; either answer is fine.
                val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
                LaunchedEffect(state.email) {
                    if (state.email == null) return@LaunchedEffect
                    vm.registerPush()
                    if (Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                }

                // A tapped notification says which screen to open.
                LaunchedEffect(openFromPush, state.configured) {
                    if (openFromPush == "jobs" && state.configured) {
                        vm.selectTab(Tab.JOBS)
                        openFromPush = null
                    }
                    // The 8am Recall push (forgetting/GRILL.md, Dec 1 2026).
                    if (openFromPush == "recall" && state.configured) {
                        vm.selectTab(Tab.REVIEW)
                        openFromPush = null
                    }
                    // The Friday 19:00 "Note to self" push.
                    if (openFromPush == "note" && state.configured) {
                        vm.openNote(Tab.REVIEW)
                        openFromPush = null
                    }
                }

                // The token ran out or the server refused it: renew it without any UI if possible.
                LaunchedEffect(state.needsSignIn) {
                    if (state.needsSignIn) signIn(silent = true)
                }

                // Runs each time the app comes to the foreground: the "pull on open".
                LifecycleStartEffect(Unit) {
                    vm.refresh()
                    onStopOrDispose { }
                }

                if (state.showSignIn || state.editingSettings) {
                    // The back gesture leaves Settings instead of closing the app.
                    BackHandler(enabled = state.editingSettings) { vm.closeSettings() }
                    SetupScreen(
                        initialUrl = state.serverUrl,
                        email = state.email,
                        error = state.signInError,
                        canCancel = state.configured && state.signInError == null,
                        onGoogle = { signIn(silent = false) },
                        onSaveUrl = vm::saveServerUrl,
                        onSignOut = vm::signOut,
                        onCancel = vm::closeSettings,
                    )
                    return@RecallTheme
                }

                val screen = state.screen
                // Back stops a session or game, closes a summary, or returns to Review from another tab.
                // On the Review tab it isn't intercepted, so back leaves the app as usual.
                BackHandler(enabled = screen != Screen.Home(Tab.REVIEW)) { vm.back() }

                // safeDrawingPadding keeps everything off the system bars and the keyboard.
                Column(Modifier.fillMaxSize().background(Notes.current.page).safeDrawingPadding()) {
                    val body = Modifier.weight(1f)
                    // `when` on a sealed interface must cover every case, so a new Screen can't be forgotten here.
                    when (screen) {
                        is Screen.Home -> when (screen.tab) {
                            Tab.REVIEW -> ReviewScreen(
                                state = state,
                                onAnswer = vm::answer,
                                onKeepGoing = vm::keepGoing,
                                onSync = vm::refresh,
                                onSettings = vm::openSettings,
                                modifier = body,
                            )
                            Tab.JOBS -> JobsScreen(state, onOpen = vm::openJob, onRefresh = vm::loadJobs, modifier = body)
                            Tab.DECKS -> DecksScreen(state, onStart = vm::startSession, onRefresh = vm::loadStats, modifier = body)
                            Tab.GAMES -> GamesScreen(onStart = vm::startGame, modifier = body)
                            Tab.STATS -> StatsScreen(state, onRefresh = vm::loadStats, onNote = { vm.openNote(Tab.STATS) }, modifier = body)
                        }
                        is Screen.Session -> SessionScreen(
                            run = screen.run,
                            onAnswer = vm::sessionAnswer,
                            onStop = vm::stopSession,
                            onClose = vm::closeSession,
                            modifier = body,
                        )
                        is Screen.JobDetail -> JobDetailScreen(
                            job = state.jobs.firstOrNull { it.id == screen.id },
                            onBack = { vm.selectTab(Tab.JOBS) },
                            onStatus = vm::setJobStatus,
                            onDive = vm::openDive,
                            modifier = body,
                        )
                        is Screen.DiveChat -> DiveScreen(
                            job = state.jobs.firstOrNull { it.id == screen.id },
                            state = state,
                            onBack = { vm.openJob(screen.id) },
                            onSend = { vm.diveSend(screen.id, it) },
                            modifier = body,
                        )
                        is Screen.Note -> NoteScreen(state, onBack = { vm.back() }, modifier = body)
                        is Screen.Game -> GameScreen(
                            play = screen.play,
                            decks = state.decks,
                            onPick = vm::playCard,
                            onAnswer = vm::gameAnswer,
                            onStop = vm::stopGame,
                            onAgain = { vm.startGame(screen.play.kind) },
                            onDone = vm::closeGame,
                            modifier = body,
                        )
                    }
                    // The tabs show on the home screens only, and hide while the keyboard is open
                    // (a number card) so the card keeps the room.
                    if (screen is Screen.Home && !WindowInsets.isImeVisible) {
                        BottomBar(screen.tab, onSelect = vm::selectTab)
                    }
                }
            }
        }
    }
}
