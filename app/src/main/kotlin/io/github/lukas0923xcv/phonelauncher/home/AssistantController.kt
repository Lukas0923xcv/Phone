package io.github.lukas0923xcv.phonelauncher.home

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.speech.RecognizerIntent
import android.util.Log
import android.util.Size
import android.widget.Toast
import io.github.lukas0923xcv.phonelauncher.LauncherApp
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.ai.ActionRunner
import io.github.lukas0923xcv.phonelauncher.ai.Assistant
import io.github.lukas0923xcv.phonelauncher.ai.AssistantPanel
import io.github.lukas0923xcv.phonelauncher.ai.AssistantSession
import io.github.lukas0923xcv.phonelauncher.ai.AutoSort
import io.github.lukas0923xcv.phonelauncher.ai.ChatState
import io.github.lukas0923xcv.phonelauncher.ai.ClaudeClient
import io.github.lukas0923xcv.phonelauncher.ai.ClaudeData
import io.github.lukas0923xcv.phonelauncher.ai.ClaudeEndpoint
import io.github.lukas0923xcv.phonelauncher.ai.PlannedAction
import io.github.lukas0923xcv.phonelauncher.ai.WallpaperFinder
import io.github.lukas0923xcv.phonelauncher.apps.AppEntry
import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.LayoutJson
import org.json.JSONArray
import org.json.JSONObject

/**
 * Connects the Claude panel on the home screen with the conversation, the network and the
 * [ActionRunner]. Requests run on one background thread. The chat itself lives in the
 * [AssistantSession], so it is still there when Android rebuilds the home screen.
 */
