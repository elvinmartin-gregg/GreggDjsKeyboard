package com.greggdjs.keyboard.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.greggdjs.keyboard.R
import com.greggdjs.keyboard.SettingsActivity
import com.greggdjs.keyboard.engine.GreggEngineProvider
import com.greggdjs.keyboard.engine.GreggRecognitionEngine.ShiftState
import com.greggdjs.keyboard.engine.RawStroke
import com.greggdjs.keyboard.engine.RecognitionCandidate
import com.greggdjs.keyboard.engine.RecognitionResult
import com.greggdjs.keyboard.prefs.KeyboardPreferences
import kotlin.math.abs

/**
 * Shared UI controller for the Gboard-modeled Gregg Shorthand (Diamond Jubilee Series)
 * Handwriting Keyboard.
 *
 * Used identically inside:
 *  - [com.greggdjs.keyboard.ime.GreggHandwritingImeService] (system-wide Android keyboard)
 *  - [com.greggdjs.keyboard.MainActivity] (in-app interactive shorthand sandbox & inspector)
 */
class GreggKeyboardViewController(
    private val context: Context,
    private val hostCallbacks: HostCallbacks
) : GreggHandwritingCanvasView.Listener {

    interface HostCallbacks {
        fun onComposingPreviewChanged(previewText: String)
        fun onCommitText(text: String, appendSpace: Boolean)
        fun onCommitSymbol(symbol: String)
        fun onBackspaceText()
        fun onMoveCursor(deltaChars: Int)
        fun onEnterAction()
        fun onSwitchInputMethod()
        fun shouldAutoCapitalizeNow(): Boolean
        fun onRecognitionInspected(result: RecognitionResult?) {}
    }

    private val themedContext: Context = ContextThemeWrapper(context, R.style.Theme_GreggDjsKeyboard)
    val prefs = KeyboardPreferences(context)
    val rootView: View = LayoutInflater.from(themedContext).inflate(R.layout.view_gregg_keyboard, null, false)

    private val candidateContainer: LinearLayout = rootView.findViewById(R.id.candidateContainer)
    private val candidateScroll: HorizontalScrollView = rootView.findViewById(R.id.candidateScroll)
    private val gstPillView: TextView = rootView.findViewById(R.id.tvGstPill)
    private val statusBannerView: TextView = rootView.findViewById(R.id.tvAnalyticalDetail)
    private val canvasView: GreggHandwritingCanvasView = rootView.findViewById(R.id.handwritingCanvas)
    private val symbolsOverlay: ViewGroup = rootView.findViewById(R.id.symbolsPanel)

    private val btnUndoStroke: View = rootView.findViewById(R.id.btnUndoStroke)
    private val btnClearPad: View = rootView.findViewById(R.id.btnClearPad)
    private val btnSettings: View = rootView.findViewById(R.id.btnKeyboardSettings)

    private val btnSymbolsToggle: Button = rootView.findViewById(R.id.btnSymbols)
    private val btnGlobe: View = rootView.findViewById(R.id.btnGlobe)
    private val btnShift: Button = rootView.findViewById(R.id.btnShift)
    private val btnSpace: Button = rootView.findViewById(R.id.btnSpacebar)
    private val btnPeriod: Button = rootView.findViewById(R.id.btnPeriod)
    private val btnBackspace: View = rootView.findViewById(R.id.btnBackspace)
    private val btnEnter: Button = rootView.findViewById(R.id.btnEnter)

    private var shiftState: ShiftState = ShiftState.LOWER
    private var lastShiftTapMs: Long = 0L
    private var lastSpaceTapMs: Long = 0L
    private var isSymbolsVisible = false
    private var isDetailBannerExpanded = false

    private var currentResult: RecognitionResult? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var isBackspaceHeld = false
    private val backspaceRepeatRunnable = object : Runnable {
        override fun run() {
            if (!isBackspaceHeld) return
            performHaptic()
            hostCallbacks.onBackspaceText()
            mainHandler.postDelayed(this, 65L)
        }
    }

    init {
        canvasView.listener = this
        applyPreferences()
        bindToolbarAndKeys()
        populateSymbolsGrid()
        GreggEngineProvider.ensureLoadedAsync(context) {
            renderIdlePromptStrip()
        }
        syncAutoCapitalizeState()
        renderIdlePromptStrip()
    }

    fun applyPreferences() {
        canvasView.autoCommitDelayMs = prefs.autoCommitDelayMs
        canvasView.strokeScaleMultiplier = prefs.strokeScaleMultiplier
        canvasView.setInkStrokeWidthDp(prefs.inkStrokeWidthDp)
        gstPillView.visibility = if (prefs.showStrokeBreakdown) View.VISIBLE else View.GONE
    }

    fun setEnterActionLabel(label: String) {
        btnEnter.text = label
    }

    fun setGhostPracticeOutline(gst: String?, label: String?) {
        if (isSymbolsVisible) toggleSymbolsLayer(false)
        canvasView.clearInk(animateFade = false)
        canvasView.setGhostTraceOutline(gst, label)
    }

    fun resetStateOnStartInput() {
        applyPreferences()
        canvasView.clearInk(animateFade = false)
        currentResult = null
        syncAutoCapitalizeState()
        renderIdlePromptStrip()
    }

    fun syncAutoCapitalizeState() {
        if (shiftState == ShiftState.CAPS_LOCK) return
        shiftState = if (prefs.autoCapitalize && hostCallbacks.shouldAutoCapitalizeNow()) {
            ShiftState.SHIFT_ONCE
        } else {
            ShiftState.LOWER
        }
        updateShiftButtonAppearance()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindToolbarAndKeys() {
        gstPillView.setOnClickListener {
            performHaptic()
            isDetailBannerExpanded = !isDetailBannerExpanded
            updateDetailBanner()
        }

        btnUndoStroke.setOnClickListener {
            performHaptic()
            if (canvasView.hasUncommittedInk) {
                canvasView.undoLastStroke()
            }
        }

        btnClearPad.setOnClickListener {
            performHaptic()
            clearCurrentWriting()
        }

        btnSettings.setOnClickListener {
            performHaptic()
            val intent = Intent(context, SettingsActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        btnSymbolsToggle.setOnClickListener {
            performHaptic()
            commitPrimaryIfPending()
            toggleSymbolsLayer(!isSymbolsVisible)
        }

        btnGlobe.setOnClickListener {
            performHaptic()
            commitPrimaryIfPending()
            hostCallbacks.onSwitchInputMethod()
        }

        btnShift.setOnClickListener {
            performHaptic()
            val now = System.currentTimeMillis()
            shiftState = when {
                shiftState == ShiftState.CAPS_LOCK -> ShiftState.LOWER
                shiftState == ShiftState.SHIFT_ONCE && (now - lastShiftTapMs) < 380L -> ShiftState.CAPS_LOCK
                shiftState == ShiftState.SHIFT_ONCE -> ShiftState.LOWER
                else -> ShiftState.SHIFT_ONCE
            }
            lastShiftTapMs = now
            updateShiftButtonAppearance()
            // Re-run recognition casing if strokes are currently on pad
            if (canvasView.hasUncommittedInk) {
                onStrokesUpdated(
                    canvasView.getCurrentStrokes(),
                    canvasView.baselineY,
                    canvasView.referenceUnitPx
                )
            }
        }

        btnPeriod.setOnClickListener {
            performHaptic()
            commitPrimaryIfPending(suppressSpace = true)
            hostCallbacks.onCommitSymbol(". ")
            syncAutoCapitalizeState()
        }

        btnPeriod.setOnLongClickListener {
            performHaptic()
            commitPrimaryIfPending(suppressSpace = true)
            showQuickPunctuationCandidates()
            true
        }

        // Gboard Spacebar: tap commits pending word or inserts space (double-tap -> ". "),
        // horizontal swipe scrubs text cursor left/right!
        var spaceStartX = 0f
        var spaceScrubCarry = 0f
        var isSpaceScrubbing = false
        val scrubStepPx = 18f * context.resources.displayMetrics.density

        btnSpace.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    spaceStartX = ev.x
                    spaceScrubCarry = 0f
                    isSpaceScrubbing = false
                    btnSpace.isPressed = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - spaceStartX
                    if (!isSpaceScrubbing && abs(dx) > scrubStepPx && !canvasView.hasUncommittedInk) {
                        isSpaceScrubbing = true
                        spaceStartX = ev.x
                    }
                    if (isSpaceScrubbing) {
                        spaceScrubCarry += (ev.x - spaceStartX)
                        spaceStartX = ev.x
                        val steps = (spaceScrubCarry / scrubStepPx).toInt()
                        if (steps != 0) {
                            hostCallbacks.onMoveCursor(steps)
                            spaceScrubCarry -= steps * scrubStepPx
                            performHaptic()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    btnSpace.isPressed = false
                    if (!isSpaceScrubbing) {
                        performHaptic()
                        handleSpacebarTap()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    btnSpace.isPressed = false
                    true
                }
                else -> false
            }
        }

        // Gboard Backspace: clears uncommitted ink first, or repeats character delete when held!
        btnBackspace.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    btnBackspace.isPressed = true
                    performHaptic()
                    if (canvasView.hasUncommittedInk) {
                        clearCurrentWriting()
                    } else {
                        hostCallbacks.onBackspaceText()
                        isBackspaceHeld = true
                        mainHandler.postDelayed(backspaceRepeatRunnable, 380L)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    btnBackspace.isPressed = false
                    isBackspaceHeld = false
                    mainHandler.removeCallbacks(backspaceRepeatRunnable)
                    syncAutoCapitalizeState()
                    true
                }
                else -> false
            }
        }

        btnEnter.setOnClickListener {
            performHaptic()
            commitPrimaryIfPending(suppressSpace = true)
            hostCallbacks.onEnterAction()
            syncAutoCapitalizeState()
        }
    }

    private fun handleSpacebarTap() {
        if (canvasView.hasUncommittedInk) {
            commitPrimaryIfPending()
            return
        }
        val now = System.currentTimeMillis()
        if (prefs.doubleSpacePeriod && (now - lastSpaceTapMs) < 340L) {
            lastSpaceTapMs = 0L
            hostCallbacks.onBackspaceText()
            hostCallbacks.onCommitSymbol(". ")
            syncAutoCapitalizeState()
        } else {
            lastSpaceTapMs = now
            hostCallbacks.onCommitSymbol(" ")
            syncAutoCapitalizeState()
        }
    }

    override fun onStrokesUpdated(
        strokes: List<RawStroke>,
        baselineY: Float,
        referenceUnitPx: Float
    ) {
        if (strokes.isEmpty()) {
            currentResult = null
            hostCallbacks.onComposingPreviewChanged("")
            hostCallbacks.onRecognitionInspected(null)
            renderIdlePromptStrip()
            return
        }

        val result = GreggEngineProvider.engine.recognizeStrokes(
            strokes = strokes,
            baselineY = baselineY,
            unitOverride = referenceUnitPx,
            shiftState = shiftState,
            maxCandidates = 12
        )
        currentResult = result
        val topWord = result.candidates.firstOrNull()?.text.orEmpty()
        hostCallbacks.onComposingPreviewChanged(topWord)
        hostCallbacks.onRecognitionInspected(result)
        renderCandidates(result)
    }

    override fun onDwellTimeoutCommit() {
        commitPrimaryIfPending()
    }

    private fun commitPrimaryIfPending(suppressSpace: Boolean = false) {
        if (!canvasView.hasUncommittedInk) return
        val best = currentResult?.candidates?.firstOrNull()
        if (best != null) {
            commitCandidate(best, suppressSpace = suppressSpace)
        } else {
            clearCurrentWriting()
        }
    }

    private fun commitCandidate(cand: RecognitionCandidate, suppressSpace: Boolean = false) {
        canvasView.clearInk(animateFade = true)
        currentResult = null
        hostCallbacks.onComposingPreviewChanged("")
        hostCallbacks.onCommitText(
            text = cand.text,
            appendSpace = prefs.autoSpaceAfterCommit && !suppressSpace
        )
        if (shiftState == ShiftState.SHIFT_ONCE) {
            shiftState = ShiftState.LOWER
            updateShiftButtonAppearance()
        }
        syncAutoCapitalizeState()
        renderPostCommitPunctuationStrip(cand)
    }

    private fun clearCurrentWriting() {
        canvasView.clearInk(animateFade = false)
        currentResult = null
        hostCallbacks.onComposingPreviewChanged("")
        hostCallbacks.onRecognitionInspected(null)
        renderIdlePromptStrip()
    }

    private fun renderIdlePromptStrip() {
        candidateContainer.removeAllViews()
        val count = GreggEngineProvider.dictionary.entryCount
        gstPillView.text = if (count > 0) "DJS • ${count / 1000}k" else "Loading DJS…"
        statusBannerView.visibility = View.GONE

        val quickPunct = listOf(",", "?", "!", "'", "-", "\"")
        for (sym in quickPunct) {
            addChipToStrip(
                title = sym,
                subtitle = null,
                isPrimary = false
            ) {
                performHaptic()
                hostCallbacks.onCommitSymbol(sym)
            }
        }
    }

    private fun renderPostCommitPunctuationStrip(committed: RecognitionCandidate) {
        candidateContainer.removeAllViews()
        gstPillView.text = committed.matchedGst
        if (isDetailBannerExpanded) {
            statusBannerView.text = "${committed.text}: ${committed.explanation}"
            statusBannerView.visibility = View.VISIBLE
        } else {
            statusBannerView.visibility = View.GONE
        }

        for (sym in listOf(",", ".", "?", "!", ";", ":")) {
            addChipToStrip(sym, null, isPrimary = false) {
                performHaptic()
                hostCallbacks.onCommitSymbol("$sym ")
                syncAutoCapitalizeState()
            }
        }
    }

    private fun showQuickPunctuationCandidates() {
        candidateContainer.removeAllViews()
        for (sym in listOf(".", ",", "?", "!", ";", ":", "'", "\"", "-", "(", ")", "/")) {
            addChipToStrip(sym, null, isPrimary = false) {
                performHaptic()
                hostCallbacks.onCommitSymbol(sym)
            }
        }
    }

    private fun renderCandidates(result: RecognitionResult) {
        candidateContainer.removeAllViews()
        candidateScroll.scrollTo(0, 0)

        gstPillView.text = result.primaryGst.ifEmpty { "…" }
        updateDetailBanner()

        for ((index, cand) in result.candidates.withIndex()) {
            val badge = if (prefs.showStrokeBreakdown) cand.source.badge else null
            addChipToStrip(
                title = cand.text,
                subtitle = badge,
                isPrimary = (index == 0)
            ) {
                performHaptic()
                commitCandidate(cand)
            }
        }
    }

    private fun updateDetailBanner() {
        val res = currentResult
        if (!isDetailBannerExpanded || res == null || res.candidates.isEmpty()) {
            statusBannerView.visibility = View.GONE
            return
        }
        val top = res.candidates.first()
        val segs = res.outlineHypotheses.firstOrNull()?.segmentBreakdown?.joinToString(" → ").orEmpty()
        statusBannerView.text = "${top.explanation}  |  Strokes: $segs"
        statusBannerView.visibility = View.VISIBLE
    }

    private fun addChipToStrip(
        title: String,
        subtitle: String?,
        isPrimary: Boolean,
        onClick: () -> Unit
    ) {
        val chipView = LayoutInflater.from(context)
            .inflate(R.layout.item_candidate_chip, candidateContainer, false)
        val tvWord: TextView = chipView.findViewById(R.id.tvCandidateWord)
        val tvBadge: TextView = chipView.findViewById(R.id.tvCandidateBadge)

        tvWord.text = title
        tvWord.setTextColor(
            ContextCompat.getColor(
                context,
                if (isPrimary) R.color.gboard_candidate_primary else R.color.gboard_key_text
            )
        )
        tvWord.paint.isFakeBoldText = isPrimary

        if (subtitle.isNullOrEmpty()) {
            tvBadge.visibility = View.GONE
        } else {
            tvBadge.text = subtitle
            tvBadge.visibility = View.VISIBLE
        }

        if (isPrimary) {
            chipView.setBackgroundResource(R.drawable.bg_candidate_primary)
        } else {
            chipView.setBackgroundResource(R.drawable.bg_candidate_normal)
        }

        chipView.setOnClickListener { onClick() }
        candidateContainer.addView(chipView)
    }

    private fun toggleSymbolsLayer(show: Boolean) {
        isSymbolsVisible = show
        symbolsOverlay.visibility = if (show) View.VISIBLE else View.GONE
        canvasView.visibility = if (show) View.INVISIBLE else View.VISIBLE
        btnSymbolsToggle.text = if (show) "DJS" else "?123"
    }

    private fun populateSymbolsGrid() {
        val rows = listOf(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
            listOf("@", "#", "$", "%", "&", "-", "+", "(", ")", "/"),
            listOf("*", "\"", "'", ":", ";", "!", "?", ",", ".", "=")
        )
        symbolsOverlay.removeAllViews()
        val density = context.resources.displayMetrics.density
        for (row in rows) {
            val rowLayout = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            }
            for (sym in row) {
                val btn = Button(themedContext).apply {
                    text = sym
                    isAllCaps = false
                    textSize = 16f
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = 0
                    setPadding(0, 0, 0, 0)
                    setTextColor(ContextCompat.getColor(themedContext, R.color.gboard_key_text))
                    setBackgroundResource(R.drawable.bg_gboard_key)
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        1f
                    ).apply {
                        val m = (2.5f * density).toInt()
                        setMargins(m, m, m, m)
                    }
                    setOnClickListener {
                        performHaptic()
                        hostCallbacks.onCommitSymbol(sym)
                    }
                }
                rowLayout.addView(btn)
            }
            symbolsOverlay.addView(rowLayout)
        }
    }

    private fun updateShiftButtonAppearance() {
        when (shiftState) {
            ShiftState.LOWER -> {
                btnShift.text = "⇧"
                btnShift.alpha = 0.78f
            }
            ShiftState.SHIFT_ONCE -> {
                btnShift.text = "⬆"
                btnShift.alpha = 1.0f
            }
            ShiftState.CAPS_LOCK -> {
                btnShift.text = "⇪"
                btnShift.alpha = 1.0f
            }
        }
    }

    private fun performHaptic() {
        if (prefs.hapticFeedback) {
            rootView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }
}
