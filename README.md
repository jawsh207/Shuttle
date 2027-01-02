# Shuttle

A private, on-device assistant for Android, built for GrapheneOS and other phones without
Google services. Set it as your default digital assistant and it opens over any app with the
assist gesture or a long-press of the power button. Built with Jetpack Compose and
**Material 3 Expressive**, licensed Apache 2.0. Needs Android 16 or later and a 64-bit ARM phone.

New here? [How Shuttle works](docs/HOW-IT-WORKS.md) is a plain-language tour of what the app
does and where each part lives in the code. Working on the code? See
[CONTRIBUTING.md](CONTRIBUTING.md).

## Two ways in

- **The assist gesture** (or a long-press of the power button) opens a small panel at the bottom
  of the screen, over whatever you're doing. It starts listening straight away.
- **The launcher icon** opens a full-screen chat, laid out like the other apps in the family: a
  search bar at the top for searching the conversation, and the settings gear on its right.

Both run the same commands the same way, and both stay in portrait on phones (Android lets
tablets and foldables rotate them anyway).

### Chats

Chats in the full-screen view are saved as you go, on the phone only. Tap the search bar to see
them, newest first, and type to search every chat. Tap one to reopen it, or tap its trash button to
delete it (after confirming, with Undo). **New chat** is at the top of that list, and the **+** next to the gear
starts one straight away. Each time you open Shuttle from the launcher, it starts a new chat.

Reopened chats are read-only history for anything that was waiting on you: an old "Send?" card
can't send. From the assist panel, only conversations with an answer in them are saved, not
quick commands. Closing the panel (or the app) while an answer is being written doesn't stop
it: it finishes, is saved, and shows if you open the panel again within 15 minutes. Settings › Chats turns saving
off and deletes every saved chat.

## What it does today

Shuttle understands spoken or typed commands for the phone itself. They all run on the device;
nothing is sent anywhere.

| Area | Examples |
| --- | --- |
| Flashlight | "flashlight on", "toggle the torch" |
| Radios | "turn off Wi-Fi", "Bluetooth on", "mobile data off", "NFC on" |
| Other switches | "airplane mode on", "location off", "hotspot on", "dark mode on", "switch to light mode" |
| Quick Settings tiles | "battery saver on", "turn on night light", "extra dim off", "data saver on", "start screen recording", "turn on the Caffeine tile", "tap the sync tile" |
| Do Not Disturb and ringer | "turn on do not disturb", "silence my phone", "vibrate mode" |
| Screen | "brightness 40%", "dim the screen", "auto-rotate off", "adaptive brightness on" |
| Media | "play", "pause the music", "next track", "volume up", "set volume to 30" |
| Calls and texts | "call Mom", "dial 555 123 4567", "text Sam saying I'm running late" |
| Clock | "set an alarm for 7:30", "wake me up at quarter to 7", "I have to be up by 6", "timer 10 minutes", "remind me in 5 minutes" |
| Music | "play Radiohead", "play Karma Police by Radiohead", "play the album OK Computer", "play my running playlist on Spotify", "play some jazz" |
| Alarms, timers and reminders | "when is my next alarm?", "cancel my 7am alarm", "cancel tomorrow's alarm", "how long is left on my timer?", "what reminders do I have?", "cancel the reminder to call Mom", "delete the dentist reminder", "snooze" |
| Calls | "who called?", "any missed calls?", "show my recent calls", "call them back" |
| Memory | "remember my wife's name is Sam" (then "text my wife…"), "what do you remember?", "where did I park?", "forget my gym code" |
| Routines | your own phrases, set up in Settings › Routines ("good night" → Do Not Disturb on, brightness 10%, alarm at 7) |
| Reminders | "remind me to call Mom at 6", "remind me tomorrow to take out the trash", "remind me in 20 minutes to check the oven", "remind me every 4 hours to take my meds", "remind me to take my medicine twice a day", "remind me to stretch every weekday at 3pm" |
| Calendar | "what's on my calendar today?", "what do I have Friday?", "am I free next Monday?", "add dentist to my calendar Friday at 3" |
| Messages | "read my notifications", "any new messages?", "what did Sam say?", "reply to Sam saying on my way" |
| Weather | "what's the weather?", "weather in Paris tomorrow", "is it going to rain?", "forecast this week", "when is sunset?" (worked out on the phone) |
| Phone | "take a screenshot", "lock the phone", "go to the home screen", "show recent apps", "power menu" |
| Settings | "open battery settings", "Bluetooth settings", "app info for Signal" |
| Camera | "take a picture", "take a selfie", "record a video" |
| Contacts and email | "what's Sam's number?", "when is Alex's birthday?", "email Sam about dinner saying see you at 7" |
| Notes | "add milk to my shopping list", "take a note that the code is 4512", "note to self: buy stamps" |
| Quick answers | "what's 15% of 80?", "5 miles in km", "how many cups in a litre?", "what time is it in Tokyo?", "30 days after 11/28/2026", "how many days until Christmas?", "what day of the week is July 4, 2027?", "when is Easter?", "a 20% tip on $45", "what time will it be in 90 minutes?", "3pm Eastern in London", "what percent is 30 of 120?", "2026 in Roman numerals", "flip a coin", "monthly payment on a $300,000 mortgage at 6% for 30 years" |
| Apps and places | "open camera", "navigate to the library" |
| Status | "battery", "what time is it", "what's the date" |
| Is it on? | "is Wi-Fi on?", "am I on silent?", "is the flashlight still on?", "what's the volume at?", "what's on?" |

