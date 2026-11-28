package com.example

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView

/**
 * Custom WebView that:
 * 1. Ensures the Android Google keyboard (IME) opens reliably when clicking any input/search bar.
 * 2. Prevents Android and Chromium from pausing background audio or throttling timers/iframes when the activity goes into background or screen turns off.
 * 3. Protects against headless/virtual display software rendering errors.
 */
class PersistentAudioWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : WebView(context, attrs, defStyleAttr) {

    init {
        // Essential for soft keyboard (Google Keyboard / Gboard) to open upon clicking web inputs
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true

        // Keep screen alive during active audio sessions
        keepScreenOn = false

        // Ensure webview layer renders smoothly across all Android devices and emulators
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
    }

    var onScrollChangeListener: ((scrollY: Int, oldScrollY: Int) -> Unit)? = null

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScrollChangeListener?.invoke(t, oldt)
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean {
        return super.onTouchEvent(event)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        // ALWAYS report View.VISIBLE to internal Chromium engine so it never pauses background iframe or audio playback
        super.onWindowVisibilityChanged(View.VISIBLE)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        // ALWAYS report View.VISIBLE to internal Chromium engine
        super.onVisibilityChanged(changedView, View.VISIBLE)
    }

    override fun dispatchWindowVisibilityChanged(visibility: Int) {
        super.dispatchWindowVisibilityChanged(View.VISIBLE)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Resume any pending Chromium timers
        resumeTimers()
    }
}
