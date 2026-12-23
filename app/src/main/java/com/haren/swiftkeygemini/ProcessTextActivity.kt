package com.haren.swiftkeygemini

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.chip.Chip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ProcessTextActivity : AppCompatActivity() {

    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private var sourceText: String = ""
    private var isReadOnly: Boolean = false
    private var fromA11y: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.dialog_process_text)

        fromA11y = intent?.getBooleanExtra(EXTRA_FROM_A11Y, false) ?: false
        val processText = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        val sharedText = intent?.getStringExtra(Intent.EXTRA_TEXT)
        sourceText = (processText ?: sharedText).orEmpty()
        isReadOnly = when {
            fromA11y -> false
            processText != null -> intent?.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false) ?: false
            else -> true
        }

        val prefs = SecurePrefs(this)
        val progress = findViewById<ProgressBar>(R.id.progress)
        val etResult = findViewById<EditText>(R.id.etResult)
        val tvHint = findViewById<TextView>(R.id.tvHint)
        val btnCopy = findViewById<Button>(R.id.btnCopy)
        val btnReplace = findViewById<Button>(R.id.btnReplace)

        etResult.setText(sourceText)
        btnReplace.isEnabled = true
        if (isReadOnly) {
            tvHint.visibility = View.VISIBLE
            tvHint.text = getString(R.string.readonly_note)
        }

        fun runMode(mode: GeminiClient.Mode) {
            val apiKey = prefs.apiKey
            if (apiKey.isBlank()) {
                tvHint.visibility = View.VISIBLE
                tvHint.text = getString(R.string.key_missing)
                return
            }
            val textToRewrite = sourceText.ifBlank { etResult.text?.toString().orEmpty() }
            if (textToRewrite.isBlank()) return

            progress.visibility = View.VISIBLE
            btnReplace.isEnabled = false
            btnCopy.isEnabled = false
            tvHint.visibility = View.VISIBLE
            tvHint.text = "Invio a ${prefs.model}..."

            scope.launch {
                val res = GeminiClient.rewrite(apiKey, prefs.model, mode, textToRewrite)
                progress.visibility = View.GONE
                btnCopy.isEnabled = true
                btnReplace.isEnabled = true

                res.onSuccess { rewritten ->
                    etResult.setText(rewritten)
                    tvHint.visibility = if (isReadOnly) View.VISIBLE else View.GONE
                    if (isReadOnly) tvHint.text = getString(R.string.readonly_note)
                }.onFailure { err ->
                    tvHint.visibility = View.VISIBLE
                    val name = err::class.simpleName ?: "Errore"
                    tvHint.text = "$name: ${err.message ?: "nessun dettaglio"}"
                }
            }
        }

        val chipModes = listOf(
            R.id.chipFix to GeminiClient.Mode.FIX,
            R.id.chipPro to GeminiClient.Mode.PRO,
            R.id.chipBetter to GeminiClient.Mode.BETTER,
            R.id.chipShorter to GeminiClient.Mode.SHORTER,
            R.id.chipPolite to GeminiClient.Mode.POLITE,
            R.id.chipSummary to GeminiClient.Mode.SUMMARY,
            R.id.chipExpand to GeminiClient.Mode.EXPAND,
            R.id.chipBullets to GeminiClient.Mode.BULLETS,
            R.id.chipTranslateEn to GeminiClient.Mode.TRANSLATE_EN,
            R.id.chipTranslateIt to GeminiClient.Mode.TRANSLATE_IT
        )

        chipModes.forEach { (id, mode) ->
            findViewById<Chip>(id)?.setOnClickListener {
                chipModes.forEach { (otherId, _) ->
                    findViewById<Chip>(otherId)?.isChecked = (otherId == id)
                }
                runMode(mode)
            }
        }

        btnCopy.setOnClickListener {
            val text = etResult.text?.toString().orEmpty()
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Gemini Rewrite", text))
            Toast.makeText(this, getString(R.string.copied_toast), Toast.LENGTH_SHORT).show()
            finish()
        }

        btnReplace.setOnClickListener {
            val text = etResult.text?.toString().orEmpty()
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Gemini Rewrite", text))

            if (fromA11y) {
                if (!RewriteAccessibilityService.scheduleReplace(text)) {
                    Toast.makeText(this, "Accessibilità non attiva: copiato negli appunti", Toast.LENGTH_SHORT).show()
                }
                finish()
                return@setOnClickListener
            }

            if (!isReadOnly) {
                val out = Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, text)
                setResult(RESULT_OK, out)
            } else {
                Toast.makeText(this, "App in sola lettura: copiato negli appunti", Toast.LENGTH_SHORT).show()
            }
            finish()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    companion object {
        const val EXTRA_FROM_A11Y = "com.haren.swiftkeygemini.EXTRA_FROM_A11Y"
    }
}
