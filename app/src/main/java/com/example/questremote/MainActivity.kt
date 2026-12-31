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
        text(root, "Android 手机 → Quest 2 ADB 控制", 13f)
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
        button(root, "打开浏览器") { openBrowser() }
        button(root, "唤醒屏幕") { shell("input keyevent KEYCODE_WAKEUP", "唤醒屏幕") }
        button(root, "尝试启动 VR Shell") {
            shell("am start -n com.oculus.vrshell/.MainActivity", "启动 VR Shell")
        }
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
        text(root, "首次连接须在 Quest 内允许 USB 调试。此 App 无法绕过授权；VR Shell 故障时不保证浏览器可见。", 12f)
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

    private fun openBrowser() {
        val target = urlField.text.toString().trim()
        val uri = try { Uri.parse(target) } catch (t: Throwable) { null }
        if (uri == null || (uri.scheme != "https" && uri.scheme != "http") || uri.host.isNullOrBlank()) {
            log("请输入完整的 http:// 或 https:// URL"); return
        }
        val quoted = "'" + target.replace("'", "'\\''") + "'"
        val cmd = "am start -n com.oculus.vrshell/.MainActivity " +
            "-a android.intent.action.MAIN -d apk://com.oculus.browser -e uri $quoted"
        shell(cmd, "启动 Quest 浏览器")
    }

    private fun shell(command: String, label: String) {
        if (client == null) { log("请先完成 USB 或 Wi-Fi ADB 连接"); return }
        operation(label) {
            val reply = (client ?: error("ADB 已断开")).shell(command)
            log("$label: ${if (reply.exitCode == 0) "成功" else "失败(${reply.exitCode})"} ${reply.output.trim().take(600)}")
            state("● ADB 已连接")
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
