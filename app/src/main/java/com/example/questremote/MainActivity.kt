package com.example.questremote

import android.app.Activity
import android.app.PendingIntent
import android.content.*
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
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
    private lateinit var urlField: EditText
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
            setPadding(px(20), px(24), px(20), px(32))
        }
        scroll.addView(root)
        setContentView(scroll)
        text(root, "QUEST REMOTE", 27f, true)
        text(root, "Android 手机 → Quest 2 ADB 控制 · 诊断版 v0.2", 13f)
        gap(root, 20)
        status = text(root, "● 尚未连接", 16f, true)
        gap(root, 18)
        text(root, "USB 连接", 19f, true)
        button(root, "搜索 USB 设备并授权") { scanUsb() }
        button(root, "连接 USB ADB") {
            val d = selected ?: KadbUsb.devices(manager).firstOrNull()
            if (d == null) log("未发现 USB ADB 接口；请检查 OTG、数据线和开发者模式")
            else if (manager.hasPermission(d)) connectUsb(d)
            else askUsb(d)
        }
        gap(root, 16)
        text(root, "Quest 浏览器", 19f, true)
        urlField = field(root, "https://www.google.com", "网址（http 或 https）")
        button(root, "① 检查 ADB 与 Quest 组件") { diagnose() }
        button(root, "② 浏览器：Meta VIEW 启动") { openBrowser("view") }
        button(root, "③ 浏览器：VR Shell 传统启动") { openBrowser("classic") }
        button(root, "④ 浏览器：直接启动 PanelActivity") { openBrowser("panel") }
        button(root, "唤醒屏幕") { shell("input keyevent KEYCODE_WAKEUP", "唤醒屏幕") }
        button(root, "尝试启动 VR Shell") {
            shell("am start -n com.oculus.vrshell/.MainActivity", "启动 VR Shell")
        }
        button(root, "复制完整诊断日志") { copyLogs() }
        button(root, "断开连接") { closeConnection(); state("● 尚未连接"); log("连接已断开") }
        gap(root, 15)
        text(root, "Wi-Fi ADB（需要先启用 TCP ADB）", 18f, true)
        ipField = field(root, "", "Quest 的 IP 地址")
        portField = field(root, "5555", "端口")
        portField.inputType = InputType.TYPE_CLASS_NUMBER
        button(root, "Wi-Fi 连接") { connectWifi() }
        gap(root, 18)
        text(root, "连接日志", 18f, true)
        logs = text(root, "", 12f)
        logs.setTextIsSelectable(true)
        logs.setPadding(px(12), px(12), px(12), px(12))
        logs.setBackgroundColor(panel)
        gap(root, 12)
        text(root, "使用顺序：先连接 → 点①检查 → 依次试②③④。ADB 返回成功仅表示命令已送达，不代表 VR 窗口实际出现。首次连接须在 Quest 内允许 USB 调试。", 12f)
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

    private fun openBrowser(mode: String) {
        val target = urlField.text.toString().trim()
        val uri = try { Uri.parse(target) } catch (t: Throwable) { null }
        if (uri == null || (uri.scheme != "https" && uri.scheme != "http") || uri.host.isNullOrBlank()) {
            log("请输入完整的 http:// 或 https:// URL"); return
        }
        val quoted = "'" + target.replace("'", "'\\''") + "'"
        val (label, command) = when (mode) {
            "view" -> "Meta VIEW" to
                "am start -a android.intent.action.VIEW -n com.oculus.vrshell/.MainActivity -d apk://com.oculus.browser -e uri $quoted"
            "panel" -> "Browser PanelActivity" to
                "am start -n com.oculus.browser/.PanelActivity -a android.intent.action.VIEW -d $quoted"
            else -> "VR Shell 传统方式" to
                "am start -n com.oculus.vrshell/.MainActivity -d apk://com.oculus.browser -e uri $quoted"
        }
        shell(command, label)
    }

    private fun diagnose() {
        if (client == null) { log("诊断无法执行：尚未连接 ADB"); return }
        operation("检查 Quest") {
            val device = client ?: error("ADB 已断开")
            val commands = listOf(
                "ADB 通信" to "echo QUEST_REMOTE_ALIVE",
                "设备型号" to "getprop ro.product.model",
                "系统版本" to "getprop ro.build.version.release",
                "VR Shell 安装" to "pm path com.oculus.vrshell",
                "Browser 安装" to "pm path com.oculus.browser",
                "屏幕状态" to "dumpsys power | grep -i -E 'wakefulness|display power' | head -n 12",
                "前台窗口" to "dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity|com.oculus.browser|com.oculus.vrshell' | head -n 12"
            )
            for ((title, cmd) in commands) {
                try {
                    val reply = device.shell(cmd)
                    val value = reply.output.trim().ifEmpty { "(无输出)" }
                    log("$title [exit=${reply.exitCode}]: ${value.take(1100)}")
                } catch (t: Throwable) {
                    log("$title [异常]: ${t.javaClass.simpleName}: ${t.message}")
                }
            }
            state("● 诊断完成 / 查看日志")
            log("诊断完成。请复制日志用于排查；设备版本和进程信息已列出。")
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
