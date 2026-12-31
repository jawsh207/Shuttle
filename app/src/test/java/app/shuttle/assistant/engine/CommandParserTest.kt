package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

/** The fast-path phrasings, and the ones it must leave for the model. */
class CommandParserTest {

    private fun call(name: String, vararg args: Pair<String, String>) = ToolCall(name, mapOf(*args))
    private fun check(text: String, expected: ToolCall?) = assertEquals(text, expected, CommandParser.parse(text))

    @Test fun switches() {
        check("Turn on the flashlight", call("flashlight", "state" to "on"))
        check("flashlight off", call("flashlight", "state" to "off"))
        check("torch on please", call("flashlight", "state" to "on"))
        check("toggle flashlight", call("flashlight", "state" to "toggle"))
        check("Hey Shuttle, turn off Wi-Fi.", call("wifi", "state" to "off"))
        check("switch wifi on", call("wifi", "state" to "on"))
        check("enable bluetooth", call("bluetooth", "state" to "on"))
        check("turn off mobile data", call("mobile_data", "state" to "off"))
        check("airplane mode on", call("airplane_mode", "state" to "on"))
        check("turn on wifi hotspot", call("hotspot", "state" to "on"))
        check("turn on dark mode", call("dark_mode", "state" to "on"))
        check("turn on do not disturb", call("do_not_disturb", "state" to "on"))
        check("dnd off", call("do_not_disturb", "state" to "off"))
        check("disable auto-rotate", call("auto_rotate", "state" to "off"))
        check("turn off adaptive brightness", call("auto_brightness", "state" to "off"))
        check("can you turn the location off", call("location", "state" to "off"))
    }

    @Test fun ringer() {
        check("silence my phone", call("ringer_mode", "mode" to "silent"))
        check("put my phone on vibrate", call("ringer_mode", "mode" to "vibrate"))
        check("vibrate mode", call("ringer_mode", "mode" to "vibrate"))
        check("silent mode off", call("ringer_mode", "mode" to "normal"))
        check("unmute my phone", call("ringer_mode", "mode" to "normal"))
    }

    @Test fun brightnessAndVolume() {
        check("brightness 40%", call("brightness", "level" to "40"))
        check("set brightness to 75 percent", call("brightness", "level" to "75"))
        check("set the brightness to max", call("brightness", "level" to "max"))
        check("turn up the brightness", call("brightness", "level" to "up"))
        check("dim the screen", call("brightness", "level" to "down"))
        check("volume up", call("volume", "action" to "up"))
        check("turn it down", call("volume", "action" to "down"))
        check("set volume to 30", call("volume", "action" to "set", "percent" to "30"))
        check("mute the music", call("volume", "action" to "mute"))
    }

    @Test fun media() {
        check("play", call("media", "action" to "play"))
        check("pause the music", call("media", "action" to "pause"))
        check("skip this song", call("media", "action" to "next"))
        check("next track", call("media", "action" to "next"))
        check("previous song", call("media", "action" to "previous"))
    }

    @Test fun alarmsAndTimers() {
        check("set an alarm for 7:30 am", call("set_alarm", "hour" to "7", "minute" to "30"))
        check("wake me up at 6", call("set_alarm", "hour" to "6", "minute" to "0", "ambiguous" to "true"))
        check("alarm for 18:45", call("set_alarm", "hour" to "18", "minute" to "45"))
        check("set alarm for seven thirty pm", call("set_alarm", "hour" to "19", "minute" to "30"))
        check("set a timer for 5 minutes", call("set_timer", "seconds" to "300"))
        check("timer 90 seconds", call("set_timer", "seconds" to "90"))
        check("start a ten minute timer", call("set_timer", "seconds" to "600"))
        check("set a timer for an hour and a half", call("set_timer", "seconds" to "5400"))
        check("timer for half an hour", call("set_timer", "seconds" to "1800"))
    }

    @Test fun callsAndTexts() {
        check("call Mom", call("call", "contact" to "Mom"))
        check("Call Jo Smith.", call("call", "contact" to "Jo Smith"))
        check("dial 555 123 4567", call("call", "contact" to "555 123 4567"))
        check("give Sam a call", call("call", "contact" to "Sam"))
        check("text Sam saying I'm running late", call("send_sms", "contact" to "Sam", "message" to "I'm running late"))
        check("send a message to Mom that I'll be home soon", call("send_sms", "contact" to "Mom", "message" to "I'll be home soon"))
        check("text Alex: on my way", call("send_sms", "contact" to "Alex", "message" to "on my way"))
        check("text Sam I'm running late", call("send_sms", "text" to "Sam I'm running late"))
        check("tell Jamie dinner is ready", call("send_sms", "text" to "Jamie dinner is ready"))
    }

