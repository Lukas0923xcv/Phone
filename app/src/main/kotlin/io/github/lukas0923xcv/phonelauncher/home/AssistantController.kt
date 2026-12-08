package io.github.lukas0923xcv.phonelauncher.home

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.util.Log
import android.widget.Toast
import io.github.lukas0923xcv.phonelauncher.LauncherApp
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.ai.ActionRunner
import io.github.lukas0923xcv.phonelauncher.ai.Assistant
import io.github.lukas0923xcv.phonelauncher.ai.AssistantPanel
import io.github.lukas0923xcv.phonelauncher.ai.ClaudeClient
import io.github.lukas0923xcv.phonelauncher.ai.ClaudeData
import io.github.lukas0923xcv.phonelauncher.ai.PlannedAction
import io.github.lukas0923xcv.phonelauncher.ai.WallpaperFinder
import io.github.lukas0923xcv.phonelauncher.apps.AppEntry
import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.LayoutJson
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Connects the Claude panel on the home screen with the conversation, the network and the
 * [ActionRunner]. Requests run on one background thread; a request that is still running when
 * the panel closes is dropped when it answers.
 */
class AssistantController(
    private val activity: Activity,
    private val app: LauncherApp,
    private val panel: AssistantPanel,
    /** Called before the voice input opens on top of the home screen. */
    private val beforeOwnOverlay: () -> Unit,
    private val onLayoutChanged: () -> Unit,
) : AssistantPanel.Host {

    private val assistant = Assistant(activity, app)
    private val runner = ActionRunner(activity, app, onLayoutChanged)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** Counts requests. An answer for an older number than the current one is thrown away. */
    private var generation = 0
    private var pending: List<PlannedAction> = emptyList()

    val isOpen: Boolean get() = panel.isOpen

    val isAvailable: Boolean get() = app.prefs.assistantEnabled && app.apiKey.hasKey

    init {
        panel.host = this
    }

    fun open(showKeyboard: Boolean) {
        if (!isAvailable) return
        panel.open(showKeyboard)
    }

    fun close() {
        generation++
        pending = emptyList()
        panel.setBusy(null)
        panel.close()
        // A fresh start next time keeps every request cheap: the history is not sent again.
        assistant.reset()
        panel.clearConversation()
    }

    fun destroy() {
        generation++
        worker.shutdownNow()
    }

    // Panel callbacks

    override fun onAssistantSend(text: String) {
        val key = app.apiKey.read()
        if (key == null) {
            panel.addClaudeLine(activity.getString(R.string.assistant_no_key))
            return
        }
        panel.addUserLine(text)
        panel.showPreview(emptyList())
        pending = emptyList()
        panel.setBusy(activity.getString(R.string.assistant_thinking))
        val finder = WallpaperFinder(activity)
        val albums = if (finder.hasAccess()) finder.albums() else emptyList()
        val snapshot = assistant.snapshot(app.layouts.layout, albums)
        val request = ++generation
        worker.execute {
            val outcome: Result<Assistant.Turn> = try {
                Result.success(assistant.ask(ClaudeClient(key), text, snapshot))
            } catch (e: Exception) {
                Result.failure(e)
            }
            main.post { if (request == generation && !activity.isDestroyed) show(outcome) }
        }
    }

    private fun show(outcome: Result<Assistant.Turn>) {
        panel.setBusy(null)
        val turn = outcome.getOrElse { e ->
            Log.w(TAG, "the request to Claude failed", e)
            panel.addClaudeLine(activity.getString(messageFor(e)))
            return
        }
        // Opening an app or a settings page happens right away; it changes nothing that needs undoing.
        val (instant, planned) = turn.actions.partition { it.instant }
        val reply = turn.reply.ifBlank { if (turn.actions.isEmpty()) activity.getString(R.string.assistant_nothing) else "" }
        if (reply.isNotBlank()) panel.addClaudeLine(reply)
        if (turn.usedStrongModel) panel.addClaudeLine(activity.getString(R.string.assistant_strong_model))
        if (instant.isNotEmpty()) {
            runner.run(instant)
            if (planned.isEmpty()) {
                close()
                return
            }
        }
        pending = planned
        panel.showPreview(planned.map { it.describe(activity) })
    }

    private fun messageFor(e: Throwable): Int = when ((e as? ClaudeClient.ClaudeException)?.reason) {
        ClaudeClient.Reason.NO_CONNECTION -> R.string.assistant_error_connection
        ClaudeClient.Reason.KEY_REJECTED -> R.string.assistant_error_key
        ClaudeClient.Reason.NO_CREDIT -> R.string.assistant_error_credit
        ClaudeClient.Reason.BUSY -> R.string.assistant_error_busy
        ClaudeClient.Reason.DECLINED -> R.string.assistant_error_declined
        else -> R.string.assistant_error_other
    }

    override fun onAssistantApply() {
        val actions = pending
        pending = emptyList()
        panel.showPreview(emptyList())
        if (actions.isEmpty()) return
        runner.run(actions)
        assistant.note("The user applied the proposal.")
        panel.addClaudeLine(activity.getString(R.string.assistant_applied))
        panel.showUndo(app.claude.history().isNotEmpty() && actions.any { it !is PlannedAction.UndoLast })
    }

    override fun onAssistantCancel() {
        pending = emptyList()
        panel.showPreview(emptyList())
        assistant.note("The user cancelled the proposal. Nothing was changed.")
    }

    override fun onAssistantUndo() {
        val last = app.claude.history().firstOrNull() ?: return
        runner.undo(last)
        panel.showUndo(false)
        assistant.note("The user undid the last change.")
        panel.addClaudeLine(activity.getString(R.string.assistant_undone))
    }

    override fun onAssistantMic() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, activity.getString(R.string.assistant_hint))
        try {
            beforeOwnOverlay()
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQUEST_VOICE)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(activity, R.string.assistant_no_voice, Toast.LENGTH_LONG).show()
        }
    }

    override fun onAssistantClose() = close()

    /** Returns true when the result was the voice input. */
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST_VOICE) return false
        if (resultCode == Activity.RESULT_OK) {
            val text = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!text.isNullOrBlank()) {
                if (!panel.isOpen) open(showKeyboard = false)
                onAssistantSend(text)
            }
        }
        return true
    }

    fun onPermissionResult(requestCode: Int, granted: Boolean): Boolean {
        if (requestCode != ActionRunner.REQUEST_PHOTOS) return false
        if (panel.isOpen) {
            panel.addClaudeLine(
                activity.getString(if (granted) R.string.assistant_photos_granted else R.string.assistant_photos_denied),
            )
        }
        return true
    }

    // New apps

    /**
     * Puts newly installed apps on the home screen, into the folder Claude thinks fits. Without an
     * answer from Claude, the app goes to the first free cell.
     */
    fun sortNewApps(entries: List<AppEntry>) {
        if (entries.isEmpty() || !app.prefs.autoSort) return
        val key = app.apiKey.read() ?: return
        val layout = app.layouts.layout
        val onHome = layout.allItemsDeep().filterIsInstance<AppItem>()
            .map { AppEntry.keyOf(it.packageName, it.className, it.userSerial) }.toSet()
        val fresh = entries.filter { it.key !in onHome && it.key !in app.prefs.hiddenApps }
        if (fresh.isEmpty()) return
        val folders = layout.items.filterIsInstance<FolderItem>()
        val prompt = StringBuilder("Folders on the home screen:\n")
        for (folder in folders) {
            prompt.append("i${folder.id} \"${folder.title}\": ")
                .append(folder.children.joinToString(", ") { (it as? AppItem)?.label ?: "" }).append('\n')
        }
        prompt.append("\nNewly installed apps:\n")
        fresh.forEachIndexed { index, entry -> prompt.append("n$index \"${entry.label}\" (${entry.component.packageName})\n") }
        prompt.append("\nFor each new app, answer one line: the n-ref, a space, and the folder ref it fits best, ")
            .append("or NONE if no folder fits. Nothing else.")
        worker.execute {
            val answer = try {
                ClaudeClient.textOf(
                    ClaudeClient(key).send(
                        ClaudeClient.Model.FAST, "You sort apps into home screen folders.",
                        JSONArray().put(ClaudeClient.userText(prompt.toString())),
                    ),
                )
            } catch (e: Exception) {
                Log.w(TAG, "Claude could not sort new apps", e)
                ""
            }
            main.post { if (!activity.isDestroyed) placeNewApps(fresh, answer) }
        }
    }

    private fun placeNewApps(fresh: List<AppEntry>, answer: String) {
        val layout = app.layouts.layout
        val choice = HashMap<Int, Long>()
        for (line in answer.lines()) {
            val parts = line.trim().split(Regex("\\s+"))
            val n = parts.getOrNull(0)?.removePrefix("n")?.toIntOrNull() ?: continue
            val folderId = parts.getOrNull(1)?.removePrefix("i")?.toLongOrNull() ?: continue
            choice[n] = folderId
        }
        app.claude.addChange(
            ClaudeData.Change(
                System.currentTimeMillis(),
                activity.getString(R.string.auto_sort_change, fresh.joinToString(", ") { it.label }),
                LayoutJson.encode(layout),
                JSONObject(),
            ),
        )
        val names = ArrayList<String>()
        fresh.forEachIndexed { index, entry ->
            // The app may have been put on the home screen by hand in the meantime.
            if (layout.allItemsDeep().any { it is AppItem && it.packageName == entry.component.packageName &&
                    it.className == entry.component.className && it.userSerial == entry.userSerial }) return@forEachIndexed
            val item = AppItem(entry.component.packageName, entry.component.className, entry.userSerial, entry.label)
            val folder = choice[index]?.let { id -> layout.items.firstOrNull { it is FolderItem && it.id == id } as? FolderItem }
            if (folder != null && layout.addToFolder(folder, item)) {
                names += activity.getString(R.string.auto_sort_into, entry.label, folder.title)
            } else {
                layout.placeAnywhere(item)
                names += entry.label
            }
        }
        if (names.isEmpty()) {
            app.claude.history().firstOrNull()?.let { app.claude.removeChange(it.time) }
            return
        }
        app.layouts.save()
        onLayoutChanged()
        Toast.makeText(activity, activity.getString(R.string.auto_sort_done, names.joinToString(", ")), Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val TAG = "PhoneLauncher"
        const val REQUEST_VOICE = 301
    }
}
