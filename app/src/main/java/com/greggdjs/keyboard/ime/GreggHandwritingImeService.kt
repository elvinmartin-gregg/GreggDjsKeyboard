package com.greggdjs.keyboard.ime

import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputMethodManager
import com.greggdjs.keyboard.engine.GreggEngineProvider
import com.greggdjs.keyboard.ui.GreggKeyboardViewController

/**
 * Android System InputMethodService modeled directly after the Gboard Handwriting Keyboard,
 * taking Gregg Shorthand (Diamond Jubilee Series) strokes.
 */
class GreggHandwritingImeService : InputMethodService(), GreggKeyboardViewController.HostCallbacks {

    private var controller: GreggKeyboardViewController? = null

    override fun onCreate() {
        super.onCreate()
        GreggEngineProvider.ensureLoadedAsync(applicationContext)
    }

    override fun onCreateInputView(): View {
        val ctrl = GreggKeyboardViewController(this, this)
        controller = ctrl
        updateEnterKeyForEditor(currentInputEditorInfo)
        return ctrl.rootView
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        updateEnterKeyForEditor(info)
        controller?.resetStateOnStartInput()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        currentInputConnection?.finishComposingText()
        super.onFinishInputView(finishingInput)
    }

    private fun updateEnterKeyForEditor(info: EditorInfo?) {
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noEnterAction = ((info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val label = if (noEnterAction) {
            "↵"
        } else {
            when (action) {
                EditorInfo.IME_ACTION_SEARCH -> "🔍"
                EditorInfo.IME_ACTION_GO -> "Go"
                EditorInfo.IME_ACTION_SEND -> "➤"
                EditorInfo.IME_ACTION_NEXT -> "⇥"
                EditorInfo.IME_ACTION_DONE -> "✓"
                else -> "↵"
            }
        }
        controller?.setEnterActionLabel(label)
    }

    override fun onComposingPreviewChanged(previewText: String) {
        val ic = currentInputConnection ?: return
        if (previewText.isEmpty()) {
            ic.setComposingText("", 1)
        } else {
            val prefix = if (needsLeadingSpaceBeforeWord()) " " else ""
            ic.setComposingText(prefix + previewText, 1)
        }
    }

    override fun onCommitText(text: String, appendSpace: Boolean) {
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        val leading = if (needsLeadingSpaceBeforeWord()) " " else ""
        val trailing = if (appendSpace) " " else ""
        ic.commitText(leading + text + trailing, 1)
        ic.endBatchEdit()
    }

    override fun onCommitSymbol(symbol: String) {
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        ic.finishComposingText()
        // If user just auto-spaced after a word and taps punctuation (,.?!;:), trim the extra space!
        if (symbol.isNotEmpty() && symbol.first() in ",.?!;:") {
            val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
            if (before.endsWith(" ") && before.length == 2 && !before[0].isWhitespace()) {
                ic.deleteSurroundingText(1, 0)
            }
        }
        ic.commitText(symbol, 1)
        ic.endBatchEdit()
    }

    override fun onBackspaceText() {
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
    }

    override fun onMoveCursor(deltaChars: Int) {
        val ic = currentInputConnection ?: return
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
        if (extracted != null) {
            val len = extracted.text?.length ?: 0
            val target = (extracted.selectionEnd + deltaChars).coerceIn(0, len)
            ic.setSelection(target, target)
        } else {
            val key = if (deltaChars < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            repeat(kotlin.math.abs(deltaChars)) {
                sendDownUpKeyEvents(key)
            }
        }
    }

    override fun onEnterAction() {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noEnterAction = ((info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (!noEnterAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            if (!ic.performEditorAction(action)) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            }
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }

    override fun onSwitchInputMethod() {
        val switched = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            switchToNextInputMethod(false)
        } else {
            false
        }
        if (!switched) {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showInputMethodPicker()
        }
    }

    override fun shouldAutoCapitalizeNow(): Boolean {
        val info = currentInputEditorInfo ?: return true
        val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
        if (inputClass != InputType.TYPE_CLASS_TEXT) return false
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        if (variation == InputType.TYPE_TEXT_VARIATION_URI ||
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        ) {
            return false
        }
        val ic = currentInputConnection ?: return true
        val before = ic.getTextBeforeCursor(3, 0)?.toString() ?: return true
        if (before.isEmpty()) return true
        val trimmed = before.trimEnd(' ')
        if (trimmed.isEmpty()) return true
        val lastChar = trimmed.last()
        return lastChar == '.' || lastChar == '!' || lastChar == '?' || lastChar == '\n'
    }

    private fun needsLeadingSpaceBeforeWord(): Boolean {
        val ic = currentInputConnection ?: return false
        val before = ic.getTextBeforeCursor(1, 0)?.toString().orEmpty()
        if (before.isEmpty()) return false
        val c = before.last()
        return !c.isWhitespace() && c != '(' && c != '[' && c != '"' && c != '\'' && c != '-' && c != '/'
    }
}