    @Test fun appsPlacesAndStatus() {
        check("open camera", call("open_app", "name" to "camera"))
        check("launch the Signal app", call("open_app", "name" to "Signal"))
        check("navigate to the nearest pharmacy", call("navigate", "destination" to "the nearest pharmacy"))
        check("take me to 10 Main Street", call("navigate", "destination" to "10 Main Street"))
        check("what's my battery level", call("battery_status"))
        check("am I charging", call("battery_status"))
        check("what time is it", call("date_time", "what" to "time"))
        check("what's the date today", call("date_time", "what" to "date"))
    }

    // --- Everyday wording ------------------------------------------------------------------

    @Test fun moreWaysToSwitch() {
        check("kill the wifi", call("wifi", "state" to "off"))
        check("shut off bluetooth", call("bluetooth", "state" to "off"))
        check("shut the wifi off", call("wifi", "state" to "off"))
        check("cut the data", call("mobile_data", "state" to "off"))
        check("turn off the internet", call("mobile_data", "state" to "off"))
        check("put the flashlight on", call("flashlight", "state" to "on"))
        check("flashlight", call("flashlight", "state" to "toggle"))
        check("lights off", call("flashlight", "state" to "off"))
        check("turn on my phone's flashlight", call("flashlight", "state" to "on"))
        check("I need some light", call("flashlight", "state" to "on"))
        check("um can you turn the torch on real quick", call("flashlight", "state" to "on"))
        check("get bluetooth back on", call("bluetooth", "state" to "on"))
        check("start do not disturb", call("do_not_disturb", "state" to "on"))
        check("don't disturb me", call("do_not_disturb", "state" to "on"))
        check("quiet mode on", call("do_not_disturb", "state" to "on"))
        check("put my phone in airplane mode", call("airplane_mode", "state" to "on"))
        check("take my phone off airplane mode", call("airplane_mode", "state" to "off"))
        check("enable flight mode", call("airplane_mode", "state" to "on"))
        check("switch off GPS", call("location", "state" to "off"))
        check("turn off rotation", call("auto_rotate", "state" to "off"))
        check("Turn on the Wi-Fi, please.", call("wifi", "state" to "on"))
    }

    @Test fun moreWaysForTheRinger() {
        check("put it on silent", call("ringer_mode", "mode" to "silent"))
        check("go silent", call("ringer_mode", "mode" to "silent"))
        check("turn off the ringer", call("ringer_mode", "mode" to "silent"))
        check("switch to vibrate", call("ringer_mode", "mode" to "vibrate"))
        check("vibrate only", call("ringer_mode", "mode" to "vibrate"))
        check("turn the ringer back on", call("ringer_mode", "mode" to "normal"))
        check("take my phone off silent", call("ringer_mode", "mode" to "normal"))
        check("normal mode", call("ringer_mode", "mode" to "normal"))
        check("make my phone ring again", call("ringer_mode", "mode" to "normal"))
    }

    @Test fun moreWaysForBrightness() {
        check("make the screen brighter", call("brightness", "level" to "up"))
        check("the screen is too dark", call("brightness", "level" to "up"))
        check("turn the brightness up a bit", call("brightness", "level" to "up"))
        check("it's too bright", call("brightness", "level" to "down"))
        check("make it darker", call("brightness", "level" to "down"))
        check("lower the brightness a little", call("brightness", "level" to "down"))
        check("full brightness", call("brightness", "level" to "max"))
        check("turn the brightness all the way down", call("brightness", "level" to "min"))
        check("brightness to fifty percent", call("brightness", "level" to "50"))
        check("set the volume to twenty five percent", call("volume", "action" to "set", "percent" to "25"))
        check("volume a hundred percent", call("volume", "action" to "set", "percent" to "100"))
        check("set the brightness to 50%", call("brightness", "level" to "50"))
    }

    @Test fun moreWaysForVolume() {
        check("make it louder", call("volume", "action" to "up"))
        check("I can't hear it", call("volume", "action" to "up"))
        check("turn the music up a bit", call("volume", "action" to "up"))
        check("crank it up", call("volume", "action" to "up"))
        check("that's too loud", call("volume", "action" to "down"))
        check("turn it down a notch", call("volume", "action" to "down"))
        check("max volume", call("volume", "action" to "set", "percent" to "100"))
        check("turn it all the way up", call("volume", "action" to "set", "percent" to "100"))
        check("half volume", call("volume", "action" to "set", "percent" to "50"))
        check("mute it", call("volume", "action" to "mute"))
        check("turn the sound off", call("volume", "action" to "mute"))
    }

    @Test fun moreWaysForMedia() {
        check("resume playing", call("media", "action" to "play"))
        check("put some music on", call("media", "action" to "play"))
        check("hit play", call("media", "action" to "play"))
        check("stop", call("media", "action" to "pause"))
        check("pause it", call("media", "action" to "pause"))
        check("turn off the music", call("media", "action" to "pause"))
        check("skip", call("media", "action" to "next"))
        check("skip to the next song", call("media", "action" to "next"))
        check("change the song", call("media", "action" to "next"))
        check("go back a song", call("media", "action" to "previous"))
        check("play that again", call("media", "action" to "previous"))
    }

