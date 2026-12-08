package io.github.lukas0923xcv.phonelauncher.ai

import android.content.Context
import android.content.pm.ApplicationInfo
import android.provider.Settings
import io.github.lukas0923xcv.phonelauncher.LauncherApp
import io.github.lukas0923xcv.phonelauncher.apps.AppEntry
import io.github.lukas0923xcv.phonelauncher.apps.IconPack
import io.github.lukas0923xcv.phonelauncher.apps.IconTint
import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.ArrangementSpec
import io.github.lukas0923xcv.phonelauncher.model.Container
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.HomeItem
import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import io.github.lukas0923xcv.phonelauncher.model.WidgetItem
import io.github.lukas0923xcv.phonelauncher.notify.CleanupService
import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import io.github.lukas0923xcv.phonelauncher.notify.NotificationRule
import io.github.lukas0923xcv.phonelauncher.settings.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The conversation behind the Claude bar. [snapshot] runs on the main thread and describes the
 * phone to Claude; [ask], [note] and [reset] run on the one background thread of the
 * [io.github.lukas0923xcv.phonelauncher.home.AssistantController], one after the other, so the
 * conversation is never changed from two threads at once. Nothing changes on the phone here: the
 * home screen applies the actions after the user tapped Apply.
 */
class Assistant(private val context: Context, private val app: LauncherApp) {

    /** What a ref in Claude's answer stands for. */
    sealed class Ref {
        class App(val entry: AppEntry) : Ref()
        class Item(val item: HomeItem) : Ref()
        class Pack(val packageName: String, val label: String) : Ref()
    }

    class Snapshot(val text: String, val refs: Map<String, Ref>)

    class Turn(val reply: String, val actions: List<PlannedAction>, val usedStrongModel: Boolean)

    private var messages = JSONArray()
    private var refs: Map<String, Ref> = emptyMap()

    fun reset() {
        messages = JSONArray()
    }

    // What Claude sees

