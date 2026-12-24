package com.haren.swiftkeygemini

import android.content.ClipData
import android.content.ClipboardManager
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import java.util.concurrent.Executors

class GeminiRewriteImeService : InputMethodService() {

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var progressBar: ProgressBar? = null
    private var tvStatus: TextView? = null
    private var tvPreview: TextView? = null
    private var btnReplace: Button? = null
    private var btnCopy: Button? = null
    private var btnRefresh: Button? = null
    private var btnSwitchBack: Button? = null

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
        btnReplace = view.findViewById(R.id.btnImeReplace)
        btnCopy = view.findViewById(R.id.btnImeCopy)
        btnRefresh = view.findViewById(R.id.btnImeRefresh)
        btnSwitchBack = view.findViewById(R.id.btnImeSwitchBack)

        bindMode(view, R.id.btnModeFix, "Correggi", "Correggi ortografia, grammatica e punteggiatura mantenendo il significato.")
        bindMode(view, R.id.btnModePro, "Professionale", "Riscrivi in tono professionale, chiaro e formale.")
        bindMode(view, R.id.btnModeBetter, "Scrivi meglio", "Migliora fluidità, chiarezza e stile senza cambiare il senso.")
        bindMode(view, R.id.btnModeShorter, "Più corto", "Accorcia il testo mantenendo i punti chiave.")
        bindMode(view, R.id.btnModePolite, "Gentile", "Riscrivi in modo cortese e collaborativo.")
        bindMode(view, R.id.btnModeSummary, "Riassumi", "Riassumi in modo sintetico.")
        bindMode(view, R.id.btnModeExpand, "Espandi", "Espandi con dettagli utili e naturali.")
        bindMode(view, R.id.btnModeBullets, "Elenco", "Converti in un elenco puntato ordinato.")
        bindMode(view, R.id.btnModeEn, "EN", "Traduci in inglese naturale.")
        bindMode(view, R.id.btnModeIt, "IT", "Traduci in italiano naturale.")

        btnRefresh?.setOnClickListener {
            loadTextFromInput(showMessage = true)
        }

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

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        rewrittenText = null
        isSensitiveField = isPasswordOrSensitive(info)
        if (isSensitiveField) {
            sourceText = ""
            hadSelection = false
            tvPreview?.text = ""
            setStatus("Campo sensibile/password bloccato per sicurezza")
            updateActionButtons()
            return
        }
        loadTextFromInput(showMessage = false)
    }

    private fun bindMode(root: View, id: Int, label: String, instruction: String) {
        root.findViewById<Button>(id)?.setOnClickListener {
            runRewrite(label, instruction)
        }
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
            setStatus("Selezione letta (${sourceText.length} caratteri)")
            updateActionButtons()
            return
        }

        hadSelection = false
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString()
        if (!extracted.isNullOrEmpty()) {
            sourceText = extracted
            rewrittenText = null
            tvPreview?.text = sourceText
            setStatus("Campo letto (${sourceText.length} caratteri)")
            updateActionButtons()
            return
        }

        val before = ic.getTextBeforeCursor(4000, 0)?.toString().orEmpty()
        val after = ic.getTextAfterCursor(4000, 0)?.toString().orEmpty()
        val combined = before + after
        sourceText = combined
        rewrittenText = null
        tvPreview?.text = sourceText
        if (sourceText.isNotBlank()) {
            setStatus("Testo attorno al cursore letto")
        } else if (showMessage) {
            setStatus("Nessun testo trovato nel campo")
        } else {
            setStatus("Scegli una modalità o scrivi prima del testo")
        }
        updateActionButtons()
    }

    private fun runRewrite(label: String, instruction: String) {
        if (isLoading) return
        if (isSensitiveField) {
            setStatus("Campo sensibile bloccato")
            return
        }
        if (sourceText.isBlank()) {
            loadTextFromInput(showMessage = false)
        }
        if (sourceText.isBlank()) {
            setStatus("Nessun testo da riscrivere")
            return
        }

        val apiKey = SecurePrefs.getApiKey(this)
        if (apiKey.isNullOrBlank()) {
            setStatus("Imposta prima la chiave API nell'app Gemini Rewrite")
            return
        }

        val model = SecurePrefs.getModel(this)
        val textToProcess = sourceText

        setLoading(true)
        setStatus("$label in corso...")

        executor.execute {
            val result = runCatching {
                GeminiClient.rewrite(
                    apiKey = apiKey,
                    model = model,
                    instruction = instruction,
                    inputText = textToProcess
                )
            }
            mainHandler.post {
                setLoading(false)
                result.onSuccess { output ->
                    val cleaned = output.trim()
                    if (cleaned.isEmpty()) {
                        setStatus("Risposta vuota da Gemini")
                    } else {
                        rewrittenText = cleaned
                        tvPreview?.text = cleaned
                        setStatus("Pronto ($label) — tocca Sostituisci")
                    }
                }.onFailure { err ->
                    setStatus("Errore: ${err.message ?: "richiesta fallita"}")
                }
                updateActionButtons()
            }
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
            copyFallback(replacement, "Campo non disponibile: testo copiato")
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
            copyFallback(replacement, "Sostituzione bloccata: copiato negli appunti")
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
            switchInputMethod(inputMethodManagerSafe())
        }
    }

    private fun inputMethodManagerSafe(): String {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        val prev = imm.previousInputMethodSubtype
        return ""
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
        btnRefresh?.isEnabled = !loading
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
        executor.shutdownNow()
        super.onDestroy()
    }
}
