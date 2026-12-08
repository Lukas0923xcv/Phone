package io.github.lukas0923xcv.phonelauncher.ai

import android.content.Context
import android.graphics.Rect
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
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
 * with Apply and Cancel, and the input row with the microphone.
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
    }

    /** A scroll view that grows with its content up to [maxHeight] and scrolls beyond. */
    private class MaxHeightScrollView(context: Context) : ScrollView(context) {
        var maxHeight = Int.MAX_VALUE
            set(value) {
                if (field == value) return
                field = value
                requestLayout()
            }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val mode = MeasureSpec.getMode(heightMeasureSpec)
            val size = MeasureSpec.getSize(heightMeasureSpec)
            val limit = if (mode == MeasureSpec.UNSPECIFIED) maxHeight else minOf(size, maxHeight)
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
        }
    }

    var host: Host? = null

    val isOpen: Boolean get() = visibility == View.VISIBLE

    private val card = LinearLayout(context)
    private val conversation = TextView(context)
    private val scroll = MaxHeightScrollView(context)
    private val previewBox = LinearLayout(context)
    private val previewLines = LinearLayout(context)
    private val applyButton = Button(context)
    private val cancelButton = Button(context)
    private val undoButton = Button(context)
    private val busyRow = LinearLayout(context)
    private val busyText = TextView(context)
    private val input = PlainEditText(context)
    private val transcript = StringBuilder()
    private val newChatButton = TextView(context)

    init {
        visibility = View.GONE
        setBackgroundColor(0x66000000)
        isClickable = true
        // A tap next to the panel first only puts the keyboard away, so that a tap meant for that
        // does not close the conversation.
        setOnClickListener { if (!hideKeyboard()) host?.onAssistantClose() }

        val onSurface = context.getColor(R.color.on_surface)
        card.orientation = LinearLayout.VERTICAL
        card.background = roundedBackground(context.getColor(R.color.surface), dp(24).toFloat())
        card.setPadding(dp(16), dp(16), dp(16), dp(12))
        card.isClickable = true
        card.elevation = dp(8).toFloat()

        val titleRow = LinearLayout(context)
        titleRow.gravity = Gravity.CENTER_VERTICAL
        val title = TextView(context).apply {
            setText(R.string.assistant_title)
            setTextColor(context.getColor(R.color.accent))
            setTypeface(typeface, Typeface.BOLD)
            textSize = 14f
        }
        titleRow.addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        newChatButton.apply {
            setText(R.string.assistant_new_chat)
            setTextColor(context.getColor(R.color.accent))
            textSize = 13f
            setPadding(dp(12), dp(6), dp(4), dp(6))
            minHeight = dp(36)
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { host?.onAssistantNewChat() }
        }
        titleRow.addView(newChatButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        card.addView(titleRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        conversation.setTextColor(onSurface)
        conversation.textSize = 15f
        conversation.setTextIsSelectable(true)
        scroll.addView(conversation, MATCH_PARENT, WRAP_CONTENT)
        scroll.isVerticalScrollBarEnabled = true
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

        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        input.setHint(R.string.assistant_hint)
        input.setTextColor(onSurface)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.imeOptions = EditorInfo.IME_ACTION_SEND
        input.maxLines = 4
        input.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEND || event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                send()
                true
            } else {
                false
            }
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
        if (text.isEmpty() || busyRow.visibility == View.VISIBLE) return
        input.setText("")
        host?.onAssistantSend(text)
    }

    fun applyInsets(bars: Rect, keyboard: Int) {
        val bottom = maxOf(bars.bottom, keyboard)
        (card.layoutParams as LayoutParams).setMargins(bars.left + dp(8), bars.top + dp(8), bars.right + dp(8), bottom + dp(8))
        // The conversation scrolls instead of pushing the input row off the screen. With the
        // keyboard down it may take half of the free height, with the keyboard up a third.
        val screen = if (height > 0) height else resources.displayMetrics.heightPixels
        val free = (screen - bars.top - bottom).coerceAtLeast(dp(160))
        scroll.maxHeight = if (keyboard > bars.bottom) free / 3 else free / 2
        requestLayout()
        scrollToEnd()
    }

    fun open(showKeyboard: Boolean) {
        visibility = View.VISIBLE
        input.requestFocus()
        if (showKeyboard) {
            input.post { context.getSystemService(InputMethodManager::class.java)?.showSoftInput(input, 0) }
        }
    }

    fun close() {
        input.clearFocus()
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
        visibility = View.GONE
    }

    /** Puts the keyboard away. Returns false when it was not showing. */
    private fun hideKeyboard(): Boolean {
        val showing = rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        if (showing) context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
        return showing
    }

    fun clearConversation() {
        transcript.setLength(0)
        conversation.text = ""
        newChatButton.visibility = View.GONE
        showPreview(emptyList())
        undoButton.visibility = View.GONE
    }

    fun addUserLine(text: String) = addLine(context.getString(R.string.assistant_you, text))

    fun addClaudeLine(text: String) = addLine(text)

    private fun addLine(text: String) {
        if (transcript.isNotEmpty()) transcript.append("\n\n")
        transcript.append(text)
        conversation.text = transcript.toString()
        newChatButton.visibility = View.VISIBLE
        scrollToEnd()
    }

    /**
     * Scrolls to the newest line once it is laid out. fullScroll would also move the focus to
     * the selectable conversation text, which took the focus and the keyboard away from the
     * input field after every answer.
     */
    private fun scrollToEnd() {
        scroll.post { scroll.scrollTo(0, (conversation.height - scroll.height).coerceAtLeast(0)) }
    }

    fun setBusy(text: String?) {
        busyRow.visibility = if (text == null) View.GONE else View.VISIBLE
        busyText.text = text
        if (text != null) scrollToEnd()
    }

    fun setInput(text: String) {
        input.setText(text)
        input.setSelection(text.length)
    }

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
}
