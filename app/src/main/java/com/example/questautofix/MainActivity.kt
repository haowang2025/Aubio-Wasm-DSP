package com.example.questautofix

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Switch
import android.widget.Toast

class MainActivity : Activity() {
    private val preferences by lazy { getSharedPreferences("fix", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 40, 32, 32)
            setBackgroundColor(Color.rgb(20, 25, 36))
        }
        scroll.addView(layout)
        setContentView(scroll)
        title(layout, "Quest 2 自动恢复菜单", 24f)
        title(layout, "实验性开机恢复：只处理 com.oculus.vrshell", 14f)
        title(layout, "使用前必须通过 SideQuest 开启本 App 的无障碍服务。开机后等待约 45 秒，程序尝试打开 VR Shell 存储设置并点击清除数据。每次开机最多尝试一次。", 15f)
        val toggle = Switch(this).apply {
            text = "开机自动恢复"
            textSize = 18f
            setTextColor(Color.WHITE)
            isChecked = preferences.getBoolean("auto_enabled", true)
            setOnCheckedChangeListener { _, checked ->
                preferences.edit().putBoolean("auto_enabled", checked).apply()
            }
        }
        layout.addView(toggle)
        val test = Button(this).apply {
            text = "现在测试一次"
            isAllCaps = false
            setOnClickListener {
                val service = FixAccessibilityService.instance
                if (service == null) {
                    Toast.makeText(this@MainActivity,
                        "尚未启用无障碍服务，请使用 SideQuest 授权",
                        Toast.LENGTH_LONG).show()
                } else {
                    service.startManual()
                    Toast.makeText(this@MainActivity,
                        "已请求打开 VR Shell 的 Android 应用设置",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
        layout.addView(test)
        title(layout, "检查日志：adb shell logcat -d -s QuestAutoFix:I", 13f)
        title(layout, "风险：清除 VR Shell 数据可能重置界面配置；系统版本、设置按钮文案和后台启动限制可能导致自动操作失败。无障碍服务会读取当前设置窗口内容。", 13f)
    }

    private fun title(parent: LinearLayout, content: String, size: Float) {
        parent.addView(TextView(this).apply {
            text = content
            textSize = size
            setTextColor(Color.WHITE)
            setPadding(0, 14, 0, 14)
        })
    }
}