    @Test fun moreWaysForAlarms() {
        check("wake me up at 7 o'clock", call("set_alarm", "hour" to "7", "minute" to "0", "ambiguous" to "true"))
        check("set an alarm for half past six in the morning", call("set_alarm", "hour" to "6", "minute" to "30"))
        check("alarm at quarter to eight", call("set_alarm", "hour" to "7", "minute" to "45", "ambiguous" to "true"))
        check("I need to get up at 5:45 tomorrow", call("set_alarm", "hour" to "5", "minute" to "45", "ambiguous" to "true"))
        check("get me up at 6 tomorrow morning", call("set_alarm", "hour" to "6", "minute" to "0"))
        check("set a 6:30 am alarm", call("set_alarm", "hour" to "6", "minute" to "30"))
        check("set my alarm for twenty past six pm", call("set_alarm", "hour" to "18", "minute" to "20"))
    }

    @Test fun moreWaysForTimers() {
        check("remind me in 10 minutes", call("set_timer", "seconds" to "600"))
        check("wake me up in 20 minutes", call("set_timer", "seconds" to "1200"))
        check("countdown 30 seconds", call("set_timer", "seconds" to "30"))
        check("count down from 2 minutes", call("set_timer", "seconds" to "120"))
        check("timer for 5", call("set_timer", "seconds" to "300"))
        check("give me a 3 minute timer", call("set_timer", "seconds" to "180"))
        check("set a timer for a couple of minutes", call("set_timer", "seconds" to "120"))
        check("set a timer for 1 and a half hours", call("set_timer", "seconds" to "5400"))
        check("time 45 seconds", call("set_timer", "seconds" to "45"))
        check("Uh, set a timer for, like, five minutes", call("set_timer", "seconds" to "300"))
    }

    @Test fun moreWaysToCall() {
        check("call my mom", call("call", "contact" to "mom"))
        check("call up Sam", call("call", "contact" to "Sam"))
        check("call Sam back", call("call", "contact" to "Sam"))
        check("call back Sam", call("call", "contact" to "Sam"))
        check("call Jo's cell", call("call", "contact" to "Jo"))
        check("call Jo on her mobile", call("call", "contact" to "Jo"))
        check("give Dad a ring", call("call", "contact" to "Dad"))
        check("get Alex on the phone", call("call", "contact" to "Alex"))
        check("I want to talk to Grandma", call("call", "contact" to "Grandma"))
        check("let me call Mom", call("call", "contact" to "Mom"))
    }

    @Test fun moreWaysToText() {
        check("send Sam a text saying I'm here", call("send_sms", "contact" to "Sam", "message" to "I'm here"))
        check("shoot Mom a message: running late", call("send_sms", "contact" to "Mom", "message" to "running late"))
        check("let Jamie know I'll be 10 minutes late", call("send_sms", "contact" to "Jamie", "message" to "I'll be 10 minutes late"))
        check("tell Sam that dinner's ready", call("send_sms", "contact" to "Sam", "message" to "dinner's ready"))
        check("text my sister saying call me", call("send_sms", "contact" to "sister", "message" to "call me"))
        check("message Alex to say thanks", call("send_sms", "contact" to "Alex", "message" to "thanks"))
        check("text Sam saying I'm leaving now", call("send_sms", "contact" to "Sam", "message" to "I'm leaving now"))
        check("reply to Jo saying sounds good", call("reply_message", "contact" to "Jo", "message" to "sounds good"))
        check("send Dad a text", call("send_sms", "contact" to "Dad", "message" to ""))
        check("text my mom I'll call you back", call("send_sms", "text" to "mom I'll call you back"))
    }

    @Test fun moreWaysForAppsPlacesAndStatus() {
        check("pull up the calculator", call("open_app", "name" to "calculator"))
        check("take me to the camera app", call("open_app", "name" to "camera"))
        check("go to the settings app", call("open_settings", "page" to "settings"))
        check("take me home", call("navigate", "destination" to "home"))
        check("where's the nearest gas station", call("navigate", "destination" to "the nearest gas station"))
        check("coffee shops near me", call("navigate", "destination" to "coffee shops near me"))
        check("find a pharmacy nearby", call("navigate", "destination" to "a pharmacy near me"))
        check("how's my battery", call("battery_status"))
        check("how much juice do I have left", call("battery_status"))
        check("do I need to charge my phone", call("battery_status"))
        check("got the time", call("date_time", "what" to "time"))
        check("do you know what time it is", call("date_time", "what" to "time"))
        check("what's today's date", call("date_time", "what" to "date"))
        check("what day of the week is it", call("date_time", "what" to "date"))
    }

