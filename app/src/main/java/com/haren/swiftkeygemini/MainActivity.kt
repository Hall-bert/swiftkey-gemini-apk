package com.haren.swiftkeygemini

import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.textfield.TextInputEditText

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val prefs = SecurePrefs(this)
        val etApiKey = findViewById<TextInputEditText>(R.id.etApiKey)
        val etModel = findViewById<TextInputEditText>(R.id.etModel)
        val btnSave = findViewById<Button>(R.id.btnSave)
        val tvStatus = findViewById<TextView>(R.id.tvStatus)

        etApiKey.setText(prefs.apiKey)
        etModel.setText(prefs.model)

        btnSave.setOnClickListener {
            prefs.apiKey = etApiKey.text?.toString().orEmpty()
            prefs.model = etModel.text?.toString().orEmpty()
            tvStatus.text = if (prefs.apiKey.isBlank()) {
                getString(R.string.key_missing)
            } else {
                getString(R.string.key_saved)
            }
        }
    }
}
