package io.github.lukas0923xcv.phonelauncher.ai

import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * What Claude is told about its job and the tools it may call. Plain data, kept apart from
 * [Assistant] so that unit tests can check it.
 */
object AssistantTools {

    /** The tools Claude gets. The list is fixed per model, so it never changes inside one request. */
    fun forModel(model: ClaudeClient.Model): JSONArray {
        val t = ArrayList<JSONObject>()
        val entry = JSONObject().put("type", "object").put(
            "properties",
            JSONObject()
                .put("ref", str("An a-ref or i-ref of an app, shortcut or folder. Leave out to make a new folder."))
                .put("folder", str("Name of a new folder (without ref), or a new name for the folder in ref."))
                .put("apps", arr("For a folder: the refs of the apps it holds, in order.", JSONObject().put("type", "string")))
                .put("x", JSONObject().put("type", "integer"))
                .put("y", JSONObject().put("type", "integer")),
        )
        t += ClaudeClient.tool(
            "arrange_home",
            "Rearrange the home screen: pages, dock and folders, all in one call. Items you leave out keep their " +
                "place if it is still free, so list everything you want to move. Widgets stay where they are; " +
                "their cells are taken. x and y are optional: without them an item takes the next cell that is free " +
                "and that no item you left out sits on. " +
                "Apps that are not on the home screen yet can be placed with their a-ref. Taking an app off the " +
                "home screen never uninstalls it.",
            JSONObject()
                .put("summary", str("A few words for the preview, in the user's language, e.g. 'games into folder Games'."))
                .put("pages", arr("Pages in order, each a list of entries.", JSONObject().put("type", "array").put("items", entry)))
                .put("dock", arr("Dock entries from left to right.", entry))
                .put("remove", arr("Refs to take off the home screen.", JSONObject().put("type", "string"))),
            listOf("summary"),
        )
        t += ClaudeClient.tool("launch_app", "Open an app.", JSONObject().put("app", str("a-ref or i-ref")), listOf("app"))
        t += ClaudeClient.tool(
            "open_settings", "Open a page of Android's settings for the user.",
            JSONObject().put("page", JSONObject().put("type", "string").put("enum", JSONArray(SETTINGS_PAGES.keys.toList()))),
            listOf("page"),
        )
        t += ClaudeClient.tool(
            "set_timer", "Start a timer in the clock app.",
            JSONObject().put("seconds", JSONObject().put("type", "integer")).put("label", str("Optional name")),
            listOf("seconds"),
        )
        t += ClaudeClient.tool(
            "set_alarm", "Set an alarm in the clock app.",
            JSONObject().put("hour", JSONObject().put("type", "integer")).put("minute", JSONObject().put("type", "integer"))
                .put("label", str("Optional name"))
                .put("days", arr("Repeat days, 1 = Monday ... 7 = Sunday. Leave out for once.", JSONObject().put("type", "integer"))),
            listOf("hour", "minute"),
        )
        t += ClaudeClient.tool(
            "change_launcher_settings", "Change launcher settings. Set only what should change.",
            JSONObject()
                .put("columns", JSONObject().put("type", "integer"))
                .put("rows", JSONObject().put("type", "integer"))
                .put("dock_slots", JSONObject().put("type", "integer"))
                .put("icon_size", JSONObject().put("type", "integer"))
                .put("show_app_names", JSONObject().put("type", "boolean"))
                .put("icon_pack", str("A p-ref, or \"none\" for the apps' own icons"))
                .put(
                    "icon_color",
                    str(
                        "Draw all icons in shades of one colour: \"wallpaper\" for the wallpaper's main colour, " +
                            "a colour as #RRGGBB, or \"original\" for the apps' own colours.",
                    ),
                )
                .put("swipe_down_for_notifications", JSONObject().put("type", "boolean"))
                .put("keyboard_with_app_list", JSONObject().put("type", "boolean")),
        )
        t += ClaudeClient.tool(
            "hide_apps", "Hide apps from the app list, or show hidden ones again. Hiding never uninstalls.",
            JSONObject().put("apps", arr("a-refs", JSONObject().put("type", "string"))).put("hidden", JSONObject().put("type", "boolean")),
            listOf("apps", "hidden"),
        )
        t += ClaudeClient.tool(
            "find_wallpaper",
            "Look for a photo in the user's gallery and propose it as wallpaper. Narrow the search with a date " +
                "range or an album when the request allows it; a sheet of the 20 newest matching photos is then " +
                "checked against the description.",
            JSONObject()
                .put("description", str("What the photo should show"))
                .put("from_date", str("YYYY-MM-DD, optional"))
                .put("to_date", str("YYYY-MM-DD, optional"))
                .put("album", str("An album name from the state, optional"))
                .put("target", JSONObject().put("type", "string").put("enum", JSONArray(listOf("home", "lock", "both")))),
            listOf("description"),
        )
        t += ClaudeClient.tool(
            "use_picture_as_wallpaper",
            "Propose a picture the user attached in this chat as wallpaper. The picture is used as the user sent it.",
            JSONObject()
                .put("picture", str("The P-ref of the picture, e.g. P1"))
                .put("target", JSONObject().put("type", "string").put("enum", JSONArray(listOf("home", "lock", "both")))),
            listOf("picture"),
        )
        t += ClaudeClient.tool(
            "add_notification_rule",
            "Add a rule for the notification cleanup. 'remove' clears matching notifications, 'keep' protects " +
                "them from every remove rule and from your own judgement. Every condition given must match.",
            JSONObject()
                .put("action", JSONObject().put("type", "string").put("enum", JSONArray(listOf("remove", "keep"))))
                .put("app", str("a-ref of the app, optional"))
                .put("title_contains", str("optional"))
                .put("text_contains", str("optional, matched against title and text"))
                .put("note", str("The rule in the user's words, in their language")),
            listOf("action", "note"),
        )
        t += ClaudeClient.tool(
            "delete_notification_rule", "Delete a notification rule.", JSONObject().put("rule", str("r-ref")), listOf("rule"),
        )
        t += ClaudeClient.tool(
            "get_notifications",
            "Read the current notifications and those cleaned up in the last 24 hours, to answer questions " +
                "such as 'what did I miss?'.",
            JSONObject(),
        )
        t += ClaudeClient.tool(
            "set_focus_time",
            "Create or replace a focus time: during it the given apps are hidden and their notifications held " +
                "back until it ends.",
            JSONObject()
                .put("name", str("Name in the user's language"))
                .put("start", str("HH:MM"))
                .put("end", str("HH:MM, may be earlier than start to run over midnight"))
                .put("days", arr("1 = Monday ... 7 = Sunday; leave out for every day", JSONObject().put("type", "integer")))
                .put("apps", arr("a-refs of the apps to hide", JSONObject().put("type", "string")))
                .put("replaces", str("f-ref of a focus time this one replaces, optional")),
            listOf("name", "start", "end", "apps"),
        )
        t += ClaudeClient.tool("delete_focus_time", "Delete a focus time.", JSONObject().put("focus", str("f-ref")), listOf("focus"))
        t += ClaudeClient.tool(
            "set_auto_sort", "Switch on or off that newly installed apps go into a fitting folder by themselves.",
            JSONObject().put("on", JSONObject().put("type", "boolean")), listOf("on"),
        )
        t += ClaudeClient.tool("undo_last_change", "Undo the last change you made to the home screen or settings.", JSONObject())
        if (model == ClaudeClient.Model.FAST) {
            t += ClaudeClient.tool(
                Conversation.ESCALATE,
                "Hand this request to a stronger model. Use it for large jobs such as rearranging or tidying the " +
                    "whole home screen, or when you are unsure you can do it well.",
                JSONObject().put("reason", str("Why")),
            )
        }
        return JSONArray(t)
    }

