# Recall for Android

The phone client for Recall, the spaced-repetition tool in acu-primer (on the phone: "Acu Recall").
It shows one card at a time,
grades it with the Leitner rules in `forgetting/CONTRACT.md`, and syncs with the Worker's
`/api/author/cards` routes. You sign in with Google (Credential Manager, in `Auth.kt`), and the app
sends the Google ID token, which the Worker checks (`src/worker/google.ts`). Sign-in replaced the
author passphrase in Nov 2026; a phone set up with the passphrase keeps working until it signs in.

It works offline. The last card list is cached on the phone, answers update the queue right away,
and reviews wait in an outbox until the server takes them. The footer shows how many are waiting.

Five tabs along the bottom:

- **Review**: the queue (due cards, then practice). The default.
- **Jobs**: the job agent's ranked list (it runs on a Fly.io Sprite). A job opens its skills with
  scores, reasons and quotes from the posting, Shortlist and Skip, and a deep dive: a chat where the
  agent researches the company, quizzes you, grades each answer and ends with a gap plan. A push
  notification arrives when a scan finishes; tapping it opens this tab.
- **Decks**: each deck with its stats and a "Start session" button. A session goes through every
  unflagged card in the deck, weakest first, with the card's source on top, and every answer counts
  (CONTRACT.md > Deck sessions). Stop any time; the summary lists missed cards with their sources.
- **Games**: Hand, Patience and Sprint, from `forgetting/games-research.html`. A game answer counts
  toward the schedule only when the card is due; otherwise it's practice. Patience is always practice.
- **Stats**: Known and Recall (last 14 days) per deck and in total, from `GET /api/author/cards/stats`,
  cached for offline. At the bottom, a quiet "Note to self" link.

**Note to self** is a private page (`GET /api/private/pages/note-to-self`, Google sign-in only)
shown in a WebView with JavaScript off (`ui/NoteScreen.kt`). It opens from a push every Friday at
19:00 Kampala time, or from the link on the Stats tab. The last copy is saved on the phone, so it
opens offline, and signing out deletes it.

Kotlin, Jetpack Compose and Material 3, one Gradle module, no networking library
(HttpURLConnection and org.json, both built into Android).

## Where things are

- `src/main/java/xyz/cmplx/recall/Leitner.kt`: the scheduling rules, the queue order and answer
  checking, in plain Kotlin. The tests in `src/test` cover it.
- `Rounds.kt`: deck session order, the summary counts, the stats wording, and the game rules (which
  cards each game deals, the fallbacks, Hand's bot, Sprint's best). Plain Kotlin, tested in `src/test`.
- `Markup.kt`: splits card text into prose, `inline code` and fenced blocks.
- `Store.kt`: settings, the card cache, the outbox, the stats cache, this phone's last 14 days of
  reviews (for the games), Sprint's best, JSON conversion.
- `Api.kt`: the HTTP calls.
- `RecallViewModel.kt`: the app's state, the sync logic, and navigation: `Screen` is a sealed
  interface in the state (a tab, a deck session or a game), and `MainActivity` switches on it.
- `ui/`: the theme (the Notebook colours), `CardFace.kt` (one card and its answer controls, shared by
  Review, sessions and games), the setup, review, home tab, session and game screens, and `Motion.kt`
  (the card flip and the right/wrong pulse).

## Build

You need the Android SDK at `~/Library/Android/sdk` (see `local.properties`) and Java 17 or newer.

Two files stay out of git, so a fresh clone needs them before it builds:

- `local.properties` gets a line `googleWebClientId=<id>.apps.googleusercontent.com`, the *Web*
  OAuth client id that Google sign-in asks for (the Worker's `GOOGLE_CLIENT_IDS` must include it).
- `google-services.json`, downloaded from the Firebase project, for push notifications.

```sh
cd android
./gradlew test assembleDebug
```

The APK lands at `build/outputs/apk/debug/recall-debug.apk`.

## Install

With the phone connected over USB (or wireless debugging) and `adb devices` listing it:

```sh
adb install -r build/outputs/apk/debug/recall-debug.apk
```

`-r` replaces the installed app and keeps its data (settings, cache, outbox).

On first launch it asks for the server URL (default `https://acu-primer.cmplxxyttmt.workers.dev`)
and shows a "Sign in with Google" button. Your account's email has to be in the Worker's
`ALLOWED_EMAILS`. Settings in the top bar changes the URL later. From the emulator, the local
dev server is `http://10.0.2.2:5179`. Plain HTTP is allowed for that address only.