    @Test fun askingWhetherSomethingIsOn() {
        val st = { setting: String -> call("status", "setting" to setting) }
        check("is wifi on?", st("wifi"))
        check("Is the Wi-Fi off", st("wifi"))
        check("am I connected to wifi", st("wifi"))
        check("is bluetooth turned on", st("bluetooth"))
        check("do I have mobile data on", st("mobile_data"))
        check("is my location on", st("location"))
        check("check airplane mode", st("airplane_mode"))
        check("is the hotspot on", st("hotspot"))
        check("is the flashlight still on", st("flashlight"))
        check("is the light on", st("flashlight"))
        check("is dark mode on", st("dark_mode"))
        check("is do not disturb on", st("do_not_disturb"))
        check("am I on DND", st("do_not_disturb"))
        check("is auto-rotate on", st("auto_rotate"))
        check("nfc status", st("nfc"))
        check("am I on silent", st("ringer_mode"))
        check("is my phone on vibrate", st("ringer_mode"))
        check("will my phone ring", st("ringer_mode"))
        check("what's my brightness at", st("brightness"))
        check("how bright is the screen", st("brightness"))
        check("what's the volume at", st("volume"))
        check("how loud is it", st("volume"))
        check("is the music muted", st("volume"))
        check("volume", st("volume"))
        check("what's on", st("all"))
        check("what settings are on", st("all"))
        check("status", st("all"))
        check("give me a status update", st("all"))
        // Changing a setting is still a change, not a question.
        check("wifi on", call("wifi", "state" to "on"))
        check("turn on bluetooth", call("bluetooth", "state" to "on"))
        check("brightness up", call("brightness", "level" to "up"))
    }

    @Test fun webSearch() {
        check("search for pizza dough recipes", call("web_search", "query" to "pizza dough recipes"))
        check("look up who won the World Series", call("web_search", "query" to "who won the World Series"))
        check("search the web for GrapheneOS release notes", call("web_search", "query" to "GrapheneOS release notes"))
        check("google best hiking boots", call("web_search", "query" to "best hiking boots"))
        check("find out the price of a Pixel 10 online", call("web_search", "query" to "the price of a Pixel 10"))
        check("find a pharmacy nearby", call("navigate", "destination" to "a pharmacy near me"))
        check("search my chats", null)
    }

    @Test fun quickSettingTiles() {
        fun tile(name: String, state: String) = call("quick_setting", "name" to name, "state" to state)
        check("turn on battery saver", tile("Battery Saver", "on"))
        check("power saving mode off", tile("Battery Saver", "off"))
        check("enable night light", tile("Night Light", "on"))
        check("toggle extra dim", tile("Extra dim", "toggle"))
        check("turn off data saver", tile("Data Saver", "off"))
        check("start screen recording", tile("Screen record", "on"))
        check("cast my screen", tile("Screen cast", "on"))
        check("turn on the caffeine tile", tile("caffeine", "on"))
        check("tap the sync tile", tile("sync", "toggle"))
        check("turn off private dns in quick settings", tile("private dns", "off"))
        // Switches and other commands keep their own tools.
        check("turn off mobile data", call("mobile_data", "state" to "off"))
        check("turn on the light", call("flashlight", "state" to "on"))
        check("turn on dark mode", call("dark_mode", "state" to "on"))
    }

    @Test fun searchItAgain() {
        check("search it", call("web_search", "query" to "it"))
        check("yes, search it", call("web_search", "query" to "it"))
        check("look it up", call("web_search", "query" to "it"))
        check("yeah look that up for me", call("web_search", "query" to "it"))
        check("go ahead and search", call("web_search", "query" to "it"))
    }

    @Test fun playMusic() {
        check("play Radiohead", call("play_music", "query" to "Radiohead", "kind" to "any"))
        check("play Karma Police by Radiohead", call("play_music", "query" to "Karma Police", "kind" to "song", "artist" to "Radiohead"))
        check("play the album OK Computer", call("play_music", "query" to "OK Computer", "kind" to "album"))
        check("play my running playlist", call("play_music", "query" to "running", "kind" to "playlist"))
        check("play songs by Taylor Swift on Spotify", call("play_music", "query" to "Taylor Swift", "kind" to "artist", "app" to "Spotify"))
        check("play some jazz music", call("play_music", "query" to "jazz", "kind" to "genre"))
        check("listen to Bon Iver", call("play_music", "query" to "Bon Iver", "kind" to "any"))
        check("play music", call("media", "action" to "play"))
        check("play the next song", call("media", "action" to "next"))
        check("play it again", call("media", "action" to "previous"))
    }

    @Test fun clockAndReminderManagement() {
        check("when is my next alarm", call("alarms", "action" to "next"))
        check("what alarms do I have", call("alarms", "action" to "next"))
        check("show my alarms", call("alarms", "action" to "show"))
        check("cancel my 7am alarm", call("alarms", "action" to "cancel", "hour" to "7", "minute" to "0"))
        check("turn off my alarm", call("alarms", "action" to "cancel"))
        check("how much time is left on my timer", call("timers", "action" to "check"))
        check("cancel the timer", call("timers", "action" to "cancel"))
        check("what reminders do I have", call("reminders", "action" to "list"))
        check("cancel the reminder to call Mom", call("reminders", "action" to "cancel", "which" to "call Mom"))
        check("delete all my reminders", call("reminders", "action" to "cancel", "which" to "all"))
    }