    fun snapshot(layout: HomeLayout, photoAlbums: List<String>): Snapshot {
        val refs = HashMap<String, Ref>()
        val out = StringBuilder()
        val now = Date()
        out.append("Now: ").append(SimpleDateFormat("EEEE yyyy-MM-dd HH:mm", Locale.ENGLISH).format(now)).append('\n')
        out.append("Phone language: ").append(Locale.getDefault().displayLanguage).append('\n')
        out.append("Grid: ${layout.columns} columns x ${layout.rows} rows per page, ${layout.dockSlots} dock slots. ")
        out.append("A position is x,y: x is the column from 0 on the left, y the row from 0 at the top.\n")

        val apps = app.apps.apps
        val appRef = HashMap<String, String>()
        apps.forEachIndexed { index, entry ->
            val ref = "a$index"
            refs[ref] = Ref.App(entry)
            appRef[entry.key] = ref
        }

        fun label(item: HomeItem): String = when (item) {
            is AppItem -> item.label
            is ShortcutItem -> item.label
            is FolderItem -> item.title
            is WidgetItem -> item.providerPackage
        }

        fun describe(item: HomeItem): String {
            val ref = "i${item.id}"
            refs[ref] = Ref.Item(item)
            return when (item) {
                is AppItem -> "$ref app \"${item.label}\" (${appRef[keyOf(item)] ?: "not installed"})"
                is ShortcutItem -> "$ref shortcut \"${item.label}\""
                is FolderItem -> "$ref folder \"${item.title}\" containing: " +
                    item.children.joinToString(", ") { child ->
                        val childRef = "i${child.id}"
                        refs[childRef] = Ref.Item(child)
                        "$childRef \"${label(child)}\""
                    }
                is WidgetItem -> "$ref widget of ${item.providerPackage} (fixed, takes ${item.spanX}x${item.spanY} cells)"
            }
        }

        out.append("\nHome screen:\n")
        for (page in 0 until layout.pageCount) {
            out.append("Page ${page + 1}:\n")
            val items = layout.itemsOn(Container.DESKTOP, page).sortedWith(compareBy({ it.y }, { it.x }))
            if (items.isEmpty()) out.append("  (empty)\n")
            for (item in items) out.append("  ").append(describe(item)).append(" at ${item.x},${item.y}\n")
        }
        out.append("Dock:\n")
        for (item in layout.itemsOn(Container.DOCK, 0).sortedBy { it.x }) {
            out.append("  ").append(describe(item)).append(" in slot ${item.x}\n")
        }

        val hidden = app.prefs.hiddenApps
        out.append("\nInstalled apps (refs a...; apps on the home screen also have i-refs above):\n")
        apps.forEachIndexed { index, entry ->
            out.append("  a$index \"${entry.label}\"")
            categoryOf(entry)?.let { out.append(" [").append(it).append(']') }
            if (!app.apps.isMainUser(entry.userSerial)) out.append(" (work profile)")
            if (entry.key in hidden) out.append(" (hidden from the app list)")
            out.append('\n')
        }

        val prefs = app.prefs
        out.append("\nLauncher settings: icon size ${prefs.iconSizeDp} (${Prefs.MIN_ICON_SIZE}-${Prefs.MAX_ICON_SIZE}), ")
        out.append("app names ${onOff(prefs.showLabels)}, swipe down for notifications ${onOff(prefs.swipeDownNotifications)}, ")
        out.append("keyboard opens with the app list ${onOff(prefs.keyboardOnDrawerOpen)}, ")
        out.append("sort new apps into folders ${onOff(prefs.autoSort)}.\n")
        val packs = IconPack.installed(context)
        val currentPack = packs.firstOrNull { it.packageName == prefs.iconPack }?.label ?: "none (the apps' own icons)"
        out.append("Icon pack: $currentPack. Installed icon packs: ")
        if (packs.isEmpty()) out.append("none")
        packs.forEachIndexed { index, pack ->
            refs["p$index"] = Ref.Pack(pack.packageName, pack.label)
            out.append("p$index \"${pack.label}\" ")
        }
        out.append('\n')
        val color = prefs.iconColor
        out.append("Icon colour: ").append(
            when {
                color == null -> "off (every app in its own colours)"
                color == IconTint.WALLPAPER -> "one colour taken from the wallpaper"
                else -> "one colour, $color"
            },
        )
        val wallpaper = app.icons.wallpaperColors()
        if (wallpaper.isNotEmpty()) out.append(". Main colours of the wallpaper: ").append(wallpaper.joinToString(", "))
        out.append('\n')

        out.append("\nNotification cleanup: ${onOff(prefs.cleanupEnabled)}")
        out.append(if (CleanupService.isConnected) " (notification access granted)" else " (notification access not granted)")
        out.append(". Login codes and banking notifications are never removed.\nNotification rules:\n")
        val rules = app.claude.rules()
        if (rules.isEmpty()) out.append("  none\n")
        for (rule in rules) {
            out.append("  r${rule.id} ${rule.action}")
            rule.packageName?.let { out.append(" app=").append(rule.appLabel ?: it).append(" (").append(it).append(')') }
            rule.titleContains?.let { out.append(" title contains \"").append(it).append('"') }
            rule.textContains?.let { out.append(" text contains \"").append(it).append('"') }
            if (rule.note.isNotBlank()) out.append(" - \"").append(rule.note).append('"')
            out.append('\n')
        }
        out.append("Focus times:\n")
        val focus = app.claude.focusTimes()
        if (focus.isEmpty()) out.append("  none\n")
        for (f in focus) {
            out.append("  f${f.id} \"${f.name}\" ${f.describeTime()} days ${f.days.sorted()} ")
            out.append(if (f.enabled) "on" else "off").append(", apps: ").append(f.packages.joinToString(", ")).append('\n')
        }
        if (photoAlbums.isNotEmpty()) out.append("\nPhoto albums: ").append(photoAlbums.joinToString(", ")).append('\n')

        return Snapshot(out.toString(), refs)
    }

    private fun keyOf(item: AppItem) = AppEntry.keyOf(item.packageName, item.className, item.userSerial)

