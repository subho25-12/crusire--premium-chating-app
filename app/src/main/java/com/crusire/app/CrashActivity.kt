package com.crusire.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView

class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val trace = intent.getStringExtra("trace")
            ?: getSharedPreferences("crash_log", MODE_PRIVATE).getString("last_trace", "No trace recorded")
        val tv = TextView(this).apply {
            text = "CRUSIRE CRASH REPORT:\n\n$trace"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#111827"))
            setPadding(36, 48, 36, 48)
            textSize = 12f
            setTextIsSelectable(true)
        }
        setContentView(ScrollView(this).apply { addView(tv) })
    }
}