    @Test fun callsAndMemory() {
        check("who called", call("call_log", "filter" to "missed"))
        check("any missed calls", call("call_log", "filter" to "missed"))
        check("show my recent calls", call("call_log", "filter" to "recent"))
        check("call them back", call("call_back"))
        check("return the last call", call("call_back"))
        check("remember that my wife's name is Sam", call("remember", "fact" to "My wife's name is Sam"))
        check("remember my gym locker is 214", call("remember", "fact" to "My gym locker is 214"))
        check("what do you remember about me", call("recall"))
        check("forget my gym locker", call("forget", "what" to "my gym locker"))
        check("forget everything", call("forget", "what" to "all"))
    }

    @Test fun reminders() {
        check("remind me to call Mom at 6", call("set_reminder", "text" to "call Mom", "when" to "at 6"))
        check("remind me to take out the trash tomorrow at 8", call("set_reminder", "text" to "take out the trash", "when" to "tomorrow at 8"))
        check("remind me in 20 minutes to check the oven", call("set_reminder", "text" to "check the oven", "when" to "in 20 minutes"))
        check("remind me tomorrow to go to the store", call("set_reminder", "text" to "go to the store", "when" to "tomorrow"))
        check("set a reminder for friday at 3 to pay rent", call("set_reminder", "text" to "pay rent", "when" to "friday at 3"))
        check("remind me in 5 minutes", call("set_timer", "seconds" to "300"))
    }

    @Test fun calendar() {
        check("what's on my calendar today", call("calendar_events", "day" to "today"))
        check("what do I have tomorrow", call("calendar_events", "day" to "tomorrow"))
        check("what's on friday", call("calendar_events", "day" to "friday"))
        check("check my schedule for this week", call("calendar_events", "day" to "week"))
        check("am I free next monday", call("calendar_events", "day" to "next monday"))
        check("my agenda", call("calendar_events", "day" to "today"))
        check("add dentist to my calendar friday at 3", call("add_event", "title" to "dentist", "when" to "friday at 3"))
        check("schedule lunch with Sam tomorrow at noon", call("add_event", "title" to "lunch with Sam", "when" to "tomorrow at noon"))
        check("create an event called Book club on Thursday at 7", call("add_event", "title" to "Book club", "when" to "on Thursday at 7"))
        check("what's on", call("status", "setting" to "all"))
    }

    @Test fun notifications() {
        check("read my notifications", call("read_notifications"))
        check("any new messages", call("read_notifications"))
        check("read my messages from Sam", call("read_notifications", "from" to "Sam"))
        check("what did Sam say", call("read_notifications", "from" to "Sam"))
        check("do I have any texts", call("read_notifications"))
        check("reply to Sam saying On my way!", call("reply_message", "contact" to "Sam", "message" to "On my way!"))
        check("reply saying sounds good", call("reply_message", "message" to "sounds good"))
        check("reply to her that I'll be there", call("reply_message", "message" to "I'll be there"))
    }

    @Test fun phoneActions() {
        fun action(a: String) = call("phone_action", "action" to a)
        check("take a screenshot", action("screenshot"))
        check("screenshot", action("screenshot"))
        check("lock the phone", action("lock"))
        check("go to the home screen", action("home"))
        check("press back", action("back"))
        check("show recent apps", action("recents"))
        check("open the notification shade", action("notifications"))
        check("open quick settings", action("quick_settings"))
        check("restart my phone", action("power_menu"))
        check("split screen", action("split_screen"))
        check("go back", call("media", "action" to "previous"))
    }

    @Test fun weather() {
        check("what's the weather", call("weather", "day" to "today"))
        check("what's the weather like tomorrow", call("weather", "day" to "tomorrow"))
        check("weather in Paris", call("weather", "place" to "Paris", "day" to "today"))
        check("what's the forecast for Boston this week", call("weather", "place" to "Boston", "day" to "week"))
        check("is it going to rain tomorrow", call("weather", "day" to "tomorrow"))
        check("do I need an umbrella", call("weather", "day" to "today"))
        check("how cold is it outside", call("weather", "day" to "today"))
        check("weather on friday", call("weather", "day" to "friday"))
    }

    @Test fun settingsPages() {
        check("open battery settings", call("open_settings", "page" to "battery"))
        check("take me to bluetooth settings", call("open_settings", "page" to "bluetooth"))
        check("wifi settings", call("open_settings", "page" to "wifi"))
        check("open settings", call("open_settings", "page" to "settings"))
        check("app info for Signal", call("open_settings", "app" to "Signal"))
        check("open developer options", call("open_settings", "page" to "developer"))
    }