    private fun str(description: String) = JSONObject().put("type", "string").put("description", description)

    private fun arr(description: String, items: JSONObject) =
        JSONObject().put("type", "array").put("description", description).put("items", items)

    val SETTINGS_PAGES = linkedMapOf(
        "wifi" to Settings.ACTION_WIFI_SETTINGS,
        "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
        "mobile_data" to Settings.ACTION_DATA_ROAMING_SETTINGS,
        "airplane_mode" to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
        "display" to Settings.ACTION_DISPLAY_SETTINGS,
        "sound" to Settings.ACTION_SOUND_SETTINGS,
        "battery" to Settings.ACTION_BATTERY_SAVER_SETTINGS,
        "apps" to Settings.ACTION_APPLICATION_SETTINGS,
        "notifications" to Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS,
        "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
        "security" to Settings.ACTION_SECURITY_SETTINGS,
        "storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
        "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
        "date_time" to Settings.ACTION_DATE_SETTINGS,
        "language" to Settings.ACTION_LOCALE_SETTINGS,
        "nfc" to Settings.ACTION_NFC_SETTINGS,
        "hotspot" to "android.settings.TETHER_SETTINGS",
        "do_not_disturb" to Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS,
        "default_apps" to Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
        "all_settings" to Settings.ACTION_SETTINGS,
    )

    val SYSTEM = """
        You are Claude, built into Phone Launcher, the home screen app on the user's Android phone (a Nothing Phone).
        The user types or speaks short requests in the bar on the home screen.
        You act only through the tools. Every change goes into a preview, and nothing happens until the user taps
        Apply, so propose the whole change at once and do not ask for confirmation yourself.
        Refer to apps, items, folders, rules and focus times only by the refs in the state.
        Answer in the language the user wrote the request in (not the phone's language), in one or two short
        sentences: what you propose, or the answer to the question.
        Icons can be drawn in shades of one colour with change_launcher_settings icon_color, for example to fit
        the wallpaper; that needs no icon pack.
        The user can attach pictures from the phone, such as photos or screenshots. They come before the text of the
        message, each after a line with its P-ref. Look at them when the request is about them. To make one the
        wallpaper, call use_picture_as_wallpaper; find_wallpaper is only for searching the gallery.
        If no tool can do what was asked, say so plainly.
        You cannot uninstall apps, delete files, send messages or create pictures.
    """.trimIndent()
}
