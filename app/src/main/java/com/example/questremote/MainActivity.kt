package com.example.questremote

import android.app.Activity
import android.app.PendingIntent
import android.content.*
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.*
import android.text.InputType
import android.view.*
import android.widget.*
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.cert.KadbCert
import com.flyfishxu.kadb.cert.OkioFilePrivateKeyStore
import com.flyfishxu.kadb.usb.KadbUsb
import okio.Path.Companion.toPath
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val usbAction = "com.example.questremote.USB_PERMISSION"
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var manager: UsbManager
    private lateinit var status: TextView
    private lateinit var logs: TextView
    private lateinit var ipField: EditText
    private lateinit var portField: EditText
    private var selected: UsbDevice? = null
    @Volatile private var client: Kadb? = null
    @Volatile private var busy = false
    private val background = Color.rgb(14, 19, 30)
    private val panel = Color.rgb(28, 38, 55)
    private val white = Color.rgb(237, 242, 252)

    private val permissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != usbAction) return
            val allowed = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            if (!allowed) { log("手机 USB 使用权限被拒绝"); return }
            val device = if (Build.VERSION.SDK_INT >= 33)
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
            }
            val usb = device ?: selected
            if (usb == null) log("无法获取授权的 USB 设备")
            else { selected = usb; connectUsb(usb) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        manager = getSystemService(USB_SERVICE) as UsbManager
        KadbCert.configure(store = OkioFilePrivateKeyStore(
            filesDir.resolve("quest-adb-key.pem").absolutePath.toPath()
        ))
        val filter = IntentFilter(usbAction)
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(permissionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            registerReceiver(permissionReceiver, filter)
        }
        render()
        log("请先开启 Quest 开发者模式，并用 USB-C 数据线连接。")
    }

    override fun onDestroy() {
        unregisterReceiver(permissionReceiver)
        closeConnection()
        io.shutdownNow()
        super.onDestroy()
    }

    private fun render() {
        val scroll = ScrollView(this).apply { setBackgroundColor(this@MainActivity.background) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(26), px(20), px(32))
        }
        scroll.addView(root)
        setContentView(scroll)
        text(root, "QUEST 菜单恢复", 27f, true)
        text(root, "Quest 2 · 通过 ADB 一键重置系统菜单", 13f)
        gap(root, 16)
        status = text(root, "● 尚未连接", 16f, true)
        gap(root, 15)
        text(root, "第一步 · 连接设备", 19f, true)
        text(root, "用 USB-C 数据线连接 Android 手机和 Quest 2，首次需要允许 USB 调试。", 13f)
        button(root, "搜索并连接 Quest 2") { scanUsb() }
        gap(root, 16)
        text(root, "第二步 · 恢复菜单", 19f, true)
        text(root, "仅发送你已验证有效的命令：pm clear com.oculus.vrshell", 13f)
        gap(root, 8)
        val restore = Button(this).apply {
            text = "一键恢复菜单"
            textSize = 19f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.rgb(38, 112, 219))
                cornerRadius = px(14).toFloat()
            }
            setOnClickListener { confirmAndRepair() }
        }
        root.addView(restore, LinearLayout.LayoutParams(-1, px(68)))
        gap(root, 8)
        text(root, "注意：每次执行会清除 VR Shell 本地数据及界面设置；不能永久修复开机复发的问题。", 12f)
        gap(root, 16)
        text(root, "连接与日志", 19f, true)
        button(root, "检查 ADB 通信") { checkConnection() }
        button(root, "复制日志") { copyLogs() }
        button(root, "断开连接") { closeConnection(); state("● 尚未连接"); log("连接已断开") }
        gap(root, 12)
        text(root, "可选 · Wi-Fi ADB", 17f, true)
        text(root, "需事先启用 TCP ADB，并给手机授权。", 12f)
        ipField = field(root, "", "Quest IP 地址")
        portField = field(root, "5555", "端口")
        portField.inputType = InputType.TYPE_CLASS_NUMBER
        button(root, "连接 Wi-Fi ADB") { connectWifi() }
        gap(root, 17)
        text(root, "操作日志", 17f, true)
        logs = text(root, "", 12f)
        logs.setTextIsSelectable(true)
        logs.setPadding(px(12), px(12), px(12), px(12))
        logs.setBackgroundColor(panel)
        gap(root, 16)
        text(root, "不能绕过 Quest 的 USB 调试授权，也无法在头显彻底关机时执行。", 12f)
    }

    private fun confirmAndRepair() {
        if (client == null) {
            log("请先连接 Quest 2 的 ADB")
            state("● 尚未连接")
            return
        }
        val prefs = getSharedPreferences("repair_confirm", MODE_PRIVATE)
        if (prefs.getBoolean("accepted", false)) {
            restoreMenu()
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("首次执行前确认")
            .setMessage("将运行 pm clear com.oculus.vrshell，清除 Quest 的 VR Shell 本地数据和界面设置。这是你已在 SideQuest 验证有效的临时恢复命令。首次确认后，今后可一键执行。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认并恢复") { _, _ ->
                prefs.edit().putBoolean("accepted", true).apply()
                restoreMenu()
            }
            .show()
    }

    private fun restoreMenu() {
        if (client == null) { log("ADB 未连接"); return }
        operation("恢复 VR Shell 菜单") {
            val reply = (client ?: error("ADB 连接已断开"))
                .shell("pm clear com.oculus.vrshell")
            val output = reply.output.trim()
            val success = reply.exitCode == 0 &&
                output.lineSequence().any { it.trim().equals("Success", ignoreCase = true) }
            if (success) {
                state("● 清理命令成功 / 请查看 Quest 菜单")
                log("VR Shell 清理成功：$output。请在 Quest 里确认菜单已恢复。")
                ui.post {
                    Toast.makeText(this, "命令成功，请查看 Quest 头显", Toast.LENGTH_LONG).show()
                }
            } else {
                state("● 清理未成功 / 请查看日志")
                log("未确认清理成功，exitCode=${reply.exitCode}；返回：${output.ifEmpty { "(无输出)" }.take(900)}")
            }
        }
    }

    private fun checkConnection() {
        if (client == null) { log("尚未建立 ADB 连接"); return }
        operation("检查 ADB 通信") {
            val reply = (client ?: error("ADB 断开")).shell("echo QUEST_ADB_OK")
            log("ADB 测试 exitCode=${reply.exitCode}；返回：${reply.output.trim()}")
            if (reply.exitCode == 0) state("● ADB 通信正常")
        }
    }

    private fun scanUsb() {
        val devices = try { KadbUsb.devices(manager) } catch (t: Throwable) {
            log("USB 扫描失败：${t.message}"); return
        }
        if (devices.isEmpty()) { log("找不到 USB ADB 设备"); return }
        selected = devices.first()
        log("发现 USB ADB 设备：VID=${selected!!.vendorId}, PID=${selected!!.productId}")
        if (manager.hasPermission(selected!!)) connectUsb(selected!!)
        else askUsb(selected!!)
    }

    private fun askUsb(device: UsbDevice) {
        selected = device
        val intent = Intent(usbAction).setPackage(packageName)
        val pi = PendingIntent.getBroadcast(
            this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        manager.requestPermission(device, pi)
        log("请接受手机的 USB 授权弹窗；之后留意 Quest 内 USB 调试授权")
    }

    private fun connectUsb(device: UsbDevice) {
        if (!manager.hasPermission(device)) { askUsb(device); return }
        operation("USB 连接") {
            val session = KadbUsb.create(applicationContext, device)
            synchronized(this) { client?.close(); client = session }
            val reply = session.shell("echo QUEST_REMOTE_CONNECTED")
            check(reply.exitCode == 0) { reply.output }
            state("● USB ADB 已连接")
            log("USB 连接成功：${reply.output.trim()}")
        }
    }

    private fun connectWifi() {
        val ip = ipField.text.toString().trim()
        val port = portField.text.toString().toIntOrNull()
        if (ip.isEmpty() || ip.any { it.isWhitespace() } || port == null || port !in 1..65535) {
            log("请输入有效 IP 和端口"); return
        }
        operation("Wi-Fi 连接") {
            val session = Kadb.create(ip, port)
            synchronized(this) { client?.close(); client = session }
            val reply = session.shell("echo QUEST_REMOTE_CONNECTED")
            check(reply.exitCode == 0) { reply.output }
            state("● Wi-Fi ADB 已连接")
            log("Wi-Fi 已连接：$ip:$port")
        }
    }

    private fun copyLogs() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("QuestRemote diagnostics", logs.text.toString()))
        Toast.makeText(this, "诊断日志已复制", Toast.LENGTH_SHORT).show()
    }

    private fun shell(command: String, label: String) {
        if (client == null) { log("请先完成 USB 或 Wi-Fi ADB 连接"); return }
        operation(label) {
            val reply = (client ?: error("ADB 已断开")).shell(command)
            val output = reply.output.trim().ifEmpty { "(无输出)" }
            val containsError = output.contains("Error:", ignoreCase = true) ||
                output.contains("Exception", ignoreCase = true)
            val result = if (reply.exitCode == 0 && !containsError) "命令已发送（不代表VR窗口出现）"
                         else "可能失败，请检查以下输出"
            log("$label：$result，exitCode=${reply.exitCode}\n指令：$command\n返回：${output.take(1500)}")
            state("● ADB 已连接 / 请查看日志")
        }
    }

    private fun operation(name: String, action: () -> Unit) {
        if (busy) { log("上一个操作仍在执行"); return }
        busy = true
        state("● $name …")
        io.execute {
            try { action() }
            catch (t: Throwable) {
                log("$name 失败：${t.javaClass.simpleName}: ${t.message}")
                state("● 操作失败 / 请查看日志")
                if (name.endsWith("连接")) closeConnection()
            } finally { busy = false }
        }
    }

    private fun closeConnection() {
        val old = synchronized(this) { val c = client; client = null; c }
        Thread { try { old?.close() } catch (_: Throwable) {} }.start()
    }

    private fun state(value: String) { ui.post { status.text = value } }
    private fun log(value: String) { ui.post { logs.append("• $value\n\n") } }
    private fun px(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun gap(parent: LinearLayout, height: Int) {
        parent.addView(android.view.View(this), LinearLayout.LayoutParams(1, px(height)))
    }
    private fun text(parent: LinearLayout, value: String, size: Float, bold: Boolean = false): TextView {
        val item = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(white)
            setPadding(0, px(7), 0, px(7))
            if (bold) setTypeface(null, Typeface.BOLD)
        }
        parent.addView(item)
        return item
    }
    private fun field(parent: LinearLayout, initial: String, hintValue: String): EditText {
        val item = EditText(this).apply {
            setSingleLine(true)
            setText(initial)
            hint = hintValue
            setTextColor(white)
            setHintTextColor(Color.LTGRAY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        parent.addView(item, LinearLayout.LayoutParams(-1, px(52)))
        return item
    }
    private fun button(parent: LinearLayout, title: String, click: () -> Unit) {
        val item = Button(this).apply {
            text = title
            isAllCaps = false
            setOnClickListener { click() }
        }
        parent.addView(item, LinearLayout.LayoutParams(-1, px(54)))
    }
}
