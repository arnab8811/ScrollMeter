package com.scrollmeter

import android.accessibilityservice.AccessibilityService
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.util.Log
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ScrollAccessibilityService : AccessibilityService() {
    private val tracked = mapOf(
        "com.facebook.katana" to "Facebook",
        "com.facebook.lite" to "Facebook Lite",
        "com.instagram.android" to "Instagram",
        "com.google.android.youtube" to "YouTube"
    )

    private lateinit var windowManager: WindowManager
    private var timerBubble: TextView? = null
    private var scrollBubble: TextView? = null
    private var timerParams: WindowManager.LayoutParams? = null
    private var scrollParams: WindowManager.LayoutParams? = null
    private var activePackage: String? = null
    private var sessionScrolls = 0L
    private var youtubeEventCount = 0L
    private var youtubeScrolledEventCount = 0L
    private var youtubeContentChangedCount = 0L
    private var lastUsageTickAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val pendingScrollCounts = mutableMapOf<String, Runnable>()
    private val lastScrollPositions = mutableMapOf<String, Pair<Int, Int>>()
    private val scrollQuietPeriodMs = 450L
    private val lastYouTubeLogAt = mutableMapOf<Int, Long>()
    private val usagePrefs by lazy {
        getSharedPreferences("daily_app_usage", MODE_PRIVATE)
    }

    private val ticker = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            recordForegroundTime(now)
            refreshForegroundApp()
            updateBubbles()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createBubbles()
        lastUsageTickAt = System.currentTimeMillis()
        handler.post(ticker)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg !in tracked) return

        // Log event metadata only for YouTube; never read or log screen text/content.
        if (pkg == "com.google.android.youtube") {
            youtubeEventCount++
            if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) youtubeScrolledEventCount++
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) youtubeContentChangedCount++
            val now = System.currentTimeMillis()
            val lastLogged = lastYouTubeLogAt[event.eventType] ?: 0L
            if (now - lastLogged >= 500L) {
                lastYouTubeLogAt[event.eventType] = now
                Log.d(
                    "ScrollMeterEvents",
                    "YouTube eventType=${event.eventType}, class=${event.className}, " +
                        "contentChangeTypes=${event.contentChangeTypes}"
                )
            }
        }

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            activatePackage(pkg)
        }
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            // Ignore events that do not identify a scrollable view or a real position change.
            // Some apps emit TYPE_VIEW_SCROLLED for layout/content updates as well.
            if (!event.isScrollable) return
            val x = event.scrollX
            val y = event.scrollY
            if (x < 0 && y < 0) return

            val viewKey = "$pkg:${event.className}"
            val currentPosition = Pair(x, y)
            val previousPosition = lastScrollPositions.put(viewKey, currentPosition)
            if (previousPosition == null || previousPosition == currentPosition) return

            // Coalesce position changes from one continuous scroll/fling into one count.
            pendingScrollCounts[pkg]?.let(handler::removeCallbacks)
            val countAfterQuietPeriod = Runnable {
                pendingScrollCounts.remove(pkg)
                if (activePackage == pkg) {
                    sessionScrolls++
                    ScrollCounter.record(applicationContext, pkg, System.currentTimeMillis())
                    updateBubbles()
                }
            }
            pendingScrollCounts[pkg] = countAfterQuietPeriod
            handler.postDelayed(countAfterQuietPeriod, scrollQuietPeriodMs)
        }
    }

    private fun activatePackage(pkg: String) {
        if (activePackage != pkg) {
            activePackage = pkg
            sessionScrolls = 0L
        }
        showBubbles(true)
    }

    private fun recordForegroundTime(now: Long) {
        val previous = lastUsageTickAt
        lastUsageTickAt = now
        val pkg = activePackage ?: return
        if (previous <= 0L) return

        // Avoid adding a large amount of time after the service is paused or resumed.
        val elapsedSeconds = ((now - previous).coerceAtLeast(0L) / 1000L).coerceAtMost(5L)
        if (elapsedSeconds == 0L) return

        val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))
        val key = "$pkg:$day:seconds"
        usagePrefs.edit().putLong(key, usagePrefs.getLong(key, 0L) + elapsedSeconds).apply()
    }

    private fun dailyUsageSeconds(pkg: String): Long {
        val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        return usagePrefs.getLong("$pkg:$day:seconds", 0L)
    }

    private fun refreshForegroundApp() {
        try {
            val manager = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val events = manager.queryEvents(now - 15000L, now)
            val event = UsageEvents.Event()
            var foreground: String? = null
            var latest = 0L
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val isForeground = event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ||
                    (android.os.Build.VERSION.SDK_INT >= 29 &&
                        event.eventType == UsageEvents.Event.ACTIVITY_RESUMED)
                if (isForeground && event.timeStamp >= latest) {
                    latest = event.timeStamp
                    foreground = event.packageName
                }
            }
            if (foreground != null) {
                if (foreground in tracked) {
                    activatePackage(foreground!!)
                } else if (activePackage != null) {
                    activePackage = null
                    showBubbles(false)
                }
            }
        } catch (_: Exception) {
            // Keep the last known app state if Usage Access is not granted.
        }
    }

    private fun createBubbles() {
        timerBubble = makeBubble("⏱  ScrollMeter  00:00", intArrayOf(Color.rgb(0, 190, 210), Color.rgb(70, 90, 210)))
        scrollBubble = makeBubble("↕  0 scrolls", intArrayOf(Color.rgb(125, 75, 220), Color.rgb(205, 65, 170)))

        timerParams = createParams(dp(12), dp(116))
        scrollParams = createParams(dp(12), dp(166))
        addBubble(timerBubble, timerParams)
        addBubble(scrollBubble, scrollParams)
    }

    private fun makeBubble(label: String, colors: IntArray): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 12f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setPadding(dp(14), dp(9), dp(14), dp(9))
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            colors
        ).apply {
            cornerRadius = dp(24).toFloat()
            setStroke(dp(1), Color.argb(110, 255, 255, 255))
        }
        elevation = dp(8).toFloat()
        visibility = View.GONE
    }

    private fun createParams(x: Int, y: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.END
        this.x = x
        this.y = y
    }

    private fun addBubble(view: TextView?, lp: WindowManager.LayoutParams?) {
        if (view == null || lp == null) return
        view.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var downX = 0f
            private var downY = 0f
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = lp.x
                        startY = lp.y
                        downX = event.rawX
                        downY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = startX + (downX - event.rawX).toInt()
                        lp.y = startY + (event.rawY - downY).toInt()
                        try { windowManager.updateViewLayout(v, lp) } catch (_: Exception) {}
                        return true
                    }
                    MotionEvent.ACTION_UP -> return true
                }
                return false
            }
        })
        try { windowManager.addView(view, lp) } catch (_: Exception) {}
    }

    private fun showBubbles(show: Boolean) {
        handler.post {
            val visibility = if (show) View.VISIBLE else View.GONE
            timerBubble?.visibility = visibility
            scrollBubble?.visibility = visibility
        }
    }

    private fun updateBubbles() {
        val pkg = activePackage ?: return
        val totalSeconds = dailyUsageSeconds(pkg)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        val time = String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, minutes, seconds)
        timerBubble?.text = "⏱  " + (tracked[pkg] ?: "App") + "  " + time
        scrollBubble?.text = if (pkg == "com.google.android.youtube") {
            "↕  $sessionScrolls scrolls · E:$youtubeEventCount S:$youtubeScrolledEventCount C:$youtubeContentChangedCount"
        } else {
            "↕  $sessionScrolls scrolls"
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        pendingScrollCounts.values.forEach(handler::removeCallbacks)
        pendingScrollCounts.clear()
        lastScrollPositions.clear()
        try { timerBubble?.let { windowManager.removeView(it) } } catch (_: Exception) {}
        try { scrollBubble?.let { windowManager.removeView(it) } } catch (_: Exception) {}
        super.onDestroy()
    }
}
