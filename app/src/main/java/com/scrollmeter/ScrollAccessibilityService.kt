package com.scrollmeter

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

class ScrollAccessibilityService : AccessibilityService() {
    private val tracked = mapOf(
        "com.facebook.katana" to "Facebook",
        "com.facebook.lite" to "Facebook Lite",
        "com.instagram.android" to "Instagram",
        "com.google.android.youtube" to "YouTube"
    )

    private lateinit var windowManager: WindowManager
    private var bubble: LinearLayout? = null
    private var timerText: TextView? = null
    private var scrollText: TextView? = null
    private var activePackage: String? = null
    private var sessionStartedAt = 0L
    private var sessionScrolls = 0L
    private var params: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())

    private val ticker = object : Runnable {
        override fun run() {
            updateBubble()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createBubble()
        handler.post(ticker)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (pkg in tracked) {
                if (activePackage != pkg) {
                    activePackage = pkg
                    sessionStartedAt = System.currentTimeMillis()
                    sessionScrolls = 0L
                }
                showBubble(true)
            } else if (activePackage != null) {
                activePackage = null
                showBubble(false)
            }
            return
        }

        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED && pkg in tracked) {
            if (activePackage != pkg) {
                activePackage = pkg
                sessionStartedAt = System.currentTimeMillis()
                sessionScrolls = 0L
            }
            sessionScrolls++
            ScrollCounter.record(applicationContext, pkg, System.currentTimeMillis())
            showBubble(true)
            updateBubble()
        }
    }

    private fun createBubble() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(Color.argb(235, 28, 39, 56))
            elevation = dp(8).toFloat()
        }

        timerText = makeLine("ScrollMeter • 00:00")
        scrollText = makeLine("Scrolls • 0")
        root.addView(timerText)
        root.addView(scrollText)

        root.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var touchX = 0f
            private var touchY = 0f
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                val lp = params ?: return false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = lp.x
                        initialY = lp.y
                        touchX = event.rawX
                        touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = initialX + (touchX - event.rawX).toInt()
                        lp.y = initialY + (event.rawY - touchY).toInt()
                        try { windowManager.updateViewLayout(root, lp) } catch (_: Exception) {}
                        return true
                    }
                }
                return false
            }
        })

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(12)
            y = dp(120)
        }
        params = lp
        bubble = root
        try {
            windowManager.addView(root, lp)
            root.visibility = View.GONE
        } catch (_: Exception) {
            bubble = null
        }
    }

    private fun makeLine(value: String): TextView = TextView(this).apply {
        text = value
        setTextColor(Color.WHITE)
        textSize = 12f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(2), dp(2), dp(2), dp(2))
    }

    private fun showBubble(show: Boolean) {
        handler.post {
            bubble?.visibility = if (show) View.VISIBLE else View.GONE
        }
    }

    private fun updateBubble() {
        val pkg = activePackage ?: return
        val elapsed = (System.currentTimeMillis() - sessionStartedAt).coerceAtLeast(0L)
        val seconds = elapsed / 1000L
        val time = String.format(Locale.getDefault(), "%02d:%02d", seconds / 60, seconds % 60)
        timerText?.text = "${tracked[pkg] ?: "App"} • $time"
        scrollText?.text = "Scrolls • $sessionScrolls"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        try { bubble?.let { windowManager.removeView(it) } } catch (_: Exception) {}
        bubble = null
        super.onDestroy()
    }
}