These are only examples: each command understands many everyday wordings ("kill the wifi",
"it's too bright", "make it louder", "let Sam know I'm late", "wake me up at half past six",
"remind me in 10 minutes", "where's the nearest pharmacy"), and ignores hesitations and polite
extras ("um, could you… please"). Several commands can go in one sentence: "turn off wifi and
bluetooth", "set an alarm for 7 and a timer for 10 minutes". Shuttle only acts when it
understands every part.

It also answers the social things people say: hello, thanks, "what can you do?", and "never
mind" (which closes the panel).

Asking about a setting you can switch offers to flip it ("Wi-Fi is on. Turn it off?"); say or
tap yes. Android doesn't let apps check the hotspot, so Shuttle offers its settings instead. The
flashlight is known once Android has reported it, which happens as the panel opens.

Calls and texts always show who and what first and wait for you to tap **Call** or **Send**,
or to say yes or no.

## The on-device model

Anything the commands above don't cover (questions, conversation, unusual wordings) goes to
**Granite 4.2 3B**, IBM's Apache 2.0 model, running entirely on the phone through
[llama.cpp](https://github.com/ggml-org/llama.cpp). There's no account, no API key and no usage
limit, and nothing you ask leaves the phone, except the words of a web search (below).

- **Download once:** Settings › Model › Download (2.1 GB, Wi-Fi only by default). It continues
  with Shuttle closed, shows progress in the notification shade, resumes after a dropped
  connection, and pauses on mobile data while "Wi-Fi only" is on. Until then, phone commands
  work and other requests get a short note saying the model isn't downloaded yet.
- **GrapheneOS Network permission:** GrapheneOS asks about network access only when an app is
  first installed; an update that adds it (like this one) starts with it off, and there's no
  prompt an app can show. If it's off, Settings › Model says so and opens App info, where it's
  under Permissions › Network.
- **Checked before use:** the download's SHA-256 must match the one in
  [models/manifest.json](models/manifest.json); anything else is deleted.
- **Updates:** the project chooses the model in `models/manifest.json`. When it changes,
  Settings offers the update. Users never pick or configure a model.
- **Tools:** the model can use every phone command. Calls and texts it starts still stop at the
  confirmation card, and it can't skip it.
- **Speed:** the model's instructions are read once per model and the result is saved, so
  later openings restore it in a moment and each question only has to read your words. They're
  kept short, with each tool written as one line, because every word of an answer looks back
  over them: halving them made answers about a third faster in testing. Longer answers are
  kept to about 100 words unless you ask for detail, and only about 900 characters of each
  web page are read after a search, so answers start and finish sooner. The
  build used (Q4_0) is one llama.cpp runs especially fast on phone CPUs, and the fastest
  instructions the phone's processor has are picked when the model loads (Pixel 8 and later
  have newer ones made for this). Replies stream in as they're written, and **Stop** works at any point.
