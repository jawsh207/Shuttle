# How Shuttle works

A plain-language tour of what happens when you ask Shuttle something, and which file does
each part. Paths are under `app/src/main/java/app/shuttle/assistant/`.

## Opening the assistant

When Shuttle is your default digital assistant, the assist gesture or a long-press of the power
button opens **the assistant panel** (`assist/AssistActivity.kt`): a sheet at the bottom of the
screen over whatever you were doing. It starts listening straight away (see Voice below). Tap
the dimmed area or press back to close it. Each time
it opens it starts a fresh conversation.

Shuttle becomes eligible for the assistant role by handling Android's "assist" request with an
ordinary activity. It doesn't register as a full voice-interaction service, because Android
would then also make Shuttle your system speech recogniser, replacing whichever speech-to-text
app you use.

The app's own icon opens **the chat** (`MainActivity.kt`, `ui/ChatScreen.kt`): the same
conversation full screen, laid out like the other apps in the family, with a search bar at the
top that searches what was asked and answered, and a settings gear on its right. Until the
first request it shows a greeting and a few suggestions to tap. It doesn't listen or open the
keyboard by itself, the keyboard closes once a typed message is sent, and it stays put when
a command opens another app. The assist gesture
always opens the small panel, never this chat.

Chats in this view are **saved as you go** (`chats/ChatStore.kt`): one small text file per chat
in the app's private folder, which only Shuttle can read. Android backup is off for the app,
so nothing leaves the phone. Tapping the search bar turns the page into the list of saved chats,
newest first, with New chat at the top; typing searches every chat; tapping one reopens it;
each has a trash button that deletes it after a confirmation, with Undo. Back from the list, search or Settings returns to the chat; back from the chat closes the app. The + beside the gear starts a new chat. A
saved chat keeps only text, so a card that was waiting for Send or Allow comes back as plain
text and can never be acted on later. The assist panel's quick commands aren't saved.

The gear opens **Settings** (`ui/SettingsScreen.kt`), sliding in over the chat: a checklist for
choosing Shuttle as assistant, granting permissions and special accesses, checking the voice
services and their settings, a Model section for downloading, updating or deleting the
model, a Chats section for turning saving off or deleting every chat,
and a button to try the assistant panel. Each section (Assistant, Permissions, Voice, Chats,
Special access) folds away from its heading, and while folded it shows a
one-line summary such as "3 of 4 allowed".

## Voice

Shuttle borrows the phone's own speech services (`voice/VoiceSession.kt`): Android's
speech recogniser API binds whichever recogniser is the system default, and the text-to-speech
API uses the default engine. So with Distillery chosen in Settings, Distillery listens and
speaks; with another engine, that one does. Shuttle needs the microphone permission only
because recognisers refuse callers without it; the recogniser does the recording.

Sometimes Android still refuses the recogniser the microphone while it records for Shuttle,
and the recogniser answers that it isn't allowed. Then `voice/VoiceScreen.kt` finds the
engine's own voice screen and Shuttle opens it instead: the engine records as itself in its
own window and hands the finished words back. The words show up only at the end, since that
screen sends nothing until it closes.

`ui/VoiceConversation.kt` runs the back-and-forth: listen, run what was heard, say the
answer, and for a call or text ask "Send it?" and listen once more. `engine/Replies.kt` decides
whether that answer is a yes or a no. It only accepts clear answers; anything else is treated
as a new request and the card stays on screen, so nothing is sent on a guess. Typed requests
go the same way but are never answered aloud.

The two voice settings (listen when the panel opens, speak replies) live in
`voice/VoicePrefs.kt`, which also lists the installed recognisers and engines for Settings and
shows which recogniser is in use. The Settings button for changing it opens Language & region
settings, where Android keeps the "Voice input" choice.

## From words to action