    @Test fun cameraContactsEmailNotes() {
        check("take a selfie", call("camera", "mode" to "selfie"))
        check("take a picture", call("camera", "mode" to "photo"))
        check("record a video", call("camera", "mode" to "video"))
        check("what's Sam's number", call("contact_info", "contact" to "Sam", "field" to "phone"))
        check("look up mom's email", call("contact_info", "contact" to "mom", "field" to "email"))
        check("when is Alex's birthday", call("contact_info", "contact" to "Alex", "field" to "birthday"))
        check("email Sam about Dinner saying See you at 7", call("send_email", "contact" to "Sam", "subject" to "Dinner", "message" to "See you at 7"))
        check("email jo@example.com", call("send_email", "contact" to "jo@example.com"))
        check("add milk to my shopping list", call("add_note", "text" to "Shopping list: milk"))
        check("take a note that the WiFi password is Hunter2", call("add_note", "text" to "the WiFi password is Hunter2"))
        check("note to self: buy stamps", call("add_note", "text" to "buy stamps"))
    }

    @Test fun severalCommandsAtOnce() {
        assertEquals(
            listOf(call("wifi", "state" to "off"), call("bluetooth", "state" to "off")),
            CommandParser.parseAll("turn off wifi and bluetooth"),
        )
        assertEquals(
            listOf(call("flashlight", "state" to "on"), call("brightness", "level" to "max")),
            CommandParser.parseAll("flashlight on, then full brightness"),
        )
        assertEquals(
            listOf(call("set_alarm", "hour" to "7", "minute" to "0"), call("set_timer", "seconds" to "600")),
            CommandParser.parseAll("set an alarm for 7 am and a timer for 10 minutes"),
        )
        // One command that contains "and" stays whole.
        assertEquals(
            listOf(call("send_sms", "contact" to "Sam", "message" to "milk and eggs")),
            CommandParser.parseAll("text Sam saying milk and eggs"),
        )
        assertEquals(
            listOf(call("set_timer", "seconds" to "5400")),
            CommandParser.parseAll("timer for an hour and a half"),
        )
        // Nothing runs if any part isn't understood.
        assertEquals(emptyList<ToolCall>(), CommandParser.parseAll("turn off wifi and tell me a joke"))
    }

    @Test fun leavesOpenQuestionsForTheModel() {
        check("tell me a joke", null)
        check("who won the game last night", null)
        check("call me later", null)
        check("call it a day", null)
        check("", null)
    }

    @Test fun everyCallNamesARealTool() {
        val phrases = listOf("flashlight on", "silence my phone", "brightness 40%", "volume up", "play",
            "set a timer for 5 minutes", "set an alarm for 7 am", "call Mom", "text Sam: hi", "open camera",
            "navigate to work", "battery", "what time is it", "wifi off", "hotspot on", "is wifi on")
        for (p in phrases) {
            val name = CommandParser.parse(p)?.name
            assertEquals(p, true, name != null && ToolSchemas.find(name) != null)
        }
    }

    @Test fun followUpWords() {
        assertEquals(true, CommandParser.isFollowUp("Continue."))
        assertEquals(true, CommandParser.isFollowUp("go on please"))
        assertEquals(true, CommandParser.isFollowUp("next"))
        assertEquals(false, CommandParser.isFollowUp("next song"))
        assertEquals(false, CommandParser.isFollowUp("flashlight on"))
    }

    @Test fun normalizeStripsFiller() {
        assertEquals("turn on wifi", CommandParser.normalize("Hey Shuttle, can you turn on Wi Fi for me please?"))
        assertNull(CommandParser.parse("   "))
    }

    @Test
    fun lightModeIsDarkModeOff() {
        check("turn on light mode", call("dark_mode", "state" to "off"))
        check("turn off light theme", call("dark_mode", "state" to "on"))
        check("switch to light mode", call("dark_mode", "state" to "off"))
        check("switch to dark mode", call("dark_mode", "state" to "on"))
    }

    // Wordings from the model test (eval/cases.tsv) that the model answered with advice.
    @Test fun situationsMeanSettings() {
        check("I'm about to board my flight", call("airplane_mode", "state" to "on"))
        check("landed, get me back online", call("airplane_mode", "state" to "off"))
        check("I need to see under the couch", call("flashlight", "state" to "on"))
        check("stop the phone from spinning the screen around", call("auto_rotate", "state" to "off"))
        check("don't let anyone disturb me for a while", call("do_not_disturb", "state" to "on"))
        check("let notifications through again", call("do_not_disturb", "state" to "off"))
        check("share my internet with my laptop", call("hotspot", "state" to "on"))
        check("I don't want apps knowing where I am", call("location", "state" to "off"))
        check("connect to wifi please", call("wifi", "state" to "on"))
        check("get off the wifi, it's terrible", call("wifi", "state" to "off"))
        check("save my data, stop using cellular", call("mobile_data", "state" to "off"))
        check("pair my headphones", call("bluetooth", "state" to "on"))
        check("let the phone pick the brightness by itself", call("auto_brightness", "state" to "on"))
        check("I'm in a library, silence everything", call("ringer_mode", "mode" to "silent"))
        check("make the screen go dark themed", call("dark_mode", "state" to "on"))
        check("switch the phone over to the light look", call("dark_mode", "state" to "off"))
        check("brightness all the way up", call("brightness", "level" to "max"))
        check("make the screen half as bright", call("brightness", "level" to "50"))
        check("pause whatever's playing", call("media", "action" to "pause"))
        check("go back to the previous track", call("media", "action" to "previous"))
    }

