package com.scrollmeter

import android.content.Context

object ScrollCounter {
    private const val PREFS = "scroll_events"

    fun record(context: Context, packageName: String, timestamp: Long) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = "$packageName:$timestamp"
        // Keep only daily aggregate counters; timestamps are not retained.
        val day = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date(timestamp))
        val aggregateKey = "$packageName:$day"
        prefs.edit().putLong(aggregateKey, prefs.getLong(aggregateKey, 0L) + 1L).apply()
    }

    fun total(context: Context, packageName: String, start: Long, end: Long): Long {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = start
        var total = 0L
        while (cal.timeInMillis <= end) {
            val day = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(cal.time)
            total += prefs.getLong("$packageName:$day", 0L)
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return total
    }
}
