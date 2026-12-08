package com.greggdjs.keyboard

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.tabs.TabLayout
import com.greggdjs.keyboard.engine.DjsDictionaryRepository
import com.greggdjs.keyboard.engine.GreggEngineProvider
import com.greggdjs.keyboard.engine.RecognitionResult
import com.greggdjs.keyboard.ui.GreggKeyboardViewController
import com.greggdjs.keyboard.ui.GreggOutlinePreviewView

/**
 * Companion Setup, Live Shorthand Sandbox, 35,828-Word Diamond Jubilee Dictionary Browser,
 * and Student's Manual Reference App.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var tabLayout: TabLayout
    private lateinit var panelSandbox: View
    private lateinit var panelDictionary: View
    private lateinit var panelManual: View

    private lateinit var tvImeStatus: TextView
    private lateinit var btnEnableIme: Button
    private lateinit var btnSelectIme: Button
    private lateinit var btnOpenSettings: Button

    private lateinit var etSandboxOutput: EditText
    private lateinit var tvInspectorSummary: TextView
    private lateinit var btnClearGhost: Button
    private lateinit var sandboxKeyboardHost: FrameLayout
    private var sandboxController: GreggKeyboardViewController? = null

    private lateinit var etDictSearch: EditText
    private lateinit var tvDictCount: TextView
    private lateinit var rvDictionary: RecyclerView
    private val dictAdapter = DictionaryAdapter { entry ->
        // Load clicked dictionary word onto the Sandbox handwriting pad as a ghost trace!
        tabLayout.getTabAt(0)?.select()
        sandboxController?.setGhostPracticeOutline(entry.variantGst.ifEmpty { entry.canonicalGst }, entry.word)
        btnClearGhost.visibility = View.VISIBLE
        tvInspectorSummary.text =
            "Tracing '${entry.word}' — GST: ${entry.variantGst.ifEmpty { entry.canonicalGst }} (Draw over the faint outline!)"
    }

    private lateinit var manualSectionsContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tabLayout = findViewById(R.id.tabLayout)
        panelSandbox = findViewById(R.id.panelSandbox)
        panelDictionary = findViewById(R.id.panelDictionary)
        panelManual = findViewById(R.id.panelManual)

        tvImeStatus = findViewById(R.id.tvImeStatus)
        btnEnableIme = findViewById(R.id.btnEnableIme)
        btnSelectIme = findViewById(R.id.btnSelectIme)
        btnOpenSettings = findViewById(R.id.btnOpenSettings)

        etSandboxOutput = findViewById(R.id.etSandboxOutput)
        tvInspectorSummary = findViewById(R.id.tvInspectorSummary)
        btnClearGhost = findViewById(R.id.btnClearGhost)
        sandboxKeyboardHost = findViewById(R.id.sandboxKeyboardHost)

        etDictSearch = findViewById(R.id.etDictSearch)
        tvDictCount = findViewById(R.id.tvDictCount)
        rvDictionary = findViewById(R.id.rvDictionary)
        manualSectionsContainer = findViewById(R.id.manualSectionsContainer)

        setupTabs()
        setupImeOnboardingButtons()
        setupEmbeddedSandboxKeyboard()
        setupDictionaryExplorer()
        populateManualReferenceGuide()

        GreggEngineProvider.ensureLoadedAsync(this) {
            tvDictCount.text =
                "In-Memory Diamond Jubilee Dictionary: ${GreggEngineProvider.dictionary.entryCount} outlines loaded"
            refreshDictionarySearch(etDictSearch.text?.toString().orEmpty())
        }
    }

    override fun onResume() {
        super.onResume()
        updateImeEnabledBanner()
        sandboxController?.applyPreferences()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateImeEnabledBanner()
    }

    private fun setupTabs() {
        tabLayout.addTab(tabLayout.newTab().setText("Setup & Pad"))
        tabLayout.addTab(tabLayout.newTab().setText("DJS Dictionary"))
        tabLayout.addTab(tabLayout.newTab().setText("DJS Manual"))

        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                panelSandbox.visibility = if (tab.position == 0) View.VISIBLE else View.GONE
                panelDictionary.visibility = if (tab.position == 1) View.VISIBLE else View.GONE
                panelManual.visibility = if (tab.position == 2) View.VISIBLE else View.GONE
            }

            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })
    }

    private fun setupImeOnboardingButtons() {
        btnEnableIme.setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        btnSelectIme.setOnClickListener {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showInputMethodPicker()
        }
        btnOpenSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        btnClearGhost.setOnClickListener {
            sandboxController?.setGhostPracticeOutline(null, null)
            btnClearGhost.visibility = View.GONE
            tvInspectorSummary.text = getString(R.string.inspector_ready_prompt)
        }
    }

    private fun updateImeEnabledBanner() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val enabled = imm?.enabledInputMethodList?.any { it.packageName == packageName } == true
        val defaultIme = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            .orEmpty()
        val isActive = defaultIme.startsWith("$packageName/")

        tvImeStatus.text = when {
            isActive -> "✓ Gregg DJS Handwriting Keyboard is enabled & active system-wide"
            enabled -> "Almost ready: Tap '2. Select Keyboard' to switch to Gregg DJS"
            else -> "Setup: Tap '1. Enable in Settings', then '2. Select Keyboard' (or practice below!)"
        }
    }

    private fun setupEmbeddedSandboxKeyboard() {
        // Prevent system soft keyboard from covering our embedded live sandbox keyboard
        etSandboxOutput.showSoftInputOnFocus = false

        val ctrl = GreggKeyboardViewController(
            this,
            object : GreggKeyboardViewController.HostCallbacks {
                override fun onComposingPreviewChanged(previewText: String) {
                    // Live status reflected in inspector card
                }

                override fun onCommitText(text: String, appendSpace: Boolean) {
                    val ed = etSandboxOutput.text ?: return
                    val pos = etSandboxOutput.selectionEnd.coerceAtLeast(0)
                    val needLead = pos > 0 && !ed[pos - 1].isWhitespace()
                    val insert = buildString {
                        if (needLead) append(' ')
                        append(text)
                        if (appendSpace) append(' ')
                    }
                    ed.insert(pos, insert)
                }

                override fun onCommitSymbol(symbol: String) {
                    val ed = etSandboxOutput.text ?: return
                    var pos = etSandboxOutput.selectionEnd.coerceAtLeast(0)
                    if (symbol.isNotEmpty() && symbol.first() in ",.?!;:" &&
                        pos >= 2 && ed[pos - 1] == ' ' && !ed[pos - 2].isWhitespace()
                    ) {
                        ed.delete(pos - 1, pos)
                        pos--
                    }
                    ed.insert(pos, symbol)
                }

                override fun onBackspaceText() {
                    val ed = etSandboxOutput.text ?: return
                    val start = etSandboxOutput.selectionStart
                    val end = etSandboxOutput.selectionEnd
                    if (start != end && start >= 0 && end >= 0) {
                        ed.delete(minOf(start, end), maxOf(start, end))
                    } else if (end > 0) {
                        ed.delete(end - 1, end)
                    }
                }

                override fun onMoveCursor(deltaChars: Int) {
                    val len = etSandboxOutput.text?.length ?: 0
                    val next = (etSandboxOutput.selectionEnd + deltaChars).coerceIn(0, len)
                    etSandboxOutput.setSelection(next)
                }

                override fun onEnterAction() {
                    onCommitSymbol("\n")
                }

                override fun onSwitchInputMethod() {
                    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.showInputMethodPicker()
                }

                override fun shouldAutoCapitalizeNow(): Boolean {
                    val txt = etSandboxOutput.text?.toString().orEmpty()
                    val pos = etSandboxOutput.selectionEnd.coerceAtLeast(0).coerceAtMost(txt.length)
                    val before = txt.substring(0, pos).trimEnd(' ')
                    return before.isEmpty() || before.last() in ".!?\n"
                }

                override fun onRecognitionInspected(result: RecognitionResult?) {
                    if (result == null || result.candidates.isEmpty()) {
                        tvInspectorSummary.text = getString(R.string.inspector_ready_prompt)
                        return
                    }
                    val top = result.candidates.first()
                    val hyp = result.outlineHypotheses.firstOrNull()
                    val breakdown = hyp?.segmentBreakdown?.joinToString(" → ").orEmpty()
                    val runnersUp = result.candidates.drop(1).take(4)
                        .joinToString(", ") { "${it.text} [${it.source.badge}]" }
                    tvInspectorSummary.text = buildString {
                        append("Top Match: \"${top.text}\" (${top.explanation})\n")
                        append("Strokes (${result.primaryGst}): $breakdown")
                        if (runnersUp.isNotEmpty()) {
                            append("\nAlternatives: $runnersUp")
                        }
                    }
                }
            }
        )
        sandboxController = ctrl
        sandboxKeyboardHost.removeAllViews()
        sandboxKeyboardHost.addView(ctrl.rootView)
    }

    private fun setupDictionaryExplorer() {
        rvDictionary.layoutManager = LinearLayoutManager(this)
        rvDictionary.adapter = dictAdapter

        etDictSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshDictionarySearch(s?.toString().orEmpty())
            }

            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun refreshDictionarySearch(query: String) {
        if (!GreggEngineProvider.dictionary.isLoaded) return
        val results = GreggEngineProvider.dictionary.searchDictionary(query, maxResults = 80)
        dictAdapter.submitList(results)
    }

    private fun populateManualReferenceGuide() {
        manualSectionsContainer.removeAllViews()

        data class RefCard(val title: String, val subtitle: String, val examples: List<Pair<String, String>>)

        val sections = listOf(
            RefCard(
                title = "1. Straight Strokes & Proportional Lengths (DJS Ch. 1)",
                subtitle = "Short vs. medium vs. long blended straight strokes on 3 directional axes:",
                examples = listOf(
                    "n (in / not)" to "n",
                    "m (am)" to "m",
                    "mn (men/mem)" to "mn",
                    "t (at / it / to)" to "t",
                    "d (would)" to "d",
                    "td (-ted/-ded)" to "td",
                    "sh (shall)" to "sh",
                    "ch (which)" to "ch",
                    "j (jay)" to "j",
                    "ng (-ng)" to "ng",
                    "nk (-nk)" to "nk"
                )
            ),
            RefCard(
                title = "2. Elliptical Curves (k/g, r/l, s/p/b, s/f/v, th)",
                subtitle = "Derived from the 60-degree Gregg master ellipse:",
                examples = listOf(
                    "k (can)" to "k",
                    "g (good)" to "g",
                    "r (are / our)" to "r",
                    "l (will / well)" to "l",
                    "p (put)" to "p",
                    "b (be / by)" to "b",
                    "f (for)" to "f",
                    "v (have)" to "v",
                    "s (is / his)" to "s",
                    "th (the)" to "^th"
                )
            ),
            RefCard(
                title = "3. Vowel Circles, Hooks & Diphthongs",
                subtitle = "Tiny circle (e/i), large circle (a), indented circle (long i), upward hook (o), downward hook (oo/u):",
                examples = listOf(
                    "e (we)" to "e",
                    "^e (with - above line)" to "^e",
                    "a (I)" to "a",
                    "i (why - indented)" to "i",
                    "o (of)" to "o",
                    "^o (over - above line)" to "^o",
                    "u (you / your)" to "u",
                    "^u (under - above line)" to "^u",
                    "a-u (out / how)" to "a-u",
                    "t-i-m (time)" to "t-i-m"
                )
            ),
            RefCard(
                title = "4. Diamond Jubilee Consonant Blends",
                subtitle = "Rounded angle-eliminating curves combining frequent consonant pairs:",
                examples = listOf(
                    "tn (ten / den)" to "tn",
                    "tm (tem / dem)" to "tm",
                    "nt (and / end)" to "nt",
                    "mt (mt / md)" to "mt",
                    "df (def / dev / div)" to "df",
                    "jnt (gent / pend)" to "jnt",
                    "rd (-rd raised end)" to "h-a-rd",
                    "ld (-ld raised end)" to "k-o-ld"
                )
            ),
            RefCard(
                title = "5. Disjoined Prefixes, Endings & Intersections",
                subtitle = "Lift stylus briefly for disjoined word-beginnings (/), endings (/), dots (h), or intersections (-/-):",
                examples = listOf(
                    "ability (a-b/l)" to "a-b/l",
                    "classification (k-l-a-s/f)" to "k-l-a-s/f",
                    "medical (m-e-d/k)" to "m-e-d/k",
                    "friendship (f-r-e-nt/sh)" to "f-r-e-nt/sh",
                    "supervisor (s/v-i-s-r)" to "s/v-i-s-r",
                    "morning (mn-h)" to "mn-h",
                    "quantity (k-/-t)" to "k-/-t",
                    "government (g-v-m)" to "g-v-m"
                )
            )
        )

        val inflater = LayoutInflater.from(this)
        for (sec in sections) {
            val card = inflater.inflate(R.layout.item_manual_section, manualSectionsContainer, false)
            card.findViewById<TextView>(R.id.tvSectionTitle).text = sec.title
            card.findViewById<TextView>(R.id.tvSectionSubtitle).text = sec.subtitle
            val listHost = card.findViewById<LinearLayout>(R.id.sectionItemsContainer)

            for ((label, gst) in sec.examples) {
                val row = inflater.inflate(R.layout.item_dictionary_entry, listHost, false)
                row.findViewById<TextView>(R.id.tvEntryWord).text = label
                row.findViewById<TextView>(R.id.tvEntryGst).text = "GST: $gst"
                row.findViewById<TextView>(R.id.tvEntryTag).text = "Tap to Trace"
                row.findViewById<GreggOutlinePreviewView>(R.id.outlinePreview).setOutlineGst(gst)
                row.setOnClickListener {
                    tabLayout.getTabAt(0)?.select()
                    sandboxController?.setGhostPracticeOutline(gst, label)
                    btnClearGhost.visibility = View.VISIBLE
                    tvInspectorSummary.text = "Tracing '$label' — GST: $gst"
                }
                listHost.addView(row)
            }
            manualSectionsContainer.addView(card)
        }
    }

    private class DictionaryAdapter(
        private val onItemClick: (DjsDictionaryRepository.DictEntry) -> Unit
    ) : RecyclerView.Adapter<DictionaryAdapter.VH>() {

        private var items: List<DjsDictionaryRepository.DictEntry> = emptyList()

        fun submitList(newItems: List<DjsDictionaryRepository.DictEntry>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_dictionary_entry, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val entry = items[position]
            holder.tvWord.text = entry.word
            holder.tvGst.text = "GST: ${entry.variantGst.ifEmpty { entry.canonicalGst }}"
            holder.tvTag.text = when (entry.tag) {
                'B' -> "DJS Brief Form • Trace"
                'P' -> "DJS Phrase • Trace"
                else -> "DJS Dictionary • Trace"
            }
            holder.preview.setOutlineGst(entry.variantGst.ifEmpty { entry.canonicalGst })
            holder.itemView.setOnClickListener { onItemClick(entry) }
        }

        override fun getItemCount(): Int = items.size

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val tvWord: TextView = v.findViewById(R.id.tvEntryWord)
            val tvGst: TextView = v.findViewById(R.id.tvEntryGst)
            val tvTag: TextView = v.findViewById(R.id.tvEntryTag)
            val preview: GreggOutlinePreviewView = v.findViewById(R.id.outlinePreview)
        }
    }
}
