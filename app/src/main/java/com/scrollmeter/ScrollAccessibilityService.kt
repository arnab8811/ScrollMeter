package com.scrollmeter

import android.accessibilityservice.AccessibilityService
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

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
    private var activePackage: String? = null
    private var youtubeEventCount = 0L
    private var youtubeScrolledEventCount = 0L
    private var youtubeContentChangedCount = 0L
    private var lastUsageTickAt = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val pendingScrollCounts = mutableMapOf<String, Runnable>()
    private val pendingScrollDistances = mutableMapOf<String, Int>()
    private val legacyScrollPositions = mutableMapOf<String, Pair<Int, Int>>()
    private val lastYouTubeLogAt = mutableMapOf<Int, Long>()
    private val scrollQuietPeriodMs = 450L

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

        if (pkg == "com.google.android.youtube") {
            youtubeEventCount++
            if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                youtubeScrolledEventCount++
            }
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
                youtubeContentChangedCount++
            }

            val now = System.currentTimeMillis()
            val lastLogged = lastYouTubeLogAt[event.eventType] ?: 0L
            if (now - lastLogged >= 500L) {
                lastYouTubeLogAt[event.eventType] = now
                val deltaY = if (Build.VERSION.SDK_INT >= 28) event.scrollDeltaY else event.scrollY
                val deltaX = if (Build.VERSION.SDK_INT >= 28) event.scrollDeltaX else event.scrollX
                Log.d(
                    "ScrollMeterEvents",
                    "YouTube type=${event.eventType}, class=${event.className}, " +
                        "scrollable=${event.isScrollable}, deltaX=$deltaX, deltaY=$deltaY"
                )
            }
        }

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            activatePackage(pkg)
            return
        }

        if (event.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED) return
        val verticalDeltaPx = getVerticalScrollDelta(event) ?: return

        // A single swipe/fling can produce many small accessibility deltas. Accumulate
        // real vertical movement, then count one burst only after events become quiet.
        pendingScrollDistances[pkg] = minOf(
            dp(2000),
            (pendingScrollDistances[pkg] ?: 0) + verticalDeltaPx
        )
        pendingScrollCounts[pkg]?.let(handler::removeCallbacks)
        val countAfterQuietPeriod = Runnable {
            pendingScrollCounts.remove(pkg)
            val totalVerticalMovement = pendingScrollDistances.remove(pkg) ?: 0
            if (totalVerticalMovement >= dp(32)) {
                ScrollCounter.record(applicationContext, pkg, System.currentTimeMillis())
                if (activePackage == pkg) updateBubbles()
            }
        }
        pendingScrollCounts[pkg] = countAfterQuietPeriod
        handler.postDelayed(countAfterQuietPeriod, scrollQuietPeriodMs)
    }

    private fun getVerticalScrollDelta(event: AccessibilityEvent): Int? {
        if (!event.isScrollable) return null

        val deltaX: Long
        val deltaY: Long
        if (Build.VERSION.SDK_INT >= 28) {
            // Use the platform-reported change, not an absolute offset that can jump
            // when a feed recycles or rebinds its views.
            deltaX = event.scrollDeltaX.toLong()
            deltaY = event.scrollDeltaY.toLong()
        } else {
            // Older Android versions do not expose scrollDeltaX/Y.
            val viewKey = scrollSourceKey(event)
            val currentPosition = Pair(event.scrollX, event.scrollY)
            val previousPosition = legacyScrollPositions.put(viewKey, currentPosition) ?: return null
            deltaX = (currentPosition.first - previousPosition.first).toLong()
            deltaY = (currentPosition.second - previousPosition.second).toLong()
        }

        // Reject horizontal movement and zero-delta content/layout notifications.
        if (deltaY == 0L || abs(deltaY) <= abs(deltaX)) return null
        return abs(deltaY).coerceAtMost(dp(2000).toLong()).toInt()
    }

    private fun scrollSourceKey(event: AccessibilityEvent): String {
        val fallback = "${event.packageName}:${event.windowId}:${event.className}"
        val source = try {
            event.source
        } catch (_: Exception) {
            null
        } ?: return fallback

        return try {
            val sourceId = source.viewIdResourceName ?: source.className?.toString() ?: "unknown"
            "${event.packageName}:${event.windowId}:$sourceId"
        } catch (_: Exception) {
            fallback
        } finally {
            source.recycle()
        }
    }

    private fun activatePackage(pkg: String) {
        activePackage = pkg
        showBubbles(true)
    }

    private fun recordForegroundTime(now: Long) {
        val previous = lastUsageTickAt
        lastUsageTickAt = now
        val pkg = activePackage ?: return
        if (previous <= 0L) return

        // Preserve elapsed milliseconds instead of rounding down every one-second tick.
        // Cap the interval so a delayed callback cannot add a long false usage block.
        val elapsedMillis = (now - previous).coerceIn(0L, 5000L)
        if (elapsedMillis == 0L) return
        addUsageInterval(pkg, now - elapsedMillis, now)
    }

    private fun addUsageInterval(pkg: String, startMillis: Long, endMillis: Long) {
        var cursor = startMillis
        while (cursor < endMillis) {
            val dayCalendar = Calendar.getInstance().apply {
                timeInMillis = cursor
                add(Calendar.DAY_OF_YEAR, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val nextMidnight = dayCalendar.timeInMillis
            val segmentEnd = minOf(endMillis, nextMidnight)
            val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(cursor))
            val millisKey = "$pkg:$day:millis"
            val legacySecondsKey = "$pkg:$day:seconds"
            val storedMillis = if (usagePrefs.contains(millisKey)) {
                usagePrefs.getLong(millisKey, 0L)
            } else {
                usagePrefs.getLong(legacySecondsKey, 0L) * 1000L
            }
            usagePrefs.edit()
                .putLong(millisKey, storedMillis + (segmentEnd - cursor))
                .apply()
            cursor = segmentEnd
        }
    }

    private fun dailyUsageSeconds(pkg: String): Long {
        val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val millisKey = "$pkg:$day:millis"
        val legacySecondsKey = "$pkg:$day:seconds"
        val totalMillis = if (usagePrefs.contains(millisKey)) {
            usagePrefs.getLong(millisKey, 0L)
        } else {
            usagePrefs.getLong(legacySecondsKey, 0L) * 1000L
        }
        return totalMillis / 1000L
    }

    private fun dailyScrollTotal(pkg: String): Long {
        val startOfDay = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return ScrollCounter.total(applicationContext, pkg, startOfDay, System.currentTimeMillis())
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
                    (Build.VERSION.SDK_INT >= 29 &&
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
        timerBubble = makeBubble(
            "⏱  ScrollMeter  00:00:00",
            intArrayOf(Color.rgb(0, 190, 210), Color.rgb(70, 90, 210))
        )
        scrollBubble = makeBubble(
            "↕  0 scrolls",
            intArrayOf(Color.rgb(125, 75, 220), Color.rgb(205, 65, 170))
        )
        addBubble(timerBubble, createParams(dp(12), dp(116)))
        addBubble(scrollBubble, createParams(dp(12), dp(166)))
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

    private fun addBubble(view: TextView?, lp: WindowManager.LayoutParams) {
        if (view == null) return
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
                        try {
                            windowManager.updateViewLayout(v, lp)
                        } catch (_: Exception) {
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
                }
                return false
            }
        })
        try {
            windowManager.addView(view, lp)
        } catch (_: Exception) {
        }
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
        timerBubble?.text = "⏱  ${tracked[pkg] ?: "App"}  $time"

        val todayScrolls = dailyScrollTotal(pkg)
        scrollBubble?.text = if (pkg == "com.google.android.youtube") {
            "↕  $todayScrolls today · E:$youtubeEventCount S:$youtubeScrolledEventCount C:$youtubeContentChangedCount"
        } else {
            "↕  $todayScrolls today"
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        pendingScrollCounts.values.forEach(handler::removeCallbacks)
        pendingScrollCounts.clear()
        pendingScrollDistances.clear()
        legacyScrollPositions.clear()
        try {
            timerBubble?.let { windowManager.removeView(it) }
        } catch (_: Exception) {
        }
        try {
            scrollBubble?.let { windowManager.removeView(it) }
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
