package com.haren.swiftkeygemini

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import java.lang.ref.WeakReference

class RewriteAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var buttonCallback: Any? = null

    private data class CaptureContext(
        val fullText: String,
        val selStart: Int,
        val selEnd: Int,
        val hasSelection: Boolean
    )

    private var lastCapture: CaptureContext? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val cb = object : AccessibilityButtonController.AccessibilityButtonCallback() {
                override fun onClicked(controller: AccessibilityButtonController) {
                    openRewriteForActiveField()
                }
            }
            buttonCallback = cb
            accessibilityButtonController.registerAccessibilityButtonCallback(cb)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (buttonCallback as? AccessibilityButtonController.AccessibilityButtonCallback)?.let {
                accessibilityButtonController.unregisterAccessibilityButtonCallback(it)
            }
        }
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        super.onDestroy()
    }

    private fun openRewriteForActiveField() {
        val node = findActiveEditableNode()
        val rawText = if (node != null) extractText(node) else ""

        val selStart = node?.textSelectionStart ?: -1
        val selEnd = node?.textSelectionEnd ?: -1
        val hasSelection = selStart >= 0 && selEnd > selStart && selEnd <= rawText.length

        val textToSend = if (hasSelection) rawText.substring(selStart, selEnd) else rawText

        lastCapture = CaptureContext(
            fullText = rawText,
            selStart = selStart,
            selEnd = selEnd,
            hasSelection = hasSelection
        )

        val intent = Intent(this, ProcessTextActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(ProcessTextActivity.EXTRA_FROM_A11Y, true)
            putExtra(Intent.EXTRA_PROCESS_TEXT, textToSend)
            putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)
        }
        startActivity(intent)
    }

    private fun extractText(node: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText) {
            return ""
        }
        val direct = node.text?.toString().orEmpty()
        if (direct.isNotBlank()) return direct

        val sb = StringBuilder()
        collectChildText(node, sb, 0)
        return sb.toString().trim()
    }

    private fun collectChildText(node: AccessibilityNodeInfo, sb: StringBuilder, depth: Int) {
        if (depth > 8) return
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val isHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && child.isShowingHintText
            val t = if (!isHint) child.text?.toString().orEmpty() else ""
            if (t.isNotBlank()) {
                if (sb.isNotEmpty()) sb.append("\n")
                sb.append(t)
            } else {
                collectChildText(child, sb, depth + 1)
            }
        }
    }

    private fun findActiveEditableNode(): AccessibilityNodeInfo? {
        val myPkg = packageName

        rootInActiveWindow?.let { root ->
            if (root.packageName?.toString() != myPkg) {
                root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { focused ->
                    if (focused.isEditable) return focused
                }
                findFocusedEditableRecursive(root, 0)?.let { return it }
            }
        }

        for (window in windows) {
            val root = window.root ?: continue
            val pkg = root.packageName?.toString().orEmpty()
            if (pkg == myPkg || pkg.contains("inputmethod") || pkg.contains("keyboard") || pkg.contains("swiftkey") || pkg.contains("gboard")) {
                continue
            }
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { focused ->
                if (focused.isEditable) return focused
            }
            findFocusedEditableRecursive(root, 0)?.let { return it }
        }

        rootInActiveWindow?.let { root ->
            if (root.packageName?.toString() != myPkg) {
                findAnyEditableRecursive(root, 0)?.let { return it }
            }
        }
        return null
    }

    private fun findFocusedEditableRecursive(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 15) return null
        if (node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findFocusedEditableRecursive(child, depth + 1)?.let { return it }
        }
        return null
    }

    private fun findAnyEditableRecursive(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 15) return null
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findAnyEditableRecursive(child, depth + 1)?.let { return it }
        }
        return null
    }

    private fun performReplace(replacement: String, attempt: Int = 0) {
        val activePkg = rootInActiveWindow?.packageName?.toString()
        if (activePkg == packageName && attempt < 6) {
            handler.postDelayed({ performReplace(replacement, attempt + 1) }, 180L)
            return
        }

        val node = findActiveEditableNode()
        if (node == null) {
            if (attempt < 4) {
                handler.postDelayed({ performReplace(replacement, attempt + 1) }, 220L)
            } else {
                Toast.makeText(this, "Campo non trovato: testo negli appunti", Toast.LENGTH_SHORT).show()
            }
            return
        }

        val capture = lastCapture
        val finalText = if (capture != null && capture.hasSelection) {
            val currentText = extractText(node)
            if (currentText == capture.fullText && capture.selEnd <= currentText.length) {
                currentText.substring(0, capture.selStart) + replacement + currentText.substring(capture.selEnd)
            } else {
                replacement
            }
        } else {
            replacement
        }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, finalText)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            Toast.makeText(this, "Testo sostituito", Toast.LENGTH_SHORT).show()
            lastCapture = null
            return
        }

        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Gemini Rewrite", replacement))

        if (capture == null || !capture.hasSelection) {
            val currentLen = extractText(node).length
            if (currentLen > 0) {
                val selArgs = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, currentLen)
                }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
            }
        }

        if (node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
            Toast.makeText(this, "Testo sostituito", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Copiato negli appunti: premi Incolla", Toast.LENGTH_SHORT).show()
        }
        lastCapture = null
    }

    companion object {
        private var instanceRef: WeakReference<RewriteAccessibilityService>? = null

        fun scheduleReplace(text: String): Boolean {
            val service = instanceRef?.get() ?: return false
            service.handler.postDelayed({ service.performReplace(text, 0) }, 250L)
            return true
        }
    }
}