    @Test fun rewordedRequests() {
        check("is my wifi actually on right now", call("status", "setting" to "wifi"))
        check("is the ringer silenced", call("status", "setting" to "ringer_mode"))
        check("what's switched on at the moment", call("status", "setting" to "all"))
        check("time my eggs for 7 minutes", call("set_timer", "seconds" to "420"))
        check("start a 3 minute countdown for the tea", call("set_timer", "seconds" to "180", "label" to "tea"))
        check("do I have anything today", call("calendar_events", "day" to "today"))
        check("set an alarm at 5 pm labeled pick up kids", call("set_alarm", "hour" to "17", "minute" to "0", "label" to "pick up kids"))
        check("open settings for whatsapp", call("open_settings", "app" to "whatsapp"))
        assertEquals("tomorrow", CommandParser.parse("don't let me forget to call the dentist tomorrow")?.args?.get("when"))
        assertEquals("send_email", CommandParser.parse("email my boss that I'm sick today")?.name)
        assertEquals("boss", CommandParser.parse("email my boss that I'm sick today")?.args?.get("contact"))
        assertEquals("play_music", CommandParser.parse("put on Taylor Swift")?.name)
    }

    @Test fun remarksBeforeARequest() {
        assertEquals(listOf(call("dark_mode", "state" to "on")), CommandParser.parseAll("it's way too bright in here, can you make the screen go dark themed"))
        assertEquals(listOf(call("do_not_disturb", "state" to "off")), CommandParser.parseAll("I'm done with my meeting, let notifications through again"))
    }

    @Test fun situationRulesDontOverreach() {
        assertEquals("airplane_mode", CommandParser.parse("put on airplane mode")?.name)
        check("what's the capital of australia", null)
        check("I'm in the mood for pizza", null)
        check("share a photo", null)
    }

    @Test fun looseRemindersAndTimers() {
        assertEquals("set_reminder", CommandParser.parse("ping me about the dentist tomorrow")?.name)
        assertEquals("set_reminder", CommandParser.parse("give me a heads up to stretch at 3")?.name)
        val rent = CommandParser.parse("add renew passport to my reminders for the 15th")
        assertEquals("set_reminder", rent?.name)
        assertEquals("on the 15th", rent?.args?.get("when"))
        check("let me know in 10 minutes", call("set_timer", "seconds" to "600"))
        val leave = CommandParser.parseAll("I have to call mom at 6, remind me")
        assertEquals("set_reminder", leave.single().name)
        assertEquals("call mom", leave.single().args["text"])
        check("set a timer, 4 minutes, for the eggs", call("set_timer", "seconds" to "240", "label" to "eggs"))
        assertEquals("set_timer", CommandParser.parseAll("set a timer, 4 minutes, for the eggs").single().name)
        assertEquals("alarms", CommandParser.parse("what's my next alarm")?.name)
    }

    @Test fun checkingTimersAndAlarms() {
        for (t in listOf(
            "how much longer on the timer", "how long has my egg timer got left", "has my egg timer got long left", "is the timer nearly done",
            "how many minutes left on my timer", "when does the pasta timer go off", "how much time is left on the timer", "how long until the timer goes off",
        )) check(t, call("timers", "action" to "check"))
        check("cancel tomorrow's alarm", call("alarms", "action" to "cancel", "day" to "tomorrow"))
        check("turn off my alarm for tomorrow", call("alarms", "action" to "cancel", "day" to "tomorrow"))
        check("cancel my alarm", call("alarms", "action" to "cancel"))
        assertEquals("7", CommandParser.parse("cancel my 7 am alarm")?.args?.get("hour"))
        check("what's a good egg timer", null)
        check("how long is a basketball game", null)
    }

    @Test fun gettingUpAndGoingOff() {
        check("I have to be up by half past five", call("set_alarm", "hour" to "5", "minute" to "30", "ambiguous" to "true"))
        check("don't let me sleep past 8 am", call("set_alarm", "hour" to "8", "minute" to "0"))
        check("set something to go off in 45 minutes", call("set_timer", "seconds" to "2700"))
        check("buzz me in ten minutes", call("set_timer", "seconds" to "600"))
        check("I want to get up by climbing", null)
        assertEquals("set_reminder", CommandParser.parse("make sure I remember the dentist on thursday")?.name)
        assertEquals("the dentist", CommandParser.parse("make sure I remember the dentist on thursday")?.args?.get("text"))
        check("make sure I remember this", null)
    }

