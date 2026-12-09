package io.github.lukas0923xcv.phonelauncher.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.Typeface
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.ui.PlainEditText
import io.github.lukas0923xcv.phonelauncher.ui.dp
import io.github.lukas0923xcv.phonelauncher.ui.roundedBackground

/**
 * The Claude panel over the home screen: the conversation, the preview of what Claude wants to do
 * with Apply and Cancel, the pictures chosen for the next message, and the input row with the
 * picture button and the microphone.
 */
class AssistantPanel(context: Context) : FrameLayout(context) {

    interface Host {
        fun onAssistantSend(text: String)
        fun onAssistantMic()
        fun onAssistantApply()
        fun onAssistantCancel()
        fun onAssistantUndo()
        fun onAssistantClose()
        fun onAssistantNewChat()
        fun onAssistantAttach()
        fun onAssistantRemovePicture(index: Int)
    }

    var host: Host? = null

    val isOpen: Boolean get() = visibility == View.VISIBLE

    private val card = LinearLayout(context)
    private val conversation = TextView(context)
    private val scroll = ScrollView(context)
    private val previewBox = LinearLayout(context)
    private val previewLines = LinearLayout(context)
    private val applyButton = Button(context)
    private val cancelButton = Button(context)
    private val undoButton = Button(context)
    private val busyRow = LinearLayout(context)
    private val busyText = TextView(context)
    private val input = PlainEditText(context)
    private val transcript = SpannableStringBuilder()
    private val attachedRow = LinearLayout(context)

    /** Whether pictures wait for the next message, which may then go without words. */
    private var hasAttached = false

    /** The height between the status bar and the keyboard or navigation bar, from the last insets. */
    private var availableHeight = 0

    /** True while [keepInputReady] itself moves the focus. */
    private var refocusing = false

    init {
        visibility = View.GONE
        setBackgroundColor(0x66000000)
        isClickable = true
        setOnClickListener { host?.onAssistantClose() }

        val onSurface = context.getColor(R.color.on_surface)
        card.orientation = LinearLayout.VERTICAL
        card.background = roundedBackground(context.getColor(R.color.surface), dp(24).toFloat())
        card.setPadding(dp(16), dp(16), dp(16), dp(12))
        card.isClickable = true
        card.elevation = dp(8).toFloat()

        val title = TextView(context).apply {
            setText(R.string.assistant_title)
            setTextColor(context.getColor(R.color.accent))
            setTypeface(typeface, Typeface.BOLD)
            textSize = 14f
        }
        val newChat = Button(context).apply {
            setText(R.string.assistant_new_chat)
            isAllCaps = false
            setBackgroundColor(0)
            setTextColor(context.getColor(R.color.accent))
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(8), 0, 0, 0)
            setOnClickListener { host?.onAssistantNewChat() }
        }
        val header = LinearLayout(context)
        header.gravity = Gravity.CENTER_VERTICAL
        header.addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(newChat, LinearLayout.LayoutParams(WRAP_CONTENT, dp(36)))
        card.addView(header)