class AssistantController(
    private val activity: Activity,
    private val app: LauncherApp,
    private val panel: AssistantPanel,
    /** Called before the voice input opens on top of the home screen. */
    private val beforeOwnOverlay: () -> Unit,
    private val onLayoutChanged: () -> Unit,
) : AssistantPanel.Host {

    private val session = app.assistantSession
    private val assistant = session.assistant
    private val chat = session.chat
    private val runner = ActionRunner(activity, app, onLayoutChanged)
    private val worker = session.worker
    private val main = Handler(Looper.getMainLooper())

    private val onAnswer: (Int, Result<Assistant.Turn>) -> Unit = { request, outcome ->
        if (request == chat.generation) show(outcome)
    }

    private val onSorted: (Int, AssistantSession.Sorted) -> Unit = { _, sorted -> placeNewApps(sorted.fresh, sorted.answer) }

    /** Small previews of the chosen pictures, by content URI. Loaded once each, off the main thread. */
    private val previews = HashMap<String, Bitmap?>()

    /** False once this home screen is gone, so late previews are not put into a panel nobody sees. */
    private var alive = true

    val isOpen: Boolean get() = panel.isOpen

    val isAvailable: Boolean get() = app.prefs.assistantEnabled && app.apiKey.hasKey

    init {
        panel.host = this
        // What the panel showed before the home screen was rebuilt.
        for (line in chat.lines) if (line.fromUser) panel.addUserLine(line.text) else panel.addClaudeLine(line.text)
        panel.showPreview(chat.pending.map { it.describe(activity) })
        panel.showUndo(chat.undoShown)
        panel.setBusy(if (chat.busy) activity.getString(R.string.assistant_thinking) else null)
        chat.takeDraft().let { if (it.isNotEmpty()) panel.setInput(it) }
        showAttached()
        if (chat.reopen) {
            chat.reopen = false
            if (isAvailable) panel.open(showKeyboard = false)
        }
        // Last: an answer that arrived in between is shown like any other.
        session.answers.attach(onAnswer)
        session.sorted.attach(onSorted)
    }

    fun open(showKeyboard: Boolean) {
        if (!isAvailable) return
        // After a pause the next request is a new topic, and an old history only costs tokens.
        if (chat.isStale(System.currentTimeMillis(), FRESH_AFTER_MS)) newChat()
        panel.open(showKeyboard)
    }

    /** Hides the panel. The conversation, a running request and a proposal stay for the next open. */
    fun close() {
        panel.close()
    }

    private fun newChat() {
        // An answer still on its way belongs to the old conversation and is dropped.
        chat.clear()
        session.client?.cancel()
        panel.setBusy(null)
        panel.clearConversation()
        panel.showPreview(emptyList())
        panel.showUndo(false)
        showAttached()
        worker.execute { assistant.reset() }
    }

    override fun onAssistantNewChat() = newChat()

    /**
     * The home screen goes away. With [rebuilding], Android builds it anew right away and the
     * panel opens again as it was. The chat and a running request stay in both cases.
     */
    fun detach(rebuilding: Boolean) {
        // Android's question about the photos lies on top of the panel, which has to be there for the answer.
        chat.reopen = panel.isOpen && (rebuilding || chat.repeatAfterPhotoAccess != null)
        chat.keepDraft(panel.inputText)
        alive = false
        session.answers.detach(onAnswer)
        session.sorted.detach(onSorted)
    }

    private fun say(text: String) {
        chat.addLine(false, text)
        panel.addClaudeLine(text)
    }

    private fun showUndo(show: Boolean) {
        chat.undoShown = show
        panel.showUndo(show)
    }

    // Panel callbacks

    override fun onAssistantSend(text: String) {
        val pictures = chat.takeAttached()
        showAttached()
        if (text.isBlank() && pictures.isEmpty()) return
        val line = listOf(
            text,
            if (pictures.isEmpty()) "" else activity.getString(R.string.assistant_attached_line, pictures.joinToString(", ") { it.ref }),
        ).filter { it.isNotBlank() }.joinToString("\n")
        chat.addLine(true, line)
        panel.addUserLine(line)
        val sent = ChatState.Sent(text, pictures)
        // What is typed while Claude still works is not lost: it runs right after the answer.
        if (chat.busy) chat.waiting.addLast(sent) else start(sent)
    }

    private fun start(sent: ChatState.Sent) {
        val text = sent.text
        if (chat.pending.isNotEmpty()) {
            worker.execute { assistant.note("The user sent the next request without deciding about the proposal. Nothing was changed.") }
        }
        panel.showPreview(emptyList())
        showUndo(false)
        chat.pending = emptyList()
        chat.lastRequest = text
        chat.repeatAfterPhotoAccess = null
        chat.busy = true
        chat.lastUse = System.currentTimeMillis()
        panel.setBusy(activity.getString(R.string.assistant_thinking))
        // Claude reads a copy, so the work below can run off the main thread while the user goes on.
        val copy = LayoutJson.decode(LayoutJson.encode(app.layouts.layout))
        val request = ++chat.generation
        // The work below may outlive this home screen, so it only touches what the whole app shares.
        val shared = app
        val held = session
        val talk = assistant
        val toMain = main
        worker.execute {
            val outcome: Result<Assistant.Turn> = try {
                val key = shared.apiKey.read() ?: throw NoKeyException()
                val finder = WallpaperFinder(shared)
                val albums = if (finder.hasAccess()) finder.albums() else emptyList()
                val snapshot = talk.snapshot(copy, albums)
                val current = ClaudeClient(key, ClaudeEndpoint.of(shared))
                held.client = current
                if (request != held.chat.generation) throw IllegalStateException("dropped")
                Result.success(talk.ask(current, text, snapshot, sent.pictures))
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                held.client = null
            }
            toMain.post { held.answers.deliver(request, outcome) }
        }
    }

    private fun show(outcome: Result<Assistant.Turn>) {
        chat.busy = false
        chat.lastUse = System.currentTimeMillis()
        panel.setBusy(null)
        showTurn(outcome)
        // The next request that was typed in the meantime. It replaces a proposal nobody looked at yet.
        chat.waiting.removeFirstOrNull()?.let { start(it) }
    }

    private fun showTurn(outcome: Result<Assistant.Turn>) {
        val turn = outcome.getOrElse { e ->
            if (e is NoKeyException) {
                say(activity.getString(R.string.assistant_no_key))
                return
            }
            Log.w(TAG, "the request to Claude failed", e)
            val text = messageFor(e)
            // An unexpected error shows its own words, so the user can report them.
            say(
                if (text == R.string.assistant_error_other) activity.getString(text, e.message ?: e.javaClass.simpleName)
                else activity.getString(text),
            )
            return
        }
        // Opening an app or a settings page happens right away; it changes nothing that needs undoing.
        val (instant, planned) = turn.actions.partition { it.instant }
        val reply = turn.reply.ifBlank { if (turn.actions.isEmpty()) activity.getString(R.string.assistant_nothing) else "" }
        if (reply.isNotBlank()) say(reply)
        if (turn.usedStrongModel) say(activity.getString(R.string.assistant_strong_model))
        // Opening something the user has since walked away from would only surprise them.
        if (instant.isNotEmpty() && panel.isOpen) {
            runner.run(instant)
            if (planned.isEmpty()) {
                close()
                return
            }
        }
        chat.pending = planned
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
        val actions = chat.pending
        chat.pending = emptyList()
        panel.showPreview(emptyList())
        if (actions.isEmpty()) return
        val asksForPhotos = actions.any { it === PlannedAction.RequestPhotoAccess }
        if (asksForPhotos) {
            // Android's question opens on top of the home screen, and the search starts over after a yes.
            chat.repeatAfterPhotoAccess = chat.lastRequest
            beforeOwnOverlay()
        }
        chat.undoable = runner.run(actions)
        chat.lastUse = System.currentTimeMillis()
        // With only the question about the photos there is nothing done yet to report.
        if (actions.all { it === PlannedAction.RequestPhotoAccess }) return
        worker.execute { assistant.note("The user applied the proposal.") }
        // The wallpaper is decoded and set in the background, so it is not in place yet.
        val note = if (actions.any { it is PlannedAction.Wallpaper }) R.string.assistant_applied_wallpaper else R.string.assistant_applied
        say(activity.getString(note))
        showUndo(chat.undoable != null)
    }

    override fun onAssistantCancel() {
        chat.pending = emptyList()
        panel.showPreview(emptyList())
        worker.execute { assistant.note("The user cancelled the proposal. Nothing was changed.") }
    }

    override fun onAssistantUndo() {
        if (chat.busy) return
        val change = app.claude.history().firstOrNull { it.time == chat.undoable }
        chat.undoable = null
        showUndo(false)
        if (change == null) return
        runner.undo(change)
        worker.execute { assistant.note("The user undid the last change.") }
        say(activity.getString(R.string.assistant_undone))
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

    // Pictures

    override fun onAssistantAttach() {
        if (chat.attached.size >= ChatState.MAX_ATTACHED) {
            Toast.makeText(activity, activity.getString(R.string.assistant_too_many_pictures, ChatState.MAX_ATTACHED), Toast.LENGTH_SHORT).show()
            return
        }
        // Android's own photo picker needs no permission: the app gets only the picture the user taps.
        val picker = Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
        val fallback = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        for (intent in listOf(picker, fallback)) {
            try {
                beforeOwnOverlay()
                @Suppress("DEPRECATION")
                activity.startActivityForResult(intent, REQUEST_PICTURE)
                return
            } catch (e: ActivityNotFoundException) {
                // The next way, if there is one.
            }
        }
        Toast.makeText(activity, R.string.assistant_no_picker, Toast.LENGTH_LONG).show()
    }

    override fun onAssistantRemovePicture(index: Int) {
        chat.detach(index)
        showAttached()
    }

    /** Puts the chosen pictures into the panel, and loads the previews it does not have yet. */
    private fun showAttached() {
        val chosen = chat.attached.toList()
        previews.keys.retainAll(chosen.toSet())
        panel.showAttached(chosen.map { previews[it] })
        val missing = chosen.filter { it !in previews }
        if (missing.isEmpty()) return
        for (uri in missing) previews[uri] = null
        val resolver = activity.applicationContext.contentResolver
        Thread {
            val loaded = missing.map { uri ->
                uri to try {
                    resolver.loadThumbnail(Uri.parse(uri), Size(PREVIEW_PX, PREVIEW_PX), null)
                } catch (e: Exception) {
                    null
                }
            }
            main.post {
                if (!alive) return@post
                for ((uri, bitmap) in loaded) if (uri in previews) previews[uri] = bitmap
                panel.showAttached(chat.attached.map { previews[it] })
            }
        }.start()
    }

    /** Returns true when the result was the voice input or a chosen picture. */
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode == REQUEST_PICTURE) {
            val uri = data?.data ?: data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            if (resultCode == Activity.RESULT_OK && uri != null) {
                if (!panel.isOpen) open(showKeyboard = false)
                chat.attach(uri.toString())
                chat.lastUse = System.currentTimeMillis()
                showAttached()
            }
            return true
        }
        if (requestCode != REQUEST_VOICE) return false
        if (resultCode == Activity.RESULT_OK) {
            val text = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!text.isNullOrBlank()) {
                if (!panel.isOpen) open(showKeyboard = false)
                // While Claude still works on the last request, the words wait in the input field.
                if (chat.busy) panel.setInput(text) else onAssistantSend(text)
            }
        }
        return true
    }

    fun onPermissionResult(requestCode: Int): Boolean {
        if (requestCode != ActionRunner.REQUEST_PHOTOS) return false
        // Android 14 and newer can also hand over single photos, which counts as access here.
        val granted = WallpaperFinder(activity).hasAccess()
        val repeat = chat.repeatAfterPhotoAccess
        chat.repeatAfterPhotoAccess = null
        chat.lastUse = System.currentTimeMillis()
        if (!granted) {
            worker.execute { assistant.note("The user did not give access to the photos.") }
            if (panel.isOpen) say(activity.getString(R.string.assistant_photos_denied))
            return true
        }
        worker.execute { assistant.note("The user gave access to the photos.") }
        if (!panel.isOpen) return true
        if (repeat != null && !chat.busy) {
            say(activity.getString(R.string.assistant_photos_searching))
            // The pictures of that request are still in the chat and go along again.
            start(ChatState.Sent(repeat))
        } else {
            say(activity.getString(R.string.assistant_photos_granted))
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
        val prompt = AutoSort.prompt(folders, fresh.map { AutoSort.NewApp(it.label, it.component.packageName) })
        // Like a request in the panel, this may outlive the home screen that started it.
        val shared = app
        val held = session
        val toMain = main
        worker.execute {
            val answer = try {
                ClaudeClient.textOf(
                    ClaudeClient(key, ClaudeEndpoint.of(shared)).send(
                        ClaudeClient.Model.FAST, AutoSort.SYSTEM,
                        JSONArray().put(ClaudeClient.userText(prompt)),
                    ),
                )
            } catch (e: Exception) {
                Log.w(TAG, "Claude could not sort new apps", e)
                ""
            }
            toMain.post { held.sorted.deliver(0, AssistantSession.Sorted(fresh, answer)) }
        }
    }

    private fun placeNewApps(fresh: List<AppEntry>, answer: String) {
        val layout = app.layouts.layout
        val folderIds = layout.items.filterIsInstance<FolderItem>().map { it.id }.toSet()
        val choice = AutoSort.parse(answer, fresh.size, folderIds)
        val recorded = app.claude.addChange(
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
            app.claude.removeChange(recorded)
            return
        }
        app.layouts.save()
        onLayoutChanged()
        Toast.makeText(activity, activity.getString(R.string.auto_sort_done, names.joinToString(", ")), Toast.LENGTH_LONG).show()
    }

    private class NoKeyException : Exception("no API key")

    companion object {
        private const val TAG = "PhoneLauncher"
        const val REQUEST_VOICE = 301
        const val REQUEST_PICTURE = 302
        private const val PREVIEW_PX = 168
        const val FRESH_AFTER_MS = 10 * 60 * 1000L
    }
}