    @Test fun messagesCalendarAndMusicInOtherWords() {
        check("did anyone text me", call("read_notifications"))
        check("has anybody messaged me today", call("read_notifications"))
        check("is there anything in my diary for friday", call("calendar_events", "day" to "friday"))
        for (t in listOf("throw on some lofi beats", "put some lofi beats on")) {
            assertEquals(t, "play_music", CommandParser.parse(t)?.name)
            assertEquals(t, "lofi beats", CommandParser.parse(t)?.args?.get("query"))
        }
        check("put on airplane mode", call("airplane_mode", "state" to "on"))
        assertTrue(CommandParser.parse("put some lights on")?.name != "play_music")
        check("throw on a jacket", null)
    }

    @Test fun offThePlaneIsAirplaneModeOff() {
        for (t in listOf("I'm off the plane now", "we're off the plane", "just got off my flight", "our plane has landed", "we landed"))
            check(t, call("airplane_mode", "state" to "off"))
        check("I had the worst flight of my life yesterday", null)
        check("who got off the plane first", null)
        check("I'm about to board my flight", call("airplane_mode", "state" to "on"))
    }

    @Test fun tomorrowsAlarm() {
        val night = java.time.LocalDateTime.of(2026, 6, 15, 22, 0)
        assertTrue(Quantities.isTomorrows(night.withHour(7).plusDays(1), night))
        assertTrue(!Quantities.isTomorrows(night.withHour(23), night))
        assertTrue(Quantities.isTomorrows(night.withHour(7), night.withHour(1)))
        assertTrue(!Quantities.isTomorrows(night.withHour(23), night.withHour(14)))
        assertTrue(!Quantities.isTomorrows(night.plusDays(2), night))
    }

    @Test
    fun cancellingOneAlarmOrReminder() {
        assertEquals("tomorrow", CommandParser.parse("kill the alarm I've got in the morning")?.args?.get("day"))
        assertEquals("dentist", CommandParser.parse("delete the dentist reminder")?.args?.get("which"))
        assertEquals("dentist", CommandParser.parse("scrap the reminder about the dentist")?.args?.get("which"))
        assertEquals("next", CommandParser.parse("delete the last reminder")?.args?.get("which"))
    }

    @Test
    fun doNotDisturbForAWhile() {
        val calls = CommandParser.parseAll("do not disturb for an hour")
        assertEquals(listOf("do_not_disturb", "set_reminder"), calls.map { it.name })
        assertEquals("in an hour", calls[1].args["when"])
        assertEquals("at 3", CommandParser.parseAll("dnd until 3")[1].args["when"])
    }

    @Test
    fun aRemarkBeforeOrAfterTheRequest() {
        assertEquals("set_timer", CommandParser.parseAll("I had a double espresso, set a timer for 20 minutes").single().name)
        assertEquals("set_timer", CommandParser.parseAll("set a timer for 5 minutes, the kids ate already").single().name)
        assertEquals("airplane_mode", CommandParser.parseAll("I'm tired please turn airplane mode on").single().name)
        assertTrue(CommandParser.parseAll("I think we should call mom").isEmpty())
    }

    @Test
    fun repeatingReminders() {
        fun repeat(said: String) = CommandParser.parse(said)?.args?.get("repeat")?.let(Repeat::decode)
        assertEquals(240L, repeat("remind me every 4 hours to take my meds")?.everyMinutes)
        val night = CommandParser.parse("remind me every 2 hours to stand up even at night")!!
        assertEquals("stand up", night.args["text"])
        assertEquals(true, Repeat.decode(night.args.getValue("repeat"))?.allNight)
        assertEquals(2, repeat("remind me to take two pills a day")?.times?.size)
        assertEquals(8, repeat("remind me to drink 8 glasses of water a day")?.times?.size)
        assertEquals("on friday", CommandParser.parse("remind me to call mom on friday")?.args?.get("when"))
    }

    @Test
    fun sunriseAndSunset() {
        assertEquals(ToolCall("weather", mapOf("day" to "today", "what" to "sun")), CommandParser.parse("when is sunset"))
        assertEquals(ToolCall("weather", mapOf("day" to "tomorrow", "what" to "sun")), CommandParser.parse("what time is sunrise tomorrow"))
        assertEquals(ToolCall("weather", mapOf("place" to "paris", "day" to "today", "what" to "sun")), CommandParser.parse("when does the sun set in paris"))
        assertEquals(ToolCall("weather", mapOf("day" to "today", "what" to "sun")), CommandParser.parse("when does it get dark"))
    }
}