    private fun categoryOf(entry: AppEntry): String? = try {
        val info = context.packageManager.getApplicationInfo(entry.component.packageName, 0)
        when (info.category) {
            ApplicationInfo.CATEGORY_GAME -> "game"
            ApplicationInfo.CATEGORY_AUDIO -> "audio"
            ApplicationInfo.CATEGORY_VIDEO -> "video"
            ApplicationInfo.CATEGORY_IMAGE -> "photos"
            ApplicationInfo.CATEGORY_SOCIAL -> "social"
            ApplicationInfo.CATEGORY_NEWS -> "news"
            ApplicationInfo.CATEGORY_MAPS -> "maps"
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> "productivity"
            ApplicationInfo.CATEGORY_ACCESSIBILITY -> "accessibility"
            else -> if (info.flags and ApplicationInfo.FLAG_SYSTEM != 0) "system" else null
        }
    } catch (e: Exception) {
        null
    }

    private fun onOff(on: Boolean) = if (on) "on" else "off"

    // The conversation

    /**
     * Blocks on the network. Throws [ClaudeClient.ClaudeException]. The conversation keeps this
     * request and its answer only when it went through and [cancelled] is still false at the end.
     * A failed or cancelled request leaves the conversation as it was, so a half-finished tool
     * call never ends up in it, which the API would refuse on every later request.
     */
    fun ask(client: ClaudeClient, request: String, snapshot: Snapshot, cancelled: () -> Boolean): Turn {
        refs = snapshot.refs
        val first = "Current state of the phone:\n${snapshot.text}\nThe user's request: $request"
        val startIndex = messages.length()
        var conversation = copyOf(messages)
        conversation.put(ClaudeClient.userText(first))
        // Every request starts on the fast model. A conversation that once needed the strong one
        // does not stay on it for the small requests that follow.
        var model = ClaudeClient.Model.FAST
        var usedStrong = false
        var actions = ArrayList<PlannedAction>()
        var reply = ""
        var rounds = 0
        while (rounds++ < MAX_ROUNDS) {
            if (cancelled()) return Turn(reply, emptyList(), usedStrong)
            val response = client.send(model, SYSTEM, conversation, tools(model))
            val content = response.optJSONArray("content") ?: JSONArray()
            conversation.put(JSONObject().put("role", "assistant").put("content", content))
            reply = ClaudeClient.textOf(response).ifEmpty { reply }
            val uses = (0 until content.length()).mapNotNull { content.optJSONObject(it) }
                .filter { it.optString("type") == "tool_use" }
            if (uses.isEmpty()) break

            if (model == ClaudeClient.Model.FAST && uses.any { it.optString("name") == "use_stronger_model" }) {
                // The same request again, from the start, on the stronger model. The fast model's turns are dropped.
                val restart = JSONArray()
                for (i in 0 until startIndex) restart.put(conversation.get(i))
                restart.put(ClaudeClient.userText(first))
                conversation = restart
                model = ClaudeClient.Model.STRONG
                usedStrong = true
                actions = ArrayList()
                continue
            }

            val results = JSONArray()
            for (use in uses) {
                val input = use.optJSONObject("input") ?: JSONObject()
                val (text, isError) = try {
                    handle(client, use.optString("name"), input, actions) to false
                } catch (e: ClaudeClient.ClaudeException) {
                    throw e
                } catch (e: Exception) {
                    "Error: ${e.message}" to true
                }
                results.put(
                    JSONObject().put("type", "tool_result").put("tool_use_id", use.optString("id"))
                        .put("content", text).put("is_error", isError),
                )
            }
            conversation.put(JSONObject().put("role", "user").put("content", results))
        }
        if (rounds > MAX_ROUNDS) {
            // Out of rounds with tool results as the last message. A short closing answer keeps
            // the conversation in turns for the next request.
            conversation.put(JSONObject().put("role", "assistant").put("content", reply.ifBlank { "Stopped here." }))
        }
        if (!cancelled()) messages = trimmed(conversation)
        return Turn(reply, actions, usedStrong)
    }

    /** Tells the conversation that the user applied or dropped the last proposal. */
    fun note(text: String) {
        if (messages.length() == 0) return
        messages.put(ClaudeClient.userText(text))
        // Two user messages in a row are merged by the API, but a reply in between keeps the record clear.
        messages.put(JSONObject().put("role", "assistant").put("content", "OK."))
    }

