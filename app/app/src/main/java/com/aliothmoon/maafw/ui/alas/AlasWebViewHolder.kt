package com.aliothmoon.maafw.ui.alas

import android.webkit.WebView

/** Main-thread only. Tab visibility must not control process-global WebView timers. */
internal object AlasWebViewHolder {
    private val webViews = mutableSetOf<WebView>()
    private val activeViews = mutableSetOf<WebView>()
    private var paused = true

    fun register(webView: WebView) {
        webViews += webView
        activeViews += webView
        // Even an empty pauseAll/resumeAll must affect the next WebView after recreation.
        if (paused) {
            webView.onPause()
            webView.pauseTimers()
        } else {
            webView.onResume()
            webView.resumeTimers()
        }
    }

    fun setActive(webView: WebView, active: Boolean) {
        if (webView !in webViews) return
        val changed = if (active) activeViews.add(webView) else activeViews.remove(webView)
        if (!changed || paused) return
        if (active) {
            webView.onResume()
        } else {
            webView.onPause()
        }
    }

    fun unregister(webView: WebView) {
        webViews -= webView
        activeViews -= webView
        // Removing a tab/instance must never pause the process-global timers.
    }

    fun pauseAll() {
        paused = true
        webViews.forEach { it.onPause() }
        webViews.firstOrNull()?.pauseTimers()
    }

    fun resumeAll() {
        paused = false
        webViews.firstOrNull()?.resumeTimers()
        webViews.forEach { if (it in activeViews) it.onResume() }
    }
}
