package com.example.questautofix

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Experimental, no-root menu recovery for the user's own Meta Quest 2.
 * Only opens app-info for com.oculus.vrshell and clicks its clear-data UI.
 * Does not use shell, root, network or hidden APIs.
 */
class FixAccessibilityService : AccessibilityService() {
    private enum class Phase { IDLE, APP_DETAILS, STORAGE, CONFIRM, FINISHED }
    private val handler = Handler(Looper.getMainLooper())
    private var phase = Phase.IDLE
    private var startedMs = 0L
    private var lastEventMs = 0L
    private val preferences by lazy { getSharedPreferences("fix", MODE_PRIVATE) }
    private val processStep = Runnable { progress() }

    companion object {
        const val TAG = "QuestAutoFix"
        @Volatile var instance: FixAccessibilityService? = null
            private set
        private const val TARGET = "com.oculus.vrshell"
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "Accessibility service connected")
        scheduleAuto(45000L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (phase == Phase.IDLE || phase == Phase.FINISHED) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastEventMs < 280L) return
        lastEventMs = now
        handler.postDelayed(processStep, 170L)
    }

    override fun onInterrupt() { Log.w(TAG, "Accessibility interrupted") }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun scheduleAuto(delayMs: Long) {
        handler.postDelayed({
            if (!preferences.getBoolean("auto_enabled", true)) {
                Log.i(TAG, "Auto recovery disabled")
                return@postDelayed
            }
            if (phase != Phase.IDLE && phase != Phase.FINISHED) return@postDelayed
            val bootCount = Settings.Global.getInt(
                contentResolver, Settings.Global.BOOT_COUNT, -1
            )
            val lastAttempt = preferences.getInt("attempted_boot_count", -99999)
            val pending = preferences.getBoolean("pending_boot", false)
            if (bootCount >= 0 && lastAttempt == bootCount) {
                Log.i(TAG, "Already attempted during boot " + bootCount)
                return@postDelayed
            }
            if (bootCount < 0 && !pending) {
                Log.w(TAG, "BOOT_COUNT unavailable and no boot broadcast; skip")
                return@postDelayed
            }
            preferences.edit()
                .putInt("attempted_boot_count", bootCount)
                .putBoolean("pending_boot", false)
                .apply()
            Log.i(TAG, "Auto recovery starting for boot " + bootCount)
            startRepair()
        }, delayMs)
    }

    fun startManual() {
        if (phase != Phase.IDLE && phase != Phase.FINISHED) {
            Log.w(TAG, "Repair already running")
            return
        }
        Log.i(TAG, "Manual recovery requested")
        startRepair()
    }

    private fun startRepair() {
        phase = Phase.APP_DETAILS
        startedMs = SystemClock.elapsedRealtime()
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:" + TARGET)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            Log.i(TAG, "Requested Android application settings for " + TARGET)
            handler.postDelayed(processStep, 1700L)
            handler.postDelayed({
                if (phase != Phase.IDLE && phase != Phase.FINISHED) {
                    Log.w(TAG, "Timeout at phase " + phase + "; no automatic retry")
                    phase = Phase.FINISHED
                }
            }, 90000L)
        } catch (t: Throwable) {
            Log.e(TAG, "Cannot open application settings: " + t, t)
            phase = Phase.FINISHED
        }
    }

    private fun progress() {
        if (phase == Phase.IDLE || phase == Phase.FINISHED) return
        if (SystemClock.elapsedRealtime() - startedMs > 90000L) {
            Log.w(TAG, "Timed out")
            phase = Phase.FINISHED
            return
        }
        val root = listOfNotNull(rootInActiveWindow)
            .plus(windows.mapNotNull { it.root })
            .firstOrNull { it.packageName?.toString() == "com.android.settings" }
        if (root == null) {
            Log.d(TAG, "Waiting for Android Settings accessibility window, phase=" + phase)
            return
        }

        when (phase) {
            Phase.APP_DETAILS -> {
                if (clickByExactText(root, listOf(
                    "Storage & cache", "Storage and cache", "Storage usage",
                    "Storage", "存储和缓存", "存储与缓存", "存储空间和缓存",
                    "存储空间", "存储"
                ))) {
                    phase = Phase.STORAGE
                    Log.i(TAG, "Opened storage settings")
                    handler.postDelayed(processStep, 750L)
                }
            }
            Phase.STORAGE -> {
                if (clickByExactText(root, listOf(
                    "Clear storage", "Clear data", "Clear app data",
                    "清除存储空间", "清除存储", "清除数据", "删除应用数据"
                ))) {
                    phase = Phase.CONFIRM
                    Log.i(TAG, "Tapped clear-storage action")
                    handler.postDelayed(processStep, 700L)
                }
            }
            Phase.CONFIRM -> {
                val words = gatherText(root).joinToString(" ").lowercase()
                // Only approve a clearly identifiable data-deletion confirmation.
                val clearDialog = (
                    (words.contains("app data") || words.contains("all data") ||
                     words.contains("delete data")) &&
                    (words.contains("delete") || words.contains("clear") ||
                     words.contains("remove"))
                ) || (
                    (words.contains("数据") || words.contains("存储")) &&
                    (words.contains("清除") || words.contains("删除")) &&
                    (words.contains("取消") || words.contains("确定"))
                )
                if (clearDialog && clickByExactText(root, listOf(
                    "OK", "Delete", "Clear", "Clear data", "确定", "删除", "清除"
                ))) {
                    Log.i(TAG, "Clicked data-clearing confirmation; verify menu visually")
                    phase = Phase.FINISHED
                }
            }
            else -> Unit
        }
    }

    private fun gatherText(root: AccessibilityNodeInfo): List<String> {
        val output = ArrayList<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty() && output.size < 300) {
            val node = queue.removeFirst()
            node.text?.toString()?.let { if (it.isNotBlank()) output.add(it) }
            node.contentDescription?.toString()?.let { if (it.isNotBlank()) output.add(it) }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return output
    }

    private fun clickByExactText(root: AccessibilityNodeInfo, labels: List<String>): Boolean {
        val wanted = labels.map { it.lowercase() }.toSet()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var inspected = 0
        while (queue.isNotEmpty() && inspected < 400) {
            val node = queue.removeFirst()
            inspected++
            val text = node.text?.toString()?.trim()?.lowercase()
            val desc = node.contentDescription?.toString()?.trim()?.lowercase()
            if ((text != null && wanted.contains(text)) ||
                (desc != null && wanted.contains(desc))) {
                var click: AccessibilityNodeInfo? = node
                repeat(5) {
                    if (click?.isClickable == true) {
                        val done = click?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                        if (done) return true
                    }
                    click = click?.parent
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return false
    }
}