        conversation.setTextColor(onSurface)
        conversation.textSize = 15f
        // Not selectable: selectable text takes the focus from the input field, and the keyboard then
        // types into a field that no longer gets its delete key. A long press copies everything instead.
        conversation.setOnLongClickListener {
            copyConversation()
            true
        }
        scroll.addView(conversation, MATCH_PARENT, WRAP_CONTENT)
        scroll.isVerticalScrollBarEnabled = true
        // Text that scrolls under the title fades out instead of showing half a line.
        scroll.isVerticalFadingEdgeEnabled = true
        scroll.setFadingEdgeLength(dp(24))
        card.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        busyRow.orientation = LinearLayout.HORIZONTAL
        busyRow.gravity = Gravity.CENTER_VERTICAL
        busyRow.addView(ProgressBar(context).apply { isIndeterminate = true }, LinearLayout.LayoutParams(dp(24), dp(24)))
        busyText.setTextColor(context.getColor(R.color.on_surface_dim))
        busyText.setPadding(dp(12), 0, 0, 0)
        busyRow.addView(busyText)
        busyRow.visibility = View.GONE
        card.addView(busyRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        previewBox.orientation = LinearLayout.VERTICAL
        previewBox.background = roundedBackground(context.getColor(R.color.surface_variant), dp(16).toFloat())
        previewBox.setPadding(dp(12), dp(10), dp(12), dp(6))
        previewBox.addView(TextView(context).apply {
            setText(R.string.assistant_preview)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(onSurface)
        })
        previewLines.orientation = LinearLayout.VERTICAL
        previewBox.addView(previewLines)
        val buttons = LinearLayout(context)
        buttons.gravity = Gravity.END
        cancelButton.setText(android.R.string.cancel)
        cancelButton.isAllCaps = false
        cancelButton.setOnClickListener { host?.onAssistantCancel() }
        applyButton.setText(R.string.assistant_apply)
        applyButton.isAllCaps = false
        applyButton.setOnClickListener { host?.onAssistantApply() }
        buttons.addView(cancelButton)
        buttons.addView(applyButton)
        previewBox.addView(buttons)
        previewBox.visibility = View.GONE
        card.addView(previewBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        undoButton.setText(R.string.assistant_undo)
        undoButton.isAllCaps = false
        undoButton.visibility = View.GONE
        undoButton.setOnClickListener { host?.onAssistantUndo() }
        card.addView(undoButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.END })

        attachedRow.orientation = LinearLayout.HORIZONTAL
        attachedRow.visibility = View.GONE
        card.addView(attachedRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        val attach = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_menu_gallery)
            contentDescription = context.getString(R.string.assistant_attach)
            setBackgroundColor(0)
            setOnClickListener { host?.onAssistantAttach() }
        }
        row.addView(attach, LinearLayout.LayoutParams(dp(44), dp(48)))
        input.setHint(R.string.assistant_hint)
        input.setTextColor(onSurface)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.imeOptions = EditorInfo.IME_ACTION_SEND
        input.maxLines = 4
        input.setOnEditorActionListener { _, actionId, event ->
            when {
                actionId == EditorInfo.IME_ACTION_SEND -> {
                    send()
                    true
                }
                // A hardware Enter key reports both the press and the release. One send is enough.
                event?.keyCode == KeyEvent.KEYCODE_ENTER -> {
                    if (event.action == KeyEvent.ACTION_DOWN) send()
                    true
                }
                else -> false
            }
        }
        input.setOnFocusChangeListener { _, hasFocus ->
            // The field is the only place to type in the panel. Whatever took the focus, it comes back.
            if (!hasFocus && isOpen && !refocusing) post { keepInputReady() }
        }
        row.addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val mic = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_btn_speak_now)
            contentDescription = context.getString(R.string.assistant_mic)
            setBackgroundColor(0)
            setOnClickListener { host?.onAssistantMic() }
        }
        row.addView(mic, LinearLayout.LayoutParams(dp(48), dp(48)))
        val sendButton = ImageButton(context).apply {
            setImageResource(android.R.drawable.ic_menu_send)
            contentDescription = context.getString(R.string.assistant_send)
            setBackgroundColor(0)
            setOnClickListener { send() }
        }
        row.addView(sendButton, LinearLayout.LayoutParams(dp(48), dp(48)))
        card.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
    }

    private fun send() {
        val text = input.text.toString().trim()
        if (text.isEmpty() && !hasAttached) return
        // Emptying the text in place keeps the keyboard attached to the field.
        input.text.clear()
        textChangedFromOutside()
        host?.onAssistantSend(text)
        keepInputReady()
    }

    /**
     * Tells the keyboard that the text was changed by the app and not by typing. A keyboard keeps
     * its own copy of the word being written; without this it can go on editing a word that is
     * no longer there, and its delete key then seems to do nothing.
     */
    private fun textChangedFromOutside() {
        if (!input.isFocused) return
        context.getSystemService(InputMethodManager::class.java)?.restartInput(input)
    }

    /**
     * Makes sure the input field has the focus and the keyboard talks to it. Without the focus the
     * keyboard can still put letters into the field, but its delete key goes nowhere.
     */
    private fun keepInputReady() {
        val keyboard = context.getSystemService(InputMethodManager::class.java)
        val state = InputCare.State(
            open = isOpen,
            attached = isAttachedToWindow,
            refocusing = refocusing,
            fieldFocused = input.isFocused,
            focusOutsidePanel = focusIsOutside(),
            windowFocused = hasWindowFocus(),
            // Without a keyboard service there is nothing to attach.
            keyboardOnField = keyboard == null || keyboard.isActive(input),
        )
        when (InputCare.step(state)) {
            InputCare.Step.NOTHING -> Unit
            InputCare.Step.TAKE_FOCUS -> input.requestFocus()
            InputCare.Step.TAKE_FOCUS_ANEW -> {
                refocusing = true
                input.clearFocus()
                input.requestFocus()
                refocusing = false
            }
        }
    }

    private fun focusIsOutside(): Boolean {
        val focused = rootView.findFocus()
        return focused != null && !isInside(focused)
    }

    private fun isInside(view: View): Boolean {
        var current: View? = view
        while (current != null) {
            if (current === this) return true
            current = current.parent as? View
        }
        return false
    }

    /**
     * A key press that found no focused view while the panel is open belongs to the input field.
     * Returns true when the field took it.
     */
    fun rescueKey(event: KeyEvent): Boolean {
        if (!InputCare.takesStrayKey(isOpen, input.isFocused, event.isSystem, focusIsOutside())) return false
        input.requestFocus()
        return input.dispatchKeyEvent(event)
    }

    private fun copyConversation() {
        if (transcript.isEmpty()) return
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.assistant_title), transcript.toString()))
        // Android 13 and newer show their own note when something lands in the clipboard.
    }

    fun applyInsets(bars: Rect, keyboard: Int) {
        val bottom = maxOf(bars.bottom, keyboard)
        (card.layoutParams as LayoutParams).setMargins(bars.left + dp(8), bars.top + dp(8), bars.right + dp(8), bottom + dp(8))
        // The conversation scrolls instead of pushing the input row off the screen.
        val total = height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val available = (total - bars.top - bottom).coerceAtLeast(total / 3)
        availableHeight = available
        scroll.layoutParams.height = WRAP_CONTENT
        scroll.post {
            val max = available / 3
            if (scroll.height > max) {
                scroll.layoutParams.height = max
                scroll.requestLayout()
            }
        }
        requestLayout()
    }

    fun open(showKeyboard: Boolean) {
        visibility = View.VISIBLE
        input.requestFocus()
        if (showKeyboard) {
            input.post { context.getSystemService(InputMethodManager::class.java)?.showSoftInput(input, 0) }
        }
    }

    fun close() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
        visibility = View.GONE
    }

    fun clearConversation() {
        transcript.clear()
        transcript.clearSpans()
        conversation.text = ""
        showPreview(emptyList())
        undoButton.visibility = View.GONE
    }

    /** The user's own lines are set apart by colour, which works in any language. */
    fun addUserLine(text: String) = addLine(text, context.getColor(R.color.accent))

    fun addClaudeLine(text: String) = addLine(text, null)

    private fun addLine(text: String, color: Int?) {
        if (transcript.isNotEmpty()) transcript.append("\n\n")
        val start = transcript.length
        transcript.append(text)
        if (color != null) {
            transcript.setSpan(ForegroundColorSpan(color), start, transcript.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            transcript.setSpan(StyleSpan(Typeface.BOLD), start, transcript.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        conversation.text = SpannableStringBuilder(transcript)
        // fullScroll would move the focus out of the input field and close the keyboard.
        scroll.post { scroll.scrollTo(0, conversation.height) }
        applyInsetsLater()
        keepInputReady()
    }

    private fun applyInsetsLater() {
        scroll.layoutParams.height = WRAP_CONTENT
        scroll.requestLayout()
        scroll.post {
            val max = (availableHeight.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels) / 3
            if (scroll.height > max) {
                scroll.layoutParams.height = max
                scroll.requestLayout()
            }
        }
    }

    fun setBusy(text: String?) {
        busyRow.visibility = if (text == null) View.GONE else View.VISIBLE
        busyText.text = text
        keepInputReady()
    }

    fun setInput(text: String) {
        input.text.replace(0, input.text.length, text)
        input.setSelection(input.text.length)
        textChangedFromOutside()
        keepInputReady()
    }

    /** What is in the input field, for tests and for words that wait there. */
    val inputText: String get() = input.text.toString()

    fun showPreview(lines: List<String>) {
        previewLines.removeAllViews()
        for (line in lines) {
            previewLines.addView(TextView(context).apply {
                text = "• $line"
                setTextColor(context.getColor(R.color.on_surface))
                setPadding(0, dp(4), 0, 0)
            })
        }
        previewBox.visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE
        if (lines.isNotEmpty()) undoButton.visibility = View.GONE
    }

    fun showUndo(show: Boolean) {
        undoButton.visibility = if (show) View.VISIBLE else View.GONE
    }

    /**
     * Shows the pictures chosen for the next message as small previews, in order. A preview that
     * is not loaded yet, or cannot be, is a plain square. A tap on one takes it off again.
     */
    fun showAttached(previews: List<Bitmap?>) {
        attachedRow.removeAllViews()
        hasAttached = previews.isNotEmpty()
        previews.forEachIndexed { index, preview ->
            val view = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = roundedBackground(context.getColor(R.color.surface_variant), dp(8).toFloat())
                clipToOutline = true
                if (preview != null) setImageBitmap(preview)
                contentDescription = context.getString(R.string.assistant_remove_picture)
                setOnClickListener { host?.onAssistantRemovePicture(index) }
            }
            attachedRow.addView(view, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(8) })
        }
        attachedRow.visibility = if (hasAttached) View.VISIBLE else View.GONE
        applyInsetsLater()
        keepInputReady()
    }
}