1. **You say or type a command** in the panel (`ui/AssistantPanel.kt`).
2. **The fast path reads it** (`engine/CommandParser.kt`). It tidies the text ("Hey Shuttle,
   um, can you…please" becomes the command itself), then checks it against a list of
   phrasings, questions ("is wifi on?") first. Each command has many: switching Wi-Fi off can be "turn off wifi", "kill the
   wifi", "shut the wifi off" or "wifi off"; turning brightness up can be "brighter" or "the
   screen is too dark". Message text is read exactly as said, so a text ending in "thanks" or
   "now" keeps it. A sentence with several commands ("turn off wifi and bluetooth") is split
   into one each, with the verb carried over; if any part isn't understood, nothing runs,
   except a remark before or after the request ("it's way too bright in here, make the screen
   dark", "I'm tired please turn airplane mode on", "set a timer for 5 minutes, the kids ate
   already"), which is skipped. Situations that mean a setting are understood too: "I'm about to board
   my flight" (airplane mode), "share my internet with my laptop" (hotspot), "stop the screen
   spinning" (auto-rotate), "I'm in a library" (silent), "time my eggs for 7 minutes". Most
   of these came from the model test, where the model gave advice instead of acting. More
   are in `engine/Situations.kt`, which turns a situation or loose wording into the plain
   command it means and reads that as usual: "it's pitch black in this closet" (flashlight),
   "the baby just fell asleep" (Do Not Disturb), "my battery is dying" (battery saver), "the
   pasta needs nine minutes" (a timer), "any word from Jake" (notifications), "am I doing
   anything Friday night" (calendar), "what's it like outside" (weather), "how much storage do
   I have" (the Storage page). Only whole messages that clearly mean one thing are caught: "I'm
   in the mood for pizza" and "how do I save battery" still go to the model. "Where did I park"
   and "what's my gym code" read just the matching remembered facts, and "at half five" means
   5:30.
   Reminders take looser wording too: "nudge/ping/poke me about…", "give me a heads up…",
   "let me know in 10 minutes", "add pay rent to my reminders for the 1st", and "I need to
   leave in 25 minutes, let me know" (a reminder of the first part, at its time). A comma
   inside one request ("set a timer, 10 minutes, for the pasta") is read as one request.
   Numbers said as words, clock times and durations are handled by `engine/Quantities.kt`
   ("seven thirty pm", "quarter to seven", "an hour and a half", "a couple of minutes"). An
   alarm without am/pm ("wake me at 6") goes to whichever 6 o'clock comes next.
3. **The result is a tool call**: a tool name and its arguments, such as `set_timer` with
   `seconds = 600`. Every tool and its arguments are listed in `engine/ToolSchemas.kt`, which
   is also exported as [tools.json](tools.json) for a tool-calling model.
4. **The tool runs** (`tools/DeviceTools.kt` finds it by name):
   - `tools/Switches.kt`: flashlight, Wi-Fi, mobile data, NFC, Bluetooth, airplane mode,
     location, hotspot, dark theme, Do Not Disturb, auto-rotate, brightness.
   - `tools/Sound.kt`: ringer mode, media volume, play/pause/next/previous.
   - `tools/Communication.kt`: calls and texts, including finding contacts by name.
   - `tools/Clock.kt`: alarms, timers, the time and date.
   - `tools/Apps.kt`: opening apps, directions, battery.
   - `tools/Status.kt`: "is X on?" for every switch, the ringer, brightness and volume, and
     "what's on?" for a summary. For anything Shuttle can switch, the answer is a card offering
     the opposite ("Wi-Fi is on. Turn it off?"). Android hides the hotspot's state from apps,
     so that question offers its settings instead. The flashlight's state only arrives through
     a notification from Android, which Shuttle starts listening for when the panel opens.
   - **Switches are read before and after** (`tools/SwitchCheck.kt`, deciding in
     `engine/SwitchState.kt`). Anything `Status.kt` can read is checked first: "turn off dark
     mode" when it's already off says so instead of opening settings or tapping a tile, and
     "toggle" goes by the phone's real state. After Shuttle changes a setting itself
     (auto-rotate, adaptive brightness) or taps its Quick Settings tile, the setting is read
     again (for up to a few seconds for tiles), and if it didn't change the card says
     "I tried, but … is still on." instead of claiming it worked.
5. **A card shows what happened** (`ui/AssistantPanel.kt`), with copy and read-aloud buttons
   under each answer (copying drops the Markdown symbols; reading uses the phone's
   text-to-speech, and tapping again stops it), with any Markdown in an answer
   shown as formatting and left out when it's read aloud (`text/Markdown.kt`). The list
   follows an answer as it's written, unless you've scrolled up. Enter in the text box starts
   a new line; only the send button sends. The
   conversation itself is kept by `ui/AssistantViewModel.kt`. The full-screen chat's
   conversation lives as long as Shuttle's process (`ChatHost` in `MainActivity.kt`), not just
   its screen.

If the fast path doesn't recognise the command, `engine/SmallTalk.kt` checks for the social
things people say (hello, thanks, "what can you do?", "never mind", which closes the panel).
Anything else goes to the on-device model (next section).

## The on-device model

Shuttle's model is IBM's Granite 4.2 3B (the Q4_0 build, which llama.cpp rearranges at load
time to suit the phone's processor, making it much faster than other 4-bit builds), running on the phone through llama.cpp. It handles
whatever the fast path doesn't: questions, conversation, unusual wordings, follow-ups.

- **The engine.** llama.cpp is part of the app (a git submodule at `app/src/main/cpp/llama.cpp`,
  pinned to a release). `app/src/main/cpp/shuttle_llm.cpp` is a small bridge that loads a model,
  runs a prompt and streams the reply back; `llm/LlamaEngine.kt` is its Kotlin side. Each turn
  re-uses what the model already read last time, so long chats stay quick.
- **Suiting the processor.** KleidiAI, Arm's library of fast matrix code (a git submodule at
  `app/src/main/cpp/kleidiai`), checks the processor when the model loads and uses the best
  instructions it has: the newer matrix ones from Pixel 8 on, dot-product ones before that. One
  app suits both.
- **Loading and memory.** `llm/LocalModel.kt` runs one reply at a time on a background thread.
  On a phone's CPU, reading a prompt is far slower than writing the answer, and every prompt
  starts with the same instructions and tool list. That start is read only once per model:
  the result is saved to a file in the app's private storage, and every later load restores it
  in a moment. Loading and restoring start whenever the chat or the panel comes into view (as
  soon as it has drawn its first frame, so the screen isn't slowed down), including coming
  back to Shuttle after the model was unloaded, and a question only has to read its own
  words. The instructions only change with an update, so the saved copy stays valid; the date
  goes in a separate short note after them. The model's memory (about 3 GB: the model itself, and 1 GB for the chat) is freed after ten
  quiet minutes with Shuttle out of view; while the chat or panel is showing, it stays loaded. The context is capped at 12,000 tokens: the instructions and tool list take
  about 1,500, the rest is for the chat, shared text and the reply. Replies can run to about 1,000
  tokens. Sampling is gentle (temperature 0.3, with min-p and a light repeat penalty so a
  small model doesn't loop through the same list item).
- **Answers carry on.** An answer keeps being written if you switch to another chat or close
  the app. The chat you left is set aside, saved, and its answer goes into it as it's written;
  opening it again shows it as it is, and it's saved again when the answer is done. Closing the
  app mid-answer reopens that chat. The swipe-up panel works the same way: closing it
  mid-answer doesn't stop the answer, opening the panel again within 15 minutes shows it, and
  panel conversations with an answer in them are saved to the chat list (when saving is on),
  so an answer finished unseen can be read there. Quick commands from the panel aren't saved. While the model is writing, `llm/AnswerService.kt` shows a
  quiet "Shuttle is answering…" notification (a short foreground service), so
  Android doesn't stop a closed app's work. One answer is written at a time: asking the model
  something else meanwhile says it's still finishing the other one.
- **Phone actions report what really happened.** When the model asks for a phone tool, only
  the tool's own result is shown, never the model's words about it: those are written before
  anything runs, and could claim "Dark mode is off" when it wasn't.
- **Text to work on.** A pasted article, or "translate this: …", goes straight to the model
  (`engine/GivenText.kt`): no quick rules, no thinking first, no automatic search, and its answer
  is never replaced, because a long text contains the words those rules look for. It counts as
  given text when it's over 240 characters, over 120 with line breaks, or starts by asking for
  work on the text after it. Shared text is treated the same. A long message being dictated
  ("text Mom saying…", a note, an email, a reminder) is still a command.
- **Saying yes to an offer.** When the model offers a phone action and asks ("I'll turn off
  cellular data. Would you like me to?"), a plain "yes" does exactly that straight away, if
  it's something the quick rules understand (`engine/Offers.kt`); otherwise the "yes" goes to
  the model, which thinks first.
- **No pretending.** For a request that sounded like a phone command, if the model called no
  tool but its reply says it did something ("Dark mode is now on.", "*(Reminder set)*",
  "I'll call Dave for you." with no question after it), the reply isn't shown
  (`engine/ActionClaims.kt`). If it was a request, the model gets one second try: it carries on
  from its own words, and this time it can write nothing but a tool call (the grammar below
  applies from the first word). Calls and texts still stop at their confirmation card. After a
  question ("how do I turn off Wi-Fi?") nothing is forced, so asking never changes anything.
  When there's no second try, or it fails, the reply becomes "I didn't manage to do that on the
  phone. Try saying it another way…".
  A reply that asks for a missing detail is kept.
- **No going round in circles.** Asked to double-check a date sum, the model once re-worked it
  out loud for screens on end ("Wait—", "No, actually…", "Better method:"). Three guards
  stop that. The instructions tell it to give one answer, without thinking out loud or
  correcting itself midway. "Are you sure?", "double check" or "you're wrong" right after one
  of its answers goes to it with a note to check quietly and reply in a sentence or two
  (after an instant answer, the exact answer is simply shown again). And the answer is
  watched as it's written (`engine/Rambling.kt`): three restarts like those, or the same
  sentence three times, stop the model at once, and a short note saying so is shown instead.
- **Tool calls are held to the real tools.** `llm/ToolGrammar.kt` turns the model's tool list
  into a llama.cpp grammar. Nothing is constrained while the model writes an answer, but once
  it writes `<tool_call>`, it can only write a tool it was given, that tool's parameter
  names, and for fixed choices one of the allowed values ("dark_mode", "on"/"off"/"toggle"),
  and the reply ends after the last call. So it can't invent a tool or a setting, or leave a
  call half-written. To keep this cheap on a phone, each word is picked first and only that
  word is checked against the grammar; all ~100,000 possible tokens are checked only when the
  grammar refuses it (`shuttle_llm.cpp`).
- **Threads.** Phones mix fast and slow cores, and the model's threads wait for each other, so
  `llm/Cores.kt` uses as many threads as there are fast cores (up to six), for reading and for writing.
  The threads are kept between words (`shuttle_llm.cpp`): starting new ones for each word,
  llama.cpp's default, made writing on a Pixel 8 many times slower. Settings › Model › Speed
  test in Shuttle Debug times different numbers of threads, then again with 3,600 tokens
  already loaded, as in a real chat (every word looks back over all of them), and names the
  processor instructions in use.
- **Timing.** The test build (Shuttle Debug) shows under each model answer how many tokens it
  read and wrote and how long each took, so slow answers can be measured on a real phone; the line is saved with the chat.
  After an update changes the model's instructions, the first answer waits while they're read
  afresh; it says "Getting ready after an update (only this once)…" instead of "Thinking…".
  Any long read (over 300 tokens: a long chat, a page, or the instructions again) shows its
  progress ("Reading… 40% of 3900 tokens"), and if there's no saved copy of the instructions
  after a reply (the warm-up's save failed or never ran), one is saved then, so the next load
  doesn't read them all again.
- **The model test.** `eval/cases.tsv` lists requests that reach the model (unusual wordings,
  follow-ups like "turn it back on", questions that should be searched, questions that
  should just be answered) with the tool call each should make.
  `app/src/test/.../llm/ModelEvalTest.kt` sends each one to the real model with the app's
  own prompt, tools, grammar and sampling, and scores the calls. It also scores the whole
  assistant: each request goes through `engine/Router.kt`, the same code the app uses to decide
  who answers (quick rules, follow-ups, a "yes" to an offer, searches, the model), so only what
  the app would really send to the model is judged on the model's reply. `eval/fresh.tsv` holds
  wordings no quick rule was written from; its whole-assistant score is the honest measure of
  how Shuttle copes with what nobody planned for. Replies that only claim to act get the app's
  second try, and the report scores the same replies without and with it. The cases only the
  model handles run three times, since its replies vary from run to run. It runs in the "Model test"
  workflow (`.github/workflows/model-test.yml`) on GitHub's machines, whenever something the
  model sees changes or by hand; the report is on the run's page. Elsewhere the test is
  skipped.
- **Stopping.** Stop asks the native code to abort, which llama.cpp checks during every step of
  its work, so it stops even while a long prompt is still being read.
- **Getting the model.** `llm/ModelManager.kt` keeps track of it and `llm/ModelDownloadService.kt`
  downloads it, only when the user taps Download. Shuttle downloads it itself, as a background
  service with a progress notification, rather than handing it to Android's system downloader:
  that way "Wi-Fi only" applies immediately (on mobile data it pauses and waits), a dropped
  connection resumes where it stopped, and if the phone is online but Shuttle's Network
  permission is off (GrapheneOS only asks for it when an app is first installed), it says so
  and offers App info. The finished file's SHA-256 has to match the one in
  `models/manifest.json` or it's deleted. The app checks that manifest on GitHub for a newer
  model and offers it in Settings; a copy of the current choice is built in (`llm/ModelSpec.kt`).
- **Who handles a message.** `engine/Router.kt` decides it all, in one order, and the first that
  applies wins: text given to work on goes to the model; then follow-ups ("yes" to an offer,
  "turn it off", "continue"); then phone commands and outright searches, however the rest is
  worded; then instant answers; then emergencies; then small talk; and last the model, with how
  it answers decided there too (search first, think first, the reminder to act). The app and the
  model test both go through it. `eval/routes.tsv` lists messages with where each must end up,
  including ones that must be left alone, and `RouterExamplesTest` checks every rule against
  all of them, so a new rule can't quietly break an old one.
- **Emergencies.** `engine/HealthSafety.kt` catches someone who took too much of a medicine or
  swallowed or ate something harmful, with or without a model downloaded, and answers with fixed
  text: Poison Control's number (or the pet poison line), when to call 911, and what not to do.
  It needs a medicine, a poison or a swallowed object to be named, and comes after the phone
  commands, so "text mom I had an extra slice" still sends the text. A question about how much
  of a medicine is safe is answered by the model with a line under it to check the label or ask
  a pharmacist, and any dose amount it writes anyway ("1,000 mg", "2 tablets") is taken out,
  sentence by sentence, with "I don't give doses" and where to find them in its place: told not
  to give doses, it once said 1,000 mg was the most an adult could take in a day. Asked the same questions five times, the model gave dangerous doses and told
  someone who had taken an extra pill to take another; searching first didn't help, because
  when the search found nothing it made doses up. A wrong number for Poison Control or the
  ASPCA's line in any of the model's answers is corrected before it shows.
- **Talking to it.** `llm/GranitePrompt.kt` writes the conversation in Granite's own format
  (from its published chat template). Thinking is off for questions, so answers start straight
  away; requests that sound like phone commands (`engine/ThinkHints.kt`: a setting, app,
  contact, alarm and so on, or a short reply right after a command that points back to it,
  like "turn it back" or "yes please") let the model think
  briefly first, because Granite 4.2 picks the right tool much more often when it does. So do
  short statements ("I'm stepping into a job interview"), which often want something done. These
  requests also reach the model with a one-line reminder to act rather than explain, which
  nearly doubled how often it did the right thing in the model comparison; the reminder isn't
  shown or kept in the chat. Messages about someone's health never get it. The
  thinking isn't shown, a call it only mentions while thinking doesn't count, and the
  tool grammar waits for a call after the thinking ends and
  reads tool calls out of the reply, hiding any stray thinking markers. `llm/ModelPrompts.kt`
  holds the instructions it's given: a general assistant first (questions, explanations,
  recipes, advice), starting with the answer and matching its length to the question, light
  Markdown for lists and key terms, calling a phone tool straight away (without asking first or
  describing it) when asked to do something on the phone or about the phone's own information,
  treating "turn it back on"-style follow-ups as another call, acting on situations as well
  as commands (with a few examples, such as "can't find my keys under the bed" → flashlight on), searching the web for anything current, and never naming a knowledge cutoff year
  (it can't know it). It's told to treat the user as an adult and answer sensitive subjects (health, drugs, law, security, mature themes) frankly and specifically, without lecturing, and to decline only requests that would seriously help someone hurt people. Earlier turns of the chat go along as context: a window of up to roughly
  3,000 tokens whose start stays put; when it outgrows that, the oldest turns are dropped until
  it's down to half. Dropping one turn per question would change the start of every prompt and
  make the model re-read the whole chat each time. Dropped turns aren't forgotten entirely:
  each leaves one line (the question and the first sentence of the answer) in a short record
  of the earlier chat that leads the window (`engine/ChatDigest.kt`), built instantly without
  the model; the newest lines are kept if it gets long. The model
  is told to treat short or vague messages as follow-ups and to build on its earlier
  answers when asked to continue, expand or change one. Only real answers are sent: Shuttle's
  own notes (errors, "Stopped.") are left out so the model doesn't repeat them.
- **Searching the web.** `engine/SearchKinds.kt` sorts the question first: place questions
  (opening hours, "nearest…", "…near me") go to OpenStreetMap's Nominatim search
  (`search/OsmPlaces.kt`) within about 25 km of the phone's rounded location, returning each
  place's address and its opening hours, phone and website when mapped; settled facts ("who
  was…", "what is…" with nothing current about them) go to Wikipedia; and if either finds
  nothing, or for anything else, `search/WebSearch.kt` asks DuckDuckGo's plain-HTML results
  page, then Wikipedia's search API (in the phone's language). Wikipedia and OpenStreetMap allow
  reuse with credit, which the sources under each answer give. `search/SearchResults.kt` reads
  DuckDuckGo's page (skipping ads, and spotting its "are you a robot?" page, which counts as no
  results) and writes the results out for the model. The model is told to search for anything
  current or likely to have changed. When it asks for `web_search`, or the user says "search
  for…"/"look up…", the search runs in the background ("Searching the web…"), the top two web pages are
  opened at the same time ("Reading the top results…", six seconds at most) and the paragraphs
  that share most words with the question kept (`search/PageText.kt`), about 900 characters
  of each and about 3,000 in all (halved in December 2026: the model reads every character
  before it writes, and the answers in testing were the same), and the results go
  back to the model as the tool's answer, and it writes the reply from them, with the pages
  listed as sources under it, folded away under "Sources (N)" with a chevron until tapped. An answer written from search results can't use phone
  tools, because a web page could contain words meant to make the model do something. Only
  https pages with a site name are opened, never addresses on the home network. One search per question. Shuttle doesn't wait to be told, either
  (`engine/SearchHints.kt`): a question plainly about now (news, scores, prices, money from one
  currency to another, who holds an office, new releases, a recent year) is searched first if it's short (up to 160 characters),
  and so is a bare topic typed as into a search engine ("serverless nostr relay": up to six
  words with no question, request or person in them). An answer that turns out to be
  "I don't have real-time information" or "want me to search?" is replaced by a search and a
  fresh answer; for a question about a thing ("what is…", "tell me about…", a bare topic), so
  is "I'm not familiar with…", "I don't have enough information…" or "could you clarify". To keep that from showing, an answer stays hidden (the card shows the model
  thinking) until its first sentence is written; one that starts as a deferral is stopped
  right there and the search runs instead. "Run a…" or "start an…" is never read as opening an
  app, and "open" or "run" with a name of more than one word that matches no installed app
  goes to the model as a question, rather than "I couldn't find an app called…". "Search it" or "look it up" searches the question asked before,
  unless that was a pasted or shared text. Only the search words are sent, cut to 120 characters
  whoever wrote them, so a pasted text can't go out whole. Wikipedia and OpenStreetMap are told
  that Shuttle is asking, as both require. If the search fails, the model answers from what it
  knows, and a note under the answer says it couldn't be checked online and why. Before
  the model is downloaded, a search shows the results themselves.
- **Follow-ups to a command.** "Turn it off", "switch it back on", "it's still on", "that
  didn't work" and "try again" act on the last phone command (`engine/FollowUps.kt`): "it's
  still on" after "flashlight off" turns it off again. "Undo that" and "switch it back" set
  the opposite, "same for Bluetooth" or "and the hotspot too" apply the same switch to
  another feature, "leave it off" sets it, and after an alarm "make it 9 instead" moves it.
  After a timer, alarm or reminder, "cancel it", "stop it", "turn it off" or "never mind"
  cancels that one: left to the model, "cancel that timer" once set a new 7-second timer.
  They're handled before the parser and
  never by the model, which could otherwise just say it had done it; the model is also told
  never to claim a change it didn't make with a tool.
- **Follow-ups versus commands.** Right after the model has answered, a few words that are
  otherwise phone commands ("continue", "next", "go back", "again") go to the model instead, so
  "continue" after a long answer carries on with it rather than starting the music; small talk
  ("no", "thanks") also goes to the model, as a reply to what it said. Saved chats remember
  which answers came from the model, so this works in a reopened chat too. To keep that start short and unchanging, it holds only the date (not the time), and
  the model sees a compact tool list: the twelve on/off switches are one "set switch" tool and
  every "is it on?" question is one "check setting" tool, which are turned back into the real
  tools before anything runs. Each tool is written as one short line (its name, arguments and
  choices, and what it does) rather than the JSON the model's format suggests: every word the
  model writes looks back over this start, and the shorter form halved it and wrote about a
  third faster, with the same score in the model comparison. For the same reason the model is
  offered only the tools the quick rules rarely leave to it (switches and settings checks,
  brightness, volume, calls and texts, alarms, timers and reminders to set, apps, directions,
  weather, the calendar, notifications, music and web search); the rest still run for their
  commands. And it's asked to keep longer answers to about 100 words unless asked for detail:
  in the comparison that wrote 30% fewer words, and scored a little better. That shorter wording was more
  willing to give medicine doses, so it says outright not to give dose numbers.
- **Doing things.** When the model asks for a tool, the call runs through the same device tools
  as a typed command. Arguments the tool doesn't declare are thrown away first, so the model
  can't mark a call or text as already confirmed: those always stop at the confirmation card.
- **On screen.** The reply streams into its card as it's written; a stop button replaces send
  until it's done. Before the model is downloaded, the empty chat offers the download, and
  other requests get a short note saying so.

## Cards that need you

- **Confirm**: calls and texts show who (and what, for a text) with **Call** or **Send**. A text
  like "text Sam I'm running late" has no clear break between name and message, so Shuttle tries
  the first three words, then two, then one, against your contacts, and shows the split it found.
  Confirming sends exactly what the card showed.
- **Allow**: when a tool needs something you haven't granted. Normal permissions (contacts,
  phone, SMS, nearby devices, calendar, location, notifications) use Android's permission
  dialog and then carry on. Do Not Disturb access, Modify system settings, notification access
  and phone control are switches in Settings: **Allow** opens the page, and **Try again** runs
  the command when you're back.

## Assistant tools

- **Reminders** (`tools/Reminders.kt`): Shuttle's own notifications, set with AlarmManager
  for the time said (`engine/When.kt` reads "at 6", "tomorrow at 9", "Friday", "in 20
  minutes"). They're kept in private storage and set again after a restart or update. "Remind
  me in 5 minutes" with nothing to remind still starts a timer. Repeating ones ("every 4
  hours", "every weekday at 7", "on Mondays and Thursdays at 6pm", `engine/Repeat.kt`) are set
  again for their next time each time they go off, skipping any missed while the phone was off,
  until cancelled. Rough amounts become set times: "twice a day" is 9 AM and 9 PM, "three times
  a day" 8 AM, 2 PM and 8 PM (up to eight a day), "morning and night" 9 AM and 8 PM, "two pills a
  day" twice a day, and "at 8 and 8" 8 AM and 8 PM. Ones every few minutes or hours keep quiet
  hours: none between 10 PM and 7 AM, the one that would fall there comes at 7 AM and the beat
  carries on from it, unless "even at night" is said; times the user named are kept as said.
  Only the quick rules set repeats; the model's tool list leaves them out.
- **Calendar** (`tools/CalendarTools.kt`): reading lists the day's (or week's) events from
  every calendar shown on the phone. Adding opens the calendar app's own new-event screen,
  filled in, for the user to save; Shuttle never writes to a calendar.
- **Messages** (`tools/Messages.kt`, with `MessagesService`, a notification listener the
  user turns on): reads the current notifications (chat apps' recent messages, others'
  text), newest first, optionally only from an app or person. Replies use the message's own
  Reply button, so the app it came from sends it, after a confirmation card. With nothing to
  reply to, "reply to Sam…" sends a text instead.
- **Weather** (`engine/Weather.kt`, `tools/WeatherTool.kt`): the US National Weather Service
  for places in the US (falling back to MET Norway if it doesn't answer), MET Norway
  everywhere else. Both are free for any use and keyless, and want a User-Agent naming the
  app; the answer credits the source. A named place is found on the phone in the GeoNames
  place list (`engine/Places.kt`, `assets/places/`): a region after the name narrows it, and
  otherwise the biggest match wins with a strong lean toward the user's own country.
  Without a place, the phone's approximate location is used, rounded to about a kilometre.
  Only coordinates are sent. Units follow the region. It runs in the background with a card
  that fills in. Sunrise and sunset ("when is sunset", "sunrise tomorrow in Paris") come from
  the same tool but are worked out on the phone (`engine/Sun.kt`), so nothing is sent; the
  weather services don't give them.
- **Settings shortcuts, camera, contacts, email, notes** (`tools/Shortcuts.kt`): settings
  pages by name (`engine/SettingsPages.kt`) and any app's App info; the camera for a photo,
  selfie or video; a contact's number, email, address or birthday; an email started in the
  email app; a note sent to the notes app (the only notes-like app that takes shared text, or
  the share sheet).
- **Music** (`tools/Music.kt`): Android's "play from search" request with what kind of thing
  it is (artist, album, song, playlist, genre), to the named app or the default player.
- **Alarms and timers** (`tools/Clock.kt`): the next alarm comes from Android (the time the
  clock app registered); showing and turning off go to the clock app. Timers Shuttle starts
  are kept with their end time (`TimerLog`) to say what's left; a running timer can't be
  stopped by an app, so cancelling opens the clock's timers. Reminders (Shuttle's own) can be
  listed and cancelled (`tools/Reminders.kt`). "Cancel tomorrow's
  alarm" (or "the alarm I've got in the morning") turns off the next alarm only if it really is
  tomorrow's; otherwise it's left on and the clock app's list opens. "Snooze" snoozes a ringing
  alarm in any clock app that takes the request. Android has no way for an app to turn every
  alarm off, so "delete all my alarms" opens the list and says so. Snoozing and "all" are only
  for the quick rules: the model's tool list leaves them out, so its instructions, and how it
  was measured, stay the same. Do Not Disturb can't be turned on for a while by an app, so "do
  not disturb for an hour" turns it on and sets a reminder to turn it off.
- **Call history** (`tools/CallHistory.kt`): missed and recent calls from the call log; "call
  them back" hands the last caller's number to the call tool, which confirms first.
- **Memory** (`engine/Memory.kt`, `tools/MemoryTools.kt`): facts the user asked to remember,
  in private storage. They go in the per-question note, so changing them never makes the
  model re-read its instructions, and any contact in a command is first looked up in them
  ("my wife" → Sam).
- **Routines** (`engine/Routines.kt`, `RoutineStore` in `tools/MemoryTools.kt`): a phrase
  ("good night", or "run my good night routine") runs its lines through the same parser, one
  after another; lines it doesn't understand are skipped and reported.
- **Sharing in** (`MainActivity`, `ui/ChatScreen.kt`'s `SharedCard`): Shuttle is a share target
  for text. The shared item waits above the chat; a button or a typed question sends it to
  the model with the instruction (up to about 8,000 characters). A link is fetched and its
  readable text taken first (`search/PageText.kt`). What was shared goes with follow-ups in
  the same session but isn't saved with the chat.
- **Instant answers** (`engine/InstantAnswers.kt`): arithmetic, unit conversions, the time
  in other places, sums with dollars ("a 20% tip on $45", "$80 plus 8% tax", "split $120 4 ways",
  shown as money), calendar sums (`engine/DateMath.kt`: "30 days after 11/28/2026", "how many
  days until Christmas", "what day of the week is July 4, 2027", leap years, days in a month,
  the week number, ages, and holidays that move, such as Easter, Thanksgiving and Mother's Day)
  and clock sums (`engine/TimeMath.kt`: "what time will it be in 90 minutes", "how long until
  5pm", "3pm Eastern in London", the time difference between two places), and more with one
  right answer (`engine/Numbers.kt`: "what percent is 30 of 120", "half of 350", factorials,
  averages, rounding, fractions, Roman numerals, letter counts, loan payments and compound
  interest, heights in feet and inches, and a coin, dice or a random number, which a model
  can't really pick), answered before the model
  (which is slower and gets sums and dates wrong). Only a question it fully understands is
  answered there. Dates with slashes are read month first, and a date without a year is its
  next occurrence (its last one after "since"). "Are you sure?", "double check" or "you're
  wrong" right after one gives the same answer again, saying it's exact, with a day count
  shown month by month, rather than letting the model second-guess it.

## What Android lets an app do

Shuttle uses only what any app may do, without root or Shizuku. Since Android 10 apps can't
switch Wi-Fi, mobile data or NFC, so those tools open the system's floating panel for that
setting. Bluetooth on uses the system's confirmation prompt. Bluetooth off, airplane mode,
location, hotspot and dark theme open their settings pages. Everything else changes directly.

### Phone control (optional)

The optional **phone control** service (`tools/QuickTilesService.kt`, an accessibility
service) gets around that the way a person would. It hears only the system UI's events and
reads the shade only while carrying out a request.

- **Quick Settings tiles.** With it on, those switches and the `quick_setting` tool (any tile
  by name) are done by `tools/QuickTiles.kt`. It opens Quick Settings, finds the tile by its
  label (`engine/QuickTileNames.kt` matches names and reads "On"/"Off"), taps it only if that
  changes anything, checks the result and closes the shade.
- **Finding the tile.** Real tiles (which say whether they're on) are preferred over status
  bar icons with the same name, such as the Wi-Fi and Bluetooth icons at the top of the shade.
  Later pages are reached by paging the element holding the most tiles (not the notification
  list), or by swiping across the tiles if that changes nothing.
- **Tapping.** Newer Android splits a large tile in two: the icon switches it, the rest opens
  its details. So Shuttle taps the tile's own switch element if it has one, then touches the
  icon (the start of a wide tile), then the tile as a whole, checking after each try and going
  back if a tap opened the details. It never taps again once the tile has changed.
- **Dialogs.** A tile that opens a dialog (Internet, Bluetooth) has the right switch in it
  used. Android's own confirmations ("Turn off mobile data?") are answered with the matching
  button. A dialog Shuttle can't work out is left open, and the reply quotes it.
- **Mobile data** never uses a Wi-Fi tile or switch. Every page is searched for a tile called
  Mobile data (or one named after the carrier that mentions LTE, 5G and so on) before the
  combined Internet tile is tried, and that only through its dialog: an Internet tile that
  switches by itself is Wi-Fi's, so the tap is undone.
- **Fallbacks.** If no tile matches, a switch opens its panel or settings page, saying so and
  listing the tiles found.
- **Timing.** Tapping watches the screen for a second or two, so it runs on its own thread:
  the assistant shows a "Tapping Quick Settings…" card and fills it in, and several commands
  in one sentence wait for each other.
- **Phone actions** (`tools/PhoneActions.kt`): screenshot, lock, home, back, recent apps,
  notifications, Quick Settings, power menu and split screen, Android's own actions for
  accessibility services. The panel closes first and the action follows a moment later, so a
  screenshot shows the app underneath.

Directions use a standard map link, so they open in whatever maps app you have. Alarms and
timers are created in your own clock app, which rings them.

## Files

| File | What it is |
| --- | --- |
| `MainActivity.kt` | Launcher entry: the full-screen chat, with Settings over it |
| `ui/ChatScreen.kt` | Full-screen chat: search bar, saved-chat list, new chat, settings gear, greeting and suggestions |
| `engine/GivenText.kt` | Telling a pasted text to work on from a question or command |
| `engine/SearchHints.kt` | When to search without being asked: current questions, "I can't know" answers, "search it" |
| `search/WebSearch.kt` | Searching: the source that fits first, then DuckDuckGo's HTML results and Wikipedia |
| `engine/SearchKinds.kt`, `search/OsmPlaces.kt` | Sorting a question to a source; nearby places and opening hours from OpenStreetMap |
| `search/SearchResults.kt` | Reading DuckDuckGo's results page; results written out for the model |
| `llm/LlamaEngine.kt` | Kotlin side of the native bridge to llama.cpp |
| `llm/AnswerService.kt` | Keeps Shuttle running (with a notification) while an answer is written |
| `llm/LocalModel.kt` | Loads the model when needed, streams replies, unloads when idle |
| `llm/Cores.kt` | Fast and slow processor cores, and how many threads the model uses |
| `llm/ModelManager.kt` | The model's state: download, check, install, update, delete |
| `llm/ModelDownloadService.kt` | Background download with progress notification, resume and Wi-Fi rule |
| `llm/ModelSpec.kt` | Which model, where from, its checksum; reads `models/manifest.json` |
| `llm/GranitePrompt.kt` | Granite's prompt format and tool-call reading |
| `engine/Router.kt` | Who handles a message, in one order: given text, follow-ups, commands and searches, instant answers, emergencies, small talk, then the model and how it answers |
| `eval/routes.tsv` | Messages and where each must end up, checked against every rule by `RouterExamplesTest` |
| `engine/ChatDigest.kt` | The short record of a long chat's turns the model no longer sees |
| `engine/Offers.kt` | Reading the phone action the model offered, for a "yes" |
| `engine/ActionClaims.kt` | Spotting replies that claim a phone action that never happened |
| `engine/Rambling.kt` | Spotting an answer going round in circles, so it's stopped |
| `engine/HealthSafety.kt` | Fixed answers for someone who took or swallowed something harmful, so the model never writes them; dose amounts taken out of dose answers |
| `engine/ThinkHints.kt` | Which requests the model thinks about before replying, and which come with a reminder to act |
| `llm/ToolGrammar.kt` | The grammar that holds the model's tool calls to the real tools |
| `eval/talk-or-act.tsv`, `eval/answers.txt`, `eval/health.txt`, `.github/workflows/model-compare.yml` | The model comparison: other ways of instructing the model, tried on the same requests without changing the app, with their written answers to compare; `SHUTTLE_EVAL_ONLY=speed` times written answers |
| `eval/cases.tsv`, `eval/fresh.tsv`, `.github/workflows/model-test.yml` | The model test: requests, the calls they should make, and the run that scores them |
| `llm/ModelPrompts.kt` | The model's instructions, its tools, and the argument safety check |
| `app/src/main/cpp/shuttle_llm.cpp` | Native bridge: load, generate (with the tool grammar), free |
| `app/src/main/cpp/CMakeLists.txt` | How the native part is built: llama.cpp, KleidiAI and the bridge in one library |
| `models/manifest.json` | The project's current model choice, read by the app |
| `chats/ChatStore.kt` | Saved chats: one private text file each; listing, search, delete |
| `chats/ChatPrefs.kt` | Whether chats are saved |
| `ui/SettingsScreen.kt` | Assistant role, permissions, special access and voice settings |
| `assist/AssistActivity.kt` | The assistant panel over other apps |
| `ui/AssistantPanel.kt` | Conversation, input box and result cards |
| `ui/MarkdownText.kt` | Answers drawn with their formatting (lists, bold, code, links) |
| `text/Markdown.kt` | Reading the model's Markdown; plain words for speaking replies |
| `ui/AssistantViewModel.kt` | Holds the conversation; runs commands, confirmations and retries |
| `ui/VoiceConversation.kt` | Listen, run, speak the answer, ask yes/no for calls and texts |
| `voice/VoiceSession.kt` | The phone's speech recogniser and text-to-speech engine |
| `voice/VoicePrefs.kt` | Voice settings; installed recognisers and engines |
| `voice/VoiceScreen.kt` | Finds the engine's own voice screen, used when the microphone is refused |
| `engine/Replies.kt` | Reads a spoken yes or no |
| `ui/theme/Theme.kt` | Material 3 Expressive theme with wallpaper colours and Google Sans Flex, as in the other apps |
| `engine/Tools.kt` | Shared types: tool calls, tool descriptions, results, accesses |
| `engine/ToolSchemas.kt` | Every tool and its arguments; JSON export |
| `engine/CommandParser.kt` | Fast-path phrasings to tool calls |
| `engine/Situations.kt` | Situations and loose wordings, turned into the plain command they mean |
| `engine/Quantities.kt` | Number words, clock times, durations |
| `engine/SmallTalk.kt` | Replies to hello, thanks, "what can you do?", "never mind" |
| `tools/*.kt` | The device tools, grouped as above (`Status.kt` answers "is it on?") |
| `tools/QuickTiles.kt` | Tapping Quick Settings tiles: finding, reading, tapping, dialogs |
| `tools/QuickTilesService.kt` | The optional accessibility service (phone control) behind tiles and phone actions |
| `tools/PhoneActions.kt` | Screenshot, lock, home, back, recents, power menu and the like |
| `tools/Reminders.kt` | Reminders: scheduling, showing, restoring after a restart |
| `tools/CalendarTools.kt` | Reading the calendar; adding events through the calendar app |
| `tools/Messages.kt` | Reading notifications and replying to messages; the notification listener |
| `tools/WeatherTool.kt` | Fetching the weather; the phone's approximate location |
| `tools/Shortcuts.kt` | Settings pages, App info, camera, contact details, email, notes |
| `tools/Music.kt` | Playing music by name |
| `tools/CallHistory.kt` | Missed and recent calls; calling back |
| `tools/MemoryTools.kt` | Remembered facts and routines, kept on the phone |
| `engine/FollowUps.kt` | "Turn it off", "it's still on", "try again", "cancel it": acting on the last command |
| `engine/Memory.kt` | Facts for the model; "my wife" → a name |
| `engine/Routines.kt` | Matching a routine's phrase; its lines as commands |
| `search/PageText.kt` | The readable text of a page, and the parts of a search result's page that fit the question |
| `engine/When.kt` | Days and times as said, for reminders and events |
| `engine/Repeat.kt` | How a reminder repeats: every few hours, every day, weekdays or certain days |
| `engine/InstantAnswers.kt` | Arithmetic, unit conversions, time elsewhere |
| `engine/DateMath.kt` | Calendar sums: days after a date, days until, day of the week, holidays, ages |
| `engine/TimeMath.kt` | Clock sums: time in N minutes, time until, time zone conversions |
| `engine/Numbers.kt` | Shares, fractions, Roman numerals, letter counts, loans, coin and dice |
| `engine/Sun.kt` | Sunrise and sunset, worked out on the phone |
| `engine/Weather.kt` | National Weather Service and MET Norway answers; the weather report |
| `engine/Places.kt` | Finding a named place in the offline place list |
| `app/src/main/assets/places/` | The place list: towns of 1,000+ people from GeoNames, with region, country, coordinates and time zone |
| `tools/places/make_places.py`, `.github/workflows/places.yml` | Build the place list from GeoNames and commit it (Actions › Update place list) |
| `engine/Json.kt` | A small JSON reader (testable without Android) |
| `engine/SettingsPages.kt` | Settings pages by name |
| `tools/SwitchCheck.kt`, `engine/SwitchState.kt` | Reading a switch before and after changing it |
| `engine/QuickTileNames.kt` | Tile labels for each switch, name matching, reading on/off |
| `tools/icon/make_icon.py` | Draws the launcher icon (foreground and one-colour version) and an SVG preview; run it from the repo root after changing a shape |
| `docs/tools.json` | Generated tool list for model work (kept in sync by a unit test) |
