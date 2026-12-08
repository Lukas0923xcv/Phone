package io.github.lukas0923xcv.phonelauncher.ai

import android.content.Context
import android.content.pm.ApplicationInfo
import io.github.lukas0923xcv.phonelauncher.LauncherApp
import io.github.lukas0923xcv.phonelauncher.apps.AppEntry
import io.github.lukas0923xcv.phonelauncher.apps.IconPack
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
 * phone to Claude; [ask] runs on a background thread, talks to the API and returns what Claude
 * wants to do. Nothing changes on the phone here: the home screen applies the actions after the
 * user tapped Apply.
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

    private val conversation = Conversation(AssistantTools.SYSTEM, AssistantTools::forModel)
    private var refs: Map<String, Ref> = emptyMap()

    fun reset() = conversation.reset()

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
        val tint = prefs.iconTint
        out.append("Icon colour: ").append(
            when (tint) {
                null -> "original (the apps' own colours)"
                Prefs.TINT_WALLPAPER -> "matching the wallpaper"
                else -> tint
            },
        )
        app.icons.wallpaperColor?.let { out.append(". Wallpaper main colour: ").append(Prefs.formatColor(it)) }
        out.append(".\n")
        out.append("Icon pack: $currentPack. Installed icon packs: ")
        if (packs.isEmpty()) out.append("none")
        packs.forEachIndexed { index, pack ->
            refs["p$index"] = Ref.Pack(pack.packageName, pack.label)
            out.append("p$index \"${pack.label}\" ")
        }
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

        this.refs = refs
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
     * Blocks on the network. Throws [ClaudeClient.ClaudeException]. A request that fails leaves the
     * conversation as it was before it, so the next one does not carry half a turn along.
     */
    fun ask(client: ClaudeClient, request: String, snapshot: Snapshot): Turn {
        refs = snapshot.refs
        val actions = ArrayList<PlannedAction>()
        val outcome = conversation.ask(
            transport = { model, system, messages, tools -> client.send(model, system, messages, tools) },
            request = request,
            state = snapshot.text,
            handler = { name, input -> handle(client, name, input, actions) },
            // What the fast model queued before it handed over is not part of the answer.
            onRestart = { actions.clear() },
        )
        return Turn(outcome.reply, actions, outcome.usedStrongModel)
    }

    /** Tells the conversation that the user applied or dropped the last proposal. */
    fun note(text: String) = conversation.note(text)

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
                val action = AssistantTools.SETTINGS_PAGES[page] ?: return "Unknown page. Use one of: ${AssistantTools.SETTINGS_PAGES.keys.joinToString()}"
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
                var tint: String? = null
                if (input.has("icon_color")) {
                    val value = input.optString("icon_color").trim()
                    tint = when {
                        value == "original" -> ""
                        value == "wallpaper" -> Prefs.TINT_WALLPAPER
                        Prefs.parseColor(value) != null -> Prefs.formatColor(Prefs.parseColor(value)!!)
                        else -> return "icon_color must be original, wallpaper or #RRGGBB."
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
                    iconTint = tint,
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
                    return "The launcher has no access to the photos yet. Applying asks the user for it, and the " +
                        "search then starts by itself. Tell them that in one sentence."
                }
                val description = input.optString("description")
                val found = finder.find(
                    client, description,
                    input.optString("from_date").ifBlank { null },
                    input.optString("to_date").ifBlank { null },
                    input.optString("album").ifBlank { null },
                )
                if (found == null) {
                    return if (finder.hasPartialAccess()) {
                        // Asking again lets the user hand over more photos, or all of them.
                        actions.removeAll { it === PlannedAction.RequestPhotoAccess }
                        actions += PlannedAction.RequestPhotoAccess
                        "No photo matched. The user has given the launcher only some photos, and only those " +
                            "can be searched. Applying lets them choose more photos or allow all. Tell them that."
                    } else {
                        "No photo matched. Try a wider date range or another album, or tell the user."
                    }
                }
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

    companion object {
        const val QUEUED = "Queued. The user sees it in a preview and applies it."
    }
}
