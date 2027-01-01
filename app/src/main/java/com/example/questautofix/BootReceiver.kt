package com.example.questautofix

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        context.getSharedPreferences("fix", Context.MODE_PRIVATE)
            .edit().putBoolean("pending_boot", true).apply()
        Log.i(FixAccessibilityService.TAG, "Boot completed broadcast received")
        FixAccessibilityService.instance?.scheduleAuto(45000L)
    }
}
