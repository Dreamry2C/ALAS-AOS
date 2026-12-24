package com.aliothmoon.maafw.ui.alas

import android.app.AlertDialog
import android.webkit.JsPromptResult
import android.webkit.WebView
import android.widget.ArrayAdapter
import org.json.JSONObject

/** Use the phone-style single-choice dialog instead of WebView's moving tablet popup. */
internal fun showLegacySelectDialog(
    view: WebView,
    payload: String?,
    result: JsPromptResult,
    onDismiss: () -> Unit,
): AlertDialog? = runCatching {
    require(view.isAttachedToWindow && payload != null && payload.length <= 256 * 1024)
    val data = JSONObject(payload)
    val items = data.getJSONArray("items")
    require(items.length() in 1..2048)
    val labels = List(items.length()) { items.getJSONObject(it).getString("label") }
    val adapter = object : ArrayAdapter<String>(view.context, android.R.layout.select_dialog_singlechoice, labels) {
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = !items.getJSONObject(position).optBoolean("disabled")
    }
    var choice: Int? = null
    AlertDialog.Builder(view.context)
        .apply { data.optString("title").takeIf { it.isNotBlank() }?.let { setTitle(it) } }
        .setSingleChoiceItems(adapter, data.getInt("selected")) { dialog, index ->
            choice = index
            dialog.dismiss()
        }
        .setNegativeButton(android.R.string.cancel, null)
        .setOnDismissListener {
            onDismiss()
            val index = choice
            if (index == null) result.cancel() else result.confirm(index.toString())
        }
        .show()
}.getOrElse {
    result.cancel()
    null
}