- **Copy and read aloud:** buttons under every answer copy it as plain text or read it out
  with your text-to-speech engine.
- **Answers:** short and to the point, with lists, bold and code shown as formatting (and read
  aloud without the markup).
- **Memory:** about 3 GB while loaded. It loads when Shuttle opens (if downloaded) and unloads
  after ten quiet minutes.
- **Knowledge date:** the model doesn't know exactly when its training data ends, so it's told
  never to name a cutoff year.

**Health answers the model never writes.** A 3B model gets doses wrong too often to be trusted
with emergencies. When someone took too much of a medicine or swallowed something, Shuttle answers
with fixed text: Poison Control's number (1-800-222-1222 in the US) or the ASPCA pet poison line,
when to call 911, and what not to do while waiting. A question about how much of a medicine is
safe is answered without any dose amounts (any the model writes are taken out) and points to the
label or a pharmacist, and a wrong
Poison Control or ASPCA number in any answer is corrected before it shows.

## Web search

For anything current ("who's the current president of France?", "latest GrapheneOS release")
the model searches the web first and answers from the results, which are listed as **Sources**
under the answer, hidden until you tap "Sources" to open the list; tap one to open it. It opens the top two web pages to read them, not only
the search's summaries. Short questions plainly about now (news, scores, prices, who holds an office) are searched
straight away, and if the model ever answers "I don't have real-time information" instead,
Shuttle searches and answers again rather than asking you to. You can also ask outright:
"search for…", "look up…",
"google…", "find out … online". Before the model is downloaded, a search shows the results
themselves.

- **Sources:** it starts with the one that fits. Opening hours and nearby places ("is the
  library open on Sunday?", "nearest pharmacy") come from OpenStreetMap, around where the phone
  is; settled facts ("who was Ada Lovelace?") from Wikipedia; news, prices, scores and anything
  else from DuckDuckGo's plain-HTML results, then Wikipedia (in the phone's language). No
  account, key or server of Shuttle's own.
- **What's sent:** only the search words (at most 120 characters), never the rest of the chat.
  Text you paste or share to work on isn't searched for automatically; if the model decides a
  search would help, it writes a few words of its own. For a place question,
  also a box of about 25 km around the phone's location, rounded to about a kilometre (only
  with the Location permission; without it, place questions use the web search).
- **Pages it opens:** Shuttle visits the top two results itself, so those sites see a visit
  from your phone's address, as if you had tapped them. They get nothing else from the chat. Phone tools are
  off while it answers from web pages, so a page can't make Shuttle do anything.
- **When a search fails:** the model answers from what it knows, with a note that it couldn't
  be checked online.
- **Limits:** DuckDuckGo sometimes answers with a "prove you're not a robot" page instead of
  results, especially to unusual networks; Shuttle then uses Wikipedia alone. Sources aren't
  kept when a chat is saved, only the answer.

## Voice

Shuttle has no speech engine of its own: it listens through your phone's default speech
recogniser and speaks through your default text-to-speech engine, so whichever on-device engine
you've chosen (Distillery, or any other) is the one used. Change them in Settings and Shuttle
follows.

- The panel starts listening as soon as it opens; tap the mic to speak again, or start typing to
  use the keyboard instead. Tap the moving indicator to stop listening early.