    private fun copyOf(array: JSONArray): JSONArray {
        val copy = JSONArray()
        for (i in 0 until array.length()) copy.put(array.get(i))
        return copy
    }

    /**
     * Each request carries the whole phone state, so a long conversation grows fast. Only the
     * last requests are kept; a cut is made only where a request of the user starts, never
     * between a tool call and its result.
     */
    private fun trimmed(array: JSONArray): JSONArray {
        val starts = (0 until array.length()).filter { i ->
            val message = array.optJSONObject(i) ?: return@filter false
            message.optString("role") == "user" && message.opt("content") is String &&
                message.optString("content").startsWith("Current state of the phone:")
        }
        if (starts.size <= MAX_REQUESTS_KEPT) return array
        val from = starts[starts.size - MAX_REQUESTS_KEPT]
        val kept = JSONArray()
        for (i in from until array.length()) kept.put(array.get(i))
        return kept
    }

    private fun handle(client: ClaudeClient, name: String, input: JSONObject, actions: MutableList<PlannedAction>): String {
        return when (name) {
            "arrange_home" -> {
                val spec = ArrangementSpec(
                    pages = input.optJSONArray("pages")?.let { pages ->
                        (0 until pages.length()).map { p -> entries(pages.optJSONArray(p)) }
                    }.orEmpty(),
                    dock = entries(input.optJSONArray("dock")),
                    remove = strings(input.optJSONArray("remove")).toSet(),
                )
                val unknown = (spec.pages.flatten() + spec.dock).flatMap { listOfNotNull(it.ref) + it.apps.orEmpty() }
                    .plus(spec.remove)
                    .filter { it !in refs }
                if (unknown.isNotEmpty()) return "Unknown refs: ${unknown.distinct().joinToString()}. Use only refs from the state."
                actions.removeAll { it is PlannedAction.Arrange }
                actions += PlannedAction.Arrange(spec, input.optString("summary").ifBlank { "new arrangement" }, refs)
                QUEUED
            }
            "launch_app" -> {
                val entry = appEntry(input.optString("app")) ?: return "Unknown app ref."
                actions += PlannedAction.Launch(entry)
                "The app will open."
            }
            "open_settings" -> {
                val page = input.optString("page")
                val action = SETTINGS_PAGES[page] ?: return "Unknown page. Use one of: ${SETTINGS_PAGES.keys.joinToString()}"
                actions += PlannedAction.OpenSettings(page, action)
                "The settings page will open."
            }
            "set_timer" -> {
                val seconds = input.optInt("seconds", 0)
                if (seconds !in 1..86_400) return "The timer must be between 1 second and 24 hours."
                actions += PlannedAction.Timer(seconds, input.optString("label").ifBlank { null })
                QUEUED
            }
            "set_alarm" -> {
                val hour = input.optInt("hour", -1)
                val minute = input.optInt("minute", -1)
                if (hour !in 0..23 || minute !in 0..59) return "Invalid time."
                val days = input.optJSONArray("days")?.let { a -> (0 until a.length()).map { a.optInt(it) }.filter { it in 1..7 } }
                actions += PlannedAction.Alarm(hour, minute, input.optString("label").ifBlank { null }, days.orEmpty())
                QUEUED
            }
            "change_launcher_settings" -> {
                var iconColor: String? = null
                if (input.has("icon_color")) {
                    val value = input.optString("icon_color").trim()
                    iconColor = when {
                        value.equals("off", ignoreCase = true) || value.equals("none", ignoreCase = true) -> ""
                        value.equals(IconTint.WALLPAPER, ignoreCase = true) -> IconTint.WALLPAPER
                        else -> IconTint.parse(value)?.let { IconTint.format(it) }
                            ?: return "icon_color must be \"wallpaper\", \"off\" or a colour as #RRGGBB."
                    }
                }
                var pack: String? = null
                var packLabel: String? = null
                if (input.has("icon_pack")) {
                    val value = input.optString("icon_pack")
                    if (value == "none") {
                        pack = ""
                    } else {
                        val ref = refs[value] as? Ref.Pack ?: return "Unknown icon pack ref."
                        pack = ref.packageName
                        packLabel = ref.label
                    }
                }
                actions += PlannedAction.ChangeSettings(
                    columns = optInt(input, "columns")?.coerceIn(HomeLayout.MIN_COLUMNS, HomeLayout.MAX_COLUMNS),
                    rows = optInt(input, "rows")?.coerceIn(HomeLayout.MIN_ROWS, HomeLayout.MAX_ROWS),
                    dockSlots = optInt(input, "dock_slots")?.coerceIn(HomeLayout.MIN_DOCK, HomeLayout.MAX_DOCK),
                    iconSize = optInt(input, "icon_size")?.coerceIn(Prefs.MIN_ICON_SIZE, Prefs.MAX_ICON_SIZE),
                    showLabels = optBool(input, "show_app_names"),
                    iconPack = pack,
                    iconPackLabel = packLabel,
                    iconColor = iconColor,
                    swipeDown = optBool(input, "swipe_down_for_notifications"),
                    keyboard = optBool(input, "keyboard_with_app_list"),
                )
                QUEUED
            }
            "hide_apps" -> {
                val entries = strings(input.optJSONArray("apps")).mapNotNull { appEntry(it) }
                if (entries.isEmpty()) return "No known app refs."
                actions += PlannedAction.HideApps(entries, input.optBoolean("hidden", true))
                QUEUED
            }
            "find_wallpaper" -> {
                val finder = WallpaperFinder(context)
                if (!finder.hasAccess()) {
                    actions.removeAll { it === PlannedAction.RequestPhotoAccess }
                    actions += PlannedAction.RequestPhotoAccess
                    return "The launcher has no access to the photos yet. Applying asks the user for it; " +
                        "tell them to ask again afterwards."
                }
                val description = input.optString("description")
                val found = finder.find(
                    client, description,
                    input.optString("from_date").ifBlank { null },
                    input.optString("to_date").ifBlank { null },
                    input.optString("album").ifBlank { null },
                ) ?: return "No photo matched. Try a wider date range or another album, or tell the user."
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(found.takenAt))
                actions.removeAll { it is PlannedAction.Wallpaper }
                actions += PlannedAction.Wallpaper(
                    found.uri, input.optString("target", "home"), "$description ($date, ${found.album})",
                )
                "Found a photo from $date in album ${found.album}. $QUEUED"
            }
            "add_notification_rule" -> {
                val action = when (input.optString("action")) {
                    "remove" -> NotificationRule.Action.REMOVE
                    "keep" -> NotificationRule.Action.KEEP
                    else -> return "action must be remove or keep."
                }
                val appRef = input.optString("app").ifBlank { null }
                val entry = appRef?.let { appEntry(it) }
                if (appRef != null && entry == null) return "Unknown app ref."
                val title = input.optString("title_contains").ifBlank { null }
                val text = input.optString("text_contains").ifBlank { null }
                if (entry == null && title == null && text == null) return "A rule needs an app or a text to look for."
                val rule = NotificationRule(
                    app.claude.nextId() + actions.size, action, entry?.component?.packageName, entry?.label, title, text,
                    input.optString("note"),
                )
                actions += PlannedAction.AddRule(rule)
                QUEUED
            }
            "delete_notification_rule" -> {
                val id = input.optString("rule").removePrefix("r").toLongOrNull()
                val rule = app.claude.rules().firstOrNull { it.id == id } ?: return "Unknown rule."
                actions += PlannedAction.DeleteRule(rule)
                QUEUED
            }
            "get_notifications" -> notificationReport()
            "set_focus_time" -> {
                val start = FocusTime.parseTime(input.optString("start")) ?: return "start must be HH:MM."
                val end = FocusTime.parseTime(input.optString("end")) ?: return "end must be HH:MM."
                val days = input.optJSONArray("days")?.let { a -> (0 until a.length()).map { a.optInt(it) }.filter { it in 1..7 } }
                    ?.toSet().orEmpty().ifEmpty { (1..7).toSet() }
                val packages = strings(input.optJSONArray("apps")).mapNotNull { appEntry(it)?.component?.packageName }.toSet()
                val replaces = input.optString("replaces").removePrefix("f").toLongOrNull()
                val focus = FocusTime(
                    replaces ?: (app.claude.nextId() + actions.size), input.optString("name").ifBlank { "Focus" },
                    start, end, days, packages,
                )
                actions += PlannedAction.SetFocus(focus, replaces)
                QUEUED
            }
            "delete_focus_time" -> {
                val id = input.optString("focus").removePrefix("f").toLongOrNull()
                val focus = app.claude.focusTimes().firstOrNull { it.id == id } ?: return "Unknown focus time."
                actions += PlannedAction.DeleteFocus(focus)
                QUEUED
            }
            "set_auto_sort" -> {
                actions += PlannedAction.SetAutoSort(input.optBoolean("on", true))
                QUEUED
            }
            "undo_last_change" -> {
                if (app.claude.history().isEmpty()) return "There is nothing to undo."
                actions += PlannedAction.UndoLast
                QUEUED
            }
            else -> "Unknown tool."
        }
    }

    private fun notificationReport(): String {
        val out = StringBuilder()
        val active = CleanupService.activeFacts()
        if (active == null) {
            out.append("Notification access is not granted, so the current notifications cannot be read.\n")
        } else {
            out.append("Current notifications (${active.size}):\n")
            for (n in active.take(60)) out.append("- ${n.appLabel}: ${n.title} - ${n.text.take(200)}\n")
        }
        val cleaned = app.claude.cleaned()
        out.append("Cleaned up in the last 24 hours (${cleaned.size}):\n")
        val format = SimpleDateFormat("HH:mm", Locale.ROOT)
        for (c in cleaned.take(60)) {
            out.append("- ${format.format(Date(c.time))} ${c.appLabel}: ${c.title} - ${c.text.take(160)} (by ${c.reason})\n")
        }
        return out.toString()
    }

    private fun appEntry(ref: String): AppEntry? = when (val target = refs[ref]) {
        is Ref.App -> target.entry
        is Ref.Item -> (target.item as? AppItem)?.let { app.apps.find(it.packageName, it.className, it.userSerial) }
        else -> null
    }

    private fun entries(array: JSONArray?): List<ArrangementSpec.Entry> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            when (val value = array.opt(i)) {
                is String -> ArrangementSpec.Entry(ref = value)
                is JSONObject -> ArrangementSpec.Entry(
                    ref = value.optString("ref").ifBlank { null },
                    folderName = value.optString("folder").ifBlank { null },
                    apps = value.optJSONArray("apps")?.let { strings(it) },
                    x = optInt(value, "x"),
                    y = optInt(value, "y"),
                )
                else -> null
            }
        }
    }

    private fun strings(array: JSONArray?): List<String> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optString(it).ifBlank { null } }

    private fun optInt(json: JSONObject, name: String): Int? = if (json.has(name) && !json.isNull(name)) json.optInt(name) else null

    private fun optBool(json: JSONObject, name: String): Boolean? =
        if (json.has(name) && !json.isNull(name)) json.optBoolean(name) else null

    private fun tools(model: ClaudeClient.Model): JSONArray {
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
                "their cells are taken. x and y are optional: without them an item takes the next free cell. " +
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
                        "Show every icon in one colour: \"wallpaper\" takes the colour from the wallpaper, " +
                            "\"#RRGGBB\" a colour of your choice (pick one that suits the wallpaper colours in the state), " +
                            "\"off\" brings back the apps' own colours. Works with or without an icon pack.",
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
                "use_stronger_model",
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

    companion object {
        const val QUEUED = "Queued. The user sees it in a preview and applies it."
        const val MAX_ROUNDS = 8

        /** Requests of the user the conversation remembers, with their answers. */
        const val MAX_REQUESTS_KEPT = 6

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
            Every request comes with the current state of the phone; earlier states in the conversation are out of date.
            Icons can be shown in one colour (change_launcher_settings, icon_color), in any colour or matching the
            wallpaper, and icon packs that are installed can be switched on.
            Answer in the user's language in one or two short sentences: what you propose, or the answer to the question.
            If no tool can do what was asked, say so plainly.
            You cannot uninstall apps, delete files, send messages or create pictures.
        """.trimIndent()
    }
}
