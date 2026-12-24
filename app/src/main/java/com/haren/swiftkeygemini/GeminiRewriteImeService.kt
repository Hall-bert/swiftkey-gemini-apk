package com.haren.swiftkeygemini

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GeminiRewriteImeService : InputMethodService() {

    private data class ModeOption(
        val mode: GeminiClient.Mode,
        val label: String,
        val defaultChecked: Boolean
    )

    private val allModes = listOf(
        ModeOption(GeminiClient.Mode.FIX, "Correggi", true),
        ModeOption(GeminiClient.Mode.BETTER, "Scrivi meglio", true),
        ModeOption(GeminiClient.Mode.SUMMARY, "Riassumi", true),
        ModeOption(GeminiClient.Mode.PRO, "Professionale", false),
        ModeOption(GeminiClient.Mode.SHORTER, "Più corto", false),
        ModeOption(GeminiClient.Mode.POLITE, "Gentile", false),
        ModeOption(GeminiClient.Mode.EXPAND, "Espandi", false),
        ModeOption(GeminiClient.Mode.BULLETS, "Elenco", false),
        ModeOption(GeminiClient.Mode.TRANSLATE_EN, "EN", false),
        ModeOption(GeminiClient.Mode.TRANSLATE_IT, "IT", false)
    )

    private val serviceJob: Job = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var progressBar: ProgressBar? = null
    private var tvStatus: TextView? = null
    private var tvPreview: TextView? = null
    private var pickerPanel: LinearLayout? = null
    private var checkboxList: LinearLayout? = null
    private var chipsContainer: LinearLayout? = null
    private var btnReplace: Button? = null
    private var btnCopy: Button? = null
    private var btnSwitchBack: Button? = null
    private var btnTogglePicker: Button? = null

    private var sourceText: String = ""
    private var hadSelection: Boolean = false
    private var rewrittenText: String? = null
    private var isSensitiveField: Boolean = false
    private var isLoading: Boolean = false

    override fun onCreateInputView(): View {
        val view = layoutInflater.inflate(R.layout.ime_gemini_rewrite, null)

        progressBar = view.findViewById(R.id.imeProgress)
        tvStatus = view.findViewById(R.id.tvImeStatus)
        tvPreview = view.findViewById(R.id.tvImePreview)
        pickerPanel = view.findViewById(R.id.imePickerPanel)
        checkboxList = view.findViewById(R.id.imeCheckboxList)
        chipsContainer = view.findViewById(R.id.imeChipsContainer)
        btnReplace = view.findViewById(R.id.btnImeReplace)
        btnCopy = view.findViewById(R.id.btnImeCopy)
        btnSwitchBack = view.findViewById(R.id.btnImeSwitchBack)
        btnTogglePicker = view.findViewById(R.id.btnImeTogglePicker)

        btnTogglePicker?.setOnClickListener {
            val isVisible = pickerPanel?.visibility == View.VISIBLE
            pickerPanel?.visibility = if (isVisible) View.GONE else View.VISIBLE
            btnTogglePicker?.text = if (isVisible) "Pulsanti ▾" else "Chiudi ▴"
        }

        view.findViewById<Button>(R.id.btnImeResetModes)?.setOnClickListener {
            val defaults = allModes.filter { it.defaultChecked }.map { it.mode.name }.toSet()
            saveSelectedModes(defaults)
            rebuildCheckboxList()
            rebuildChipsBar()
            setStatus("Pulsanti ripristinati")
        }

        rebuildCheckboxList()
        rebuildChipsBar()

        btnCopy?.setOnClickListener {
            val textToCopy = rewrittenText ?: sourceText
            if (textToCopy.isBlank()) {
                setStatus("Nessun testo da copiare")
                return@setOnClickListener
            }
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Gemini Rewrite", textToCopy))
            setStatus("Copiato negli appunti")
        }

        btnReplace?.setOnClickListener {
            applyReplacementAndReturn()
        }

        btnSwitchBack?.setOnClickListener {
            switchToPreviousKeyboard()
        }

        updateActionButtons()
        return view
    }

    private fun prefs() = getSharedPreferences("gemini_ime_modes", Context.MODE_PRIVATE)

    private fun getSelectedModes(): MutableSet<String> {
        val saved = prefs().getStringSet("enabled_modes", null)
        if (saved == null) {
            return allModes.filter { it.defaultChecked }.map { it.mode.name }.toMutableSet()
        }
        return saved.toMutableSet()
    }

    private fun saveSelectedModes(modes: Set<String>) {
        prefs().edit().putStringSet("enabled_modes", modes.toSet()).apply()
    }

    private fun rebuildCheckboxList() {
        val container = checkboxList ?: return
        container.removeAllViews()
        val selected = getSelectedModes()

        for (option in allModes) {
            val cb = CheckBox(this).apply {
                text = option.label
                isChecked = selected.contains(option.mode.name)
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(dp(2), dp(1), dp(2), dp(1))
                setOnCheckedChangeListener { _, checked ->
                    val updated = getSelectedModes()
                    if (checked) {
                        updated.add(option.mode.name)
                    } else {
                        if (updated.size <= 1) {
                            isChecked = true
                            setStatus("Lascia almeno 1 pulsante attivo")
                            return@setOnCheckedChangeListener
                        }
                        updated.remove(option.mode.name)
                    }
                    saveSelectedModes(updated)
                    rebuildChipsBar()
                }
            }
            container.addView(cb)
        }
    }

    private fun rebuildChipsBar() {
        val container = chipsContainer ?: return
        container.removeAllViews()
        val selected = getSelectedModes()
        val activeOptions = allModes.filter { selected.contains(it.mode.name) }

        val columns = 3
        val rows = activeOptions.chunked(columns)
        rows.forEachIndexed { rowIndex, rowItems ->
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rowIndex > 0) topMargin = dp(4)
                }
            }

            for (col in 0 until columns) {
                if (col < rowItems.size) {
                    val option = rowItems[col]
                    val btn = Button(this).apply {
                        text = option.label
                        isAllCaps = false
                        gravity = Gravity.CENTER
                        maxLines = 1
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setBackgroundColor(Color.parseColor("#3A3A3C"))
                        minWidth = 0
                        minimumWidth = 0
                        minHeight = 0
                        minimumHeight = 0
                        setPadding(dp(4), dp(2), dp(4), dp(2))
                        layoutParams = LinearLayout.LayoutParams(
                            0,
                            dp(26),
                            1f
                        ).apply {
                            if (col < columns - 1) marginEnd = dp(4)
                        }
                        setOnClickListener {
                            runRewrite(option.label, option.mode)
                        }
                    }
                    rowLayout.addView(btn)
                } else {
                    val spacer = View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f).apply {
                            if (col < columns - 1) marginEnd = dp(4)
                        }
                    }
                    rowLayout.addView(spacer)
                }
            }

            container.addView(rowLayout)
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        rewrittenText = null
        pickerPanel?.visibility = View.GONE
        btnTogglePicker?.text = "Pulsanti ▾"
        isSensitiveField = isPasswordOrSensitive(info)
        if (isSensitiveField) {
            sourceText = ""
            hadSelection = false
            tvPreview?.text = ""
            setStatus("Campo sensibile/password bloccato")
            updateActionButtons()
            return
        }
        loadTextFromInput(showMessage = false)
    }

    private fun loadTextFromInput(showMessage: Boolean) {
        if (isSensitiveField) return
        val ic = currentInputConnection ?: return

        val selected = ic.getSelectedText(0)?.toString()
        if (!selected.isNullOrEmpty()) {
            hadSelection = true
            sourceText = selected
            rewrittenText = null
            tvPreview?.text = sourceText
            setStatus("Selezione letta (${sourceText.length} car.)")
            updateActionButtons()
            return
        }

        hadSelection = false
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString()
        if (!extracted.isNullOrEmpty()) {
            sourceText = extracted
            rewrittenText = null
            tvPreview?.text = sourceText
            setStatus("Campo letto (${sourceText.length} car.)")
            updateActionButtons()
            return
        }

        val before = ic.getTextBeforeCursor(4000, 0)?.toString().orEmpty()
        val after = ic.getTextAfterCursor(4000, 0)?.toString().orEmpty()
        sourceText = before + after
        rewrittenText = null
        tvPreview?.text = sourceText
        if (sourceText.isNotBlank()) {
            setStatus("Testo letto")
        } else if (showMessage) {
            setStatus("Nessun testo")
        } else {
            setStatus("Scegli una modalità")
        }
        updateActionButtons()
    }

    private fun runRewrite(label: String, mode: GeminiClient.Mode) {
        if (isLoading) return
        if (isSensitiveField) {
            setStatus("Campo sensibile bloccato")
            return
        }
        loadTextFromInput(showMessage = false)
        if (sourceText.isBlank()) {
            setStatus("Nessun testo da riscrivere")
            return
        }

        val prefs = SecurePrefs(this)
        val apiKey = prefs.apiKey
        if (apiKey.isBlank()) {
            setStatus("Imposta la chiave API nell'app")
            return
        }

        val model = prefs.model
        val textToProcess = sourceText

        setLoading(true)
        setStatus("$label...")

        serviceScope.launch {
            val result = withContext(Dispatchers.IO) {
                GeminiClient.rewrite(
                    apiKey = apiKey,
                    model = model,
                    mode = mode,
                    sourceText = textToProcess
                )
            }

            setLoading(false)
            result.onSuccess { output ->
                val cleaned = output.trim()
                if (cleaned.isEmpty()) {
                    setStatus("Risposta vuota")
                } else {
                    rewrittenText = cleaned
                    tvPreview?.text = cleaned
                    setStatus("Pronto ($label)")
                }
            }.onFailure { err ->
                setStatus("Errore: ${err.message ?: "fallita"}")
            }
            updateActionButtons()
        }
    }

    private fun applyReplacementAndReturn() {
        val replacement = rewrittenText
        if (replacement.isNullOrBlank()) {
            setStatus("Prima genera una riscrittura")
            return
        }

        val ic: InputConnection? = currentInputConnection
        if (ic == null) {
            copyFallback(replacement, "Copiato")
            return
        }

        ic.beginBatchEdit()
        val applied = try {
            if (hadSelection) {
                ic.commitText(replacement, 1)
                true
            } else {
                val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)
                val fullLen = extracted?.text?.length ?: 0
                if (fullLen > 0) {
                    ic.setSelection(0, fullLen)
                    ic.commitText(replacement, 1)
                    true
                } else {
                    val beforeLen = ic.getTextBeforeCursor(4000, 0)?.length ?: 0
                    val afterLen = ic.getTextAfterCursor(4000, 0)?.length ?: 0
                    if (beforeLen > 0 || afterLen > 0) {
                        ic.deleteSurroundingText(beforeLen, afterLen)
                        ic.commitText(replacement, 1)
                        true
                    } else {
                        ic.commitText(replacement, 1)
                        true
                    }
                }
            }
        } catch (_: Throwable) {
            false
        } finally {
            ic.endBatchEdit()
        }

        if (applied) {
            rewrittenText = null
            sourceText = replacement
            setStatus("Sostituito")
            updateActionButtons()
            mainHandler.postDelayed({ switchToPreviousKeyboard() }, 180)
        } else {
            copyFallback(replacement, "Copiato negli appunti")
        }
    }

    private fun copyFallback(text: String, msg: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Gemini Rewrite", text))
        setStatus(msg)
    }

    private fun switchToPreviousKeyboard() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            switchToPreviousInputMethod()
        } else {
            @Suppress("DEPRECATION")
            switchInputMethod("com.android.inputmethod.latin/.LatinIME")
        }
    }

    private fun isPasswordOrSensitive(info: EditorInfo?): Boolean {
        val type = info?.inputType ?: return false
        val variation = type and InputType.TYPE_MASK_VARIATION
        val cls = type and InputType.TYPE_MASK_CLASS
        return cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            )
    }

    private fun setLoading(loading: Boolean) {
        isLoading = loading
        progressBar?.visibility = if (loading) View.VISIBLE else View.GONE
        btnReplace?.isEnabled = !loading && !rewrittenText.isNullOrBlank()
    }

    private fun setStatus(msg: String) {
        tvStatus?.text = msg
    }

    private fun updateActionButtons() {
        btnReplace?.isEnabled = !isLoading && !rewrittenText.isNullOrBlank()
        btnCopy?.isEnabled = !isLoading && (!rewrittenText.isNullOrBlank() || sourceText.isNotBlank())
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        serviceJob.cancel()
        super.onDestroy()
    }
}