- Answers to spoken requests are spoken back; typed requests get text only.
- For a call or text, Shuttle reads out who and what and asks "Send it?". Only a clear yes or no
  counts; anything else is taken as a new request and the card stays on screen to tap.
- The chat from the launcher icon doesn't start listening on its own; tap the mic.
- Both behaviours can be turned off in Settings (*Listen when the panel opens*, *Speak replies*).
- If Android refuses your speech engine the microphone while it listens for Shuttle, Shuttle
  opens the engine's own voice screen instead. Your words come back when that screen closes,
  so they don't appear as you speak.

## What Android allows (no root, no Shizuku)

Shuttle uses only what a normal app may do, so some switches need one tap from you:

- **Changes directly:** flashlight, Do Not Disturb, ringer mode, brightness, auto-rotate,
  adaptive brightness, media playback and volume, alarms, timers, calls and texts.
- **Opens the system panel** (you tap the switch): Wi-Fi, mobile data, NFC. Android hasn't let
  apps switch these since Android 10.
- **Asks to confirm:** Bluetooth on (the system "allow Shuttle to turn on Bluetooth?" prompt).
- **Opens the settings page:** Bluetooth off, airplane mode, location, hotspot, dark theme.

### Phone control (optional)

Turn on **Phone control** (Settings › Special access › Open takes you to Android's
Accessibility page; it's listed there as *Shuttle phone control*, sometimes under
**Downloaded apps**) and Shuttle switches these itself, the way you would: it opens Quick
Settings, taps the tile (paging through if it's not on the first page), checks that it changed
and closes the shade again. That covers Wi-Fi, mobile data, NFC, Bluetooth, airplane mode,
location, hotspot and dark theme, plus any other tile by name: battery saver, night light,
extra dim, data saver, screen record, cast, or a tile from another app ("turn on the Caffeine
tile").

- **Dialogs:** where a tile opens a dialog instead (Internet, and Bluetooth on some
  versions), Shuttle uses the switch inside and closes it. Tiles that only open something
  (screen record, cast) are tapped and left open for you.
- **What it can see:** it's an accessibility service, so Android warns that it could read the
  screen. It listens only to the system UI's events, reads the shade only while doing what
  you asked, and keeps nothing.
- **Restricted setting:** if Android says the setting is restricted (apps installed from a
  file), open Shuttle's App info, tap ⋮, choose **Allow restricted settings**,
  then turn it on.
- **Languages:** the built-in tile names are English. In another language, name the tile as
  your phone shows it ("turn on the … tile"); otherwise the switches fall back to their panel
  or settings page.
- **A tile that isn't there** (not added to Quick Settings) can't be tapped; Shuttle lists the
  tiles it found.
- **Phone actions** use the same service: screenshots, locking the phone, home, back, recent
  apps, the notification shade, Quick Settings, the power menu and split screen. The panel
  closes first, so a screenshot shows the app underneath. Restarting or turning off is left to
  you in the power menu.

### Notification access (optional)

Reading notifications and replying to messages needs **Notification access** (Settings ›
Special access › Open). Shuttle reads what's in your notifications only when you ask, and
keeps nothing. Replies go through the message's own Reply button, so the app it came from
sends them, after you confirm. With access off (or no message to reply to), "reply to Sam
saying…" sends a text instead. As with phone control, Android may first ask you to **Allow
restricted settings** in Shuttle's App info.

### Sharing into Shuttle

Share text or a link from any app (**Share › Ask Shuttle**). It waits at the top of the chat
with **Summarize**, **Key points**, **Explain** and **Translate**, or type your own question
about it. A link is opened and its article read first (the Network permission is needed for
that). Needs the downloaded model.

### Music, alarms, timers and calls

- **Music** uses Android's standard "play from search" request, so your music player finds
  and plays it; name the app to choose one ("…on Spotify"). Players that don't support the
  request can only be paused, resumed and skipped.
- **Alarms** belong to your clock app, which doesn't share its list: Shuttle can tell when
  the next one rings, show them, snooze the one that's ringing, and ask the clock app to turn
  one off (it may ask you to confirm). Android doesn't let apps turn every alarm off at once,
  so "delete all my alarms" opens the list for you.
- **Do Not Disturb for a while:** "do not disturb for an hour" or "until 3" turns it on and
  sets a reminder to turn it off, because Android doesn't let apps set how long it lasts.
- **Timers:** Shuttle knows how long is left on timers it started. Android gives apps no way
  to stop a running timer, so "cancel the timer" opens the clock's timers for you to tap.
- **Call history** needs the Call logs permission. "Call them back" calls the last person who
  rang, after you confirm.

### Memory and routines

- **Memory:** "remember…" keeps a fact on the phone; the model sees them with each question,
  and people named by relation ("my wife", "Mom") become the names you gave. Settings › Memory
  lists them to delete.
- **Routines:** Settings › Routines: a phrase, and the commands it runs, one per line, written
  as you'd say them. Lines Shuttle doesn't understand are pointed out.

### Weather, reminders and the calendar

- **Weather** comes from the US [National Weather Service](https://www.weather.gov/) for
  places in the US, and from [MET Norway](https://api.met.no/) (the forecasts behind Yr)
  everywhere else. Both are free for any use, need no key or account, and are credited under
  each answer. A named place is found in an offline list of about 170,000 towns built from
  [GeoNames](https://www.geonames.org/) (every town of 1,000+ people), so its name never
  leaves the phone. With no place named, Shuttle asks once for approximate location. Either way only
  coordinates are sent, rounded to about a kilometre for your own location. Like web search,
  it needs the Network permission on GrapheneOS.
- **Reminders** are Shuttle's own notifications (asked for the first time), on time even if
  the phone is asleep, and set again after a restart. Repeating ones ("every 4 hours", "every
  weekday at 7", "twice a day", "two pills a day", "morning and night") keep going until you
  cancel them ("cancel the reminder to take my meds"). "Twice a day" means 9 AM and 9 PM unless
  you say times ("at 8 and 8"). Ones every few hours stay quiet from 10 PM to 7 AM unless you
  say "even at night".
- **Calendar**: reading needs the Calendar permission and covers every calendar shown on the
  phone (local, DAVx⁵ and so on). Adding an event opens your calendar app's new-event screen,
  filled in, for you to save; Shuttle never writes to a calendar itself.

## Permissions

Nothing is asked for up front. Each command asks for what it needs the first time, and
Settings (the gear in the chat's search bar) lets you grant things ahead of time.

| Permission | Used for |
| --- | --- |
| Contacts | Finding people by name for calls and texts |
| Phone | Placing a call you confirmed |
| SMS | Sending a text you confirmed |
| Nearby devices | Showing the "turn on Bluetooth?" prompt |
| Internet (GrapheneOS: the Network permission in App info) | Downloading the model once, checking `models/manifest.json` for model updates, web searches (only the search words are sent) and opening the top results to read them, and the weather (only coordinates; a named place is looked up on the phone) |
| Wi-Fi and network state (granted at install) | Answering "is Wi-Fi on?" and "is mobile data on?" |
| Microphone | Voice input; speech recognisers only accept apps that hold it. The recogniser does the recording |
| Do Not Disturb access (special) | Do Not Disturb and silent mode |
| Modify system settings (special) | Brightness and auto-rotate |
| Phone control (optional accessibility service) | Tapping Quick Settings tiles for switches apps can't change; screenshots, lock, home and other phone actions |
| Notification access (optional, special) | Reading notifications and replying to messages, when asked |
| Calendar | "What's on my calendar?" |
| Call logs | "Who called?" and "call them back" |
| Approximate location | The weather where you are, when no place is named; places near you ("is the library open?") |
| Foreground service (granted at install) | Finishing an answer after you close the app, with a "Shuttle is answering…" notification |
| Notifications | Showing reminders (and the model download's progress) |
| Alarms and reminders (exact alarms, granted at install) | Reminders on time; set again after a restart |
| Set alarms | Creating alarms and timers in your clock app |

## Set as your assistant

Open Shuttle, tap the gear in the search bar, and tap **Choose** next to *Default assistant*, then pick Shuttle under
**Digital assistant app**. On GrapheneOS that's *Settings › Apps › Default apps › Digital
assistant app*. Then turn on the gesture or power-button long-press there if it's off.

## Build & install

Every push to `main` produces an optimized release APK (R8-shrunk, non-debuggable) signed with
Shuttle's release key; download it from the run's **Artifacts** under **Actions → Build**.
Each build has a higher version code, so it installs as an update over the last one.

Each run also publishes **Shuttle-debug-…** (the only APK until the release signing secrets
are set; see [Signing](#signing)): the same optimized build (the `preview` build type, so it opens at full
speed), signed with a throwaway test key that's kept in the repository (`app/debug.keystore`).
It installs next to release builds as *Shuttle Debug*, and each one updates the last (including
older, debuggable test builds), keeping the model and chats. It's for testing only: the key is
public, and releases never use it.

The repository includes llama.cpp and Arm's KleidiAI as git submodules, so clone with
`git clone --recursive` (or run `git submodule update --init` after cloning).

To build locally: `./gradlew assembleRelease`, `assemblePreview` (optimized, test key) or
`assembleDebug` (debuggable, much slower to open). Unit tests:
`./gradlew testDebugUnitTest`. Requires JDK 17, an Android SDK with compileSdk 37, and the Android NDK and CMake (Android Studio
installs both when asked).

**Where messages go.** `eval/routes.tsv` lists messages and where each must end up (a phone
command, an instant answer, the emergency answer, the model), including ones that must be left
alone. The unit tests check every rule against all of them, so add the message that showed a
problem there before changing a rule.

**Model test.** `eval/cases.tsv` lists requests and the tool call the model should make for
each. **Actions › Model test** runs them through the real model on GitHub's machines (it also
runs when the model's instructions or tools change) and puts the score and every miss on the
run's page. To run it yourself, start llama.cpp's `llama-server` with the model and run
`SHUTTLE_EVAL_URL=http://localhost:8080 ./gradlew testDebugUnitTest --tests '*ModelEvalTest'`.

### Releases

Push `release-notes/vX.Y.Z.md` to `main`, or run **Actions › Build release** and pick the
version bump. CI tags the commit and publishes a GitHub Release with the signed APK and a
change log since the previous release.

### Signing

CI signs with a key stored in four repository secrets:

| Secret | Value |
| --- | --- |
| `SHUTTLE_KEYSTORE_BASE64` | The keystore file, base64-encoded (`base64 -w0 shuttle.jks`) |
| `SHUTTLE_KEYSTORE_PASSWORD` | Keystore password |
| `SHUTTLE_KEY_ALIAS` | Key alias |
| `SHUTTLE_KEY_PASSWORD` | Key password |

With them, every push publishes **Shuttle-…**, signed with the release key and installing as
`app.shuttle.assistant`, alongside the **Shuttle-debug-…** test build (`app.shuttle.assistant.debug`,
throwaway test key), which is published either way. Without them CI still compiles and runs the
tests, and publishes only the test build.

Release builds are signed with this certificate (SHA-256), which you can check with
[AppVerifier](https://github.com/soupslurpr/AppVerifier) or `apksigner verify --print-certs`:

```
A9:98:54:3F:EA:69:10:94:B6:2C:8F:B5:8F:09:13:E2:FD:6A:4C:49:5F:A8:ED:10:30:D0:28:11:D0:0E:15:56
```

Keep a copy of the keystore and its password somewhere safe and offline (a password manager,
an encrypted backup). If they're lost, installed copies of Shuttle can't be updated: every
user would have to uninstall and install again.

## Roadmap

1. **Screen text:** answering questions about what's on the screen.

## License

Apache License 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
