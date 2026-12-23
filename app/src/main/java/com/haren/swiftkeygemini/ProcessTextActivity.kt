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
import com.google.android.material.chip.ChipGroup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class ProcessTextActivity : AppCompatActivity() {

    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private var sourceText: String = ""
    private var isReadOnly: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.dialog_process_text)

        sourceText = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
        isReadOnly = intent?.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true) ?: true

        val prefs = SecurePrefs(this)
        val chipGroup = findViewById<ChipGroup>(R.id.chipGroupActions)
        val progress = findViewById<ProgressBar>(R.id.progress)
        val etResult = findViewById<EditText>(R.id.etResult)
        val tvHint = findViewById<TextView>(R.id.tvHint)
        val btnCopy = findViewById<Button>(R.id.btnCopy)
        val btnReplace = findViewById<Button>(R.id.btnReplace)

        etResult.setText(sourceText)
        btnReplace.isEnabled = !isReadOnly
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
            if (sourceText.isBlank()) return

            progress.visibility = View.VISIBLE
            btnReplace.isEnabled = false
            btnCopy.isEnabled = false

            scope.launch {
                val res = GeminiClient.rewrite(apiKey, prefs.model, mode, sourceText)
                progress.visibility = View.GONE
                btnCopy.isEnabled = true
                btnReplace.isEnabled = !isReadOnly

                res.onSuccess { rewritten ->
                    etResult.setText(rewritten)
                    tvHint.visibility = View.GONE
                }.onFailure { err ->
                    tvHint.visibility = View.VISIBLE
                    tvHint.text = err.message ?: "Errore di rete"
                }
            }
        }

        chipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            when (checkedIds.firstOrNull()) {
                R.id.chipFix -> runMode(GeminiClient.Mode.FIX)
                R.id.chipPro -> runMode(GeminiClient.Mode.PRO)
                R.id.chipBetter -> runMode(GeminiClient.Mode.BETTER)
                R.id.chipShorter -> runMode(GeminiClient.Mode.SHORTER)
                R.id.chipPolite -> runMode(GeminiClient.Mode.POLITE)
            }
        }

        btnCopy.setOnClickListener {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Gemini Rewrite", etResult.text?.toString().orEmpty()))
            Toast.makeText(this, getString(R.string.copied_toast), Toast.LENGTH_SHORT).show()
            finish()
        }

        btnReplace.setOnClickListener {
            if (!isReadOnly) {
                val out = Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, etResult.text?.toString().orEmpty())
                setResult(RESULT_OK, out)
            }
            finish()
        }
    }
}
