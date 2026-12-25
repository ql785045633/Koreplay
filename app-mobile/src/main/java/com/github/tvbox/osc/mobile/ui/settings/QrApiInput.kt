package com.github.tvbox.osc.mobile.ui.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.os.HandlerThread
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * 扫码输入接口：
 * 1) 显示二维码——App 起局域网 HTTP 配对页，手机扫码打开网页填接口地址提交；
 * 2) 摄像头扫码——扫接口 URL / 名称\tURL / JSON 二维码直接加入列表。
 * entries 为 (名称, URL) 列表；onReceived 返回实际加入条数。
 */

/** 解析扫码/网页提交的文本为接口条目。支持 JSON、名称\tURL、名称|URL、纯 URL，多行多条。 */
fun parseApiEntries(text: String): List<Pair<String, String>> {
    val raw = text.trim()
    if (raw.isEmpty()) return emptyList()
    if (raw.startsWith("{") || raw.startsWith("[")) {
        runCatching {
            val out = mutableListOf<Pair<String, String>>()
            fun addObj(o: JSONObject) {
                val url = o.optString("url").ifBlank { o.optString("api") }.trim()
                if (isApiUrl(url)) out += o.optString("name").trim().ifBlank { defaultName(url) } to url
            }
            if (raw.startsWith("[")) {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let(::addObj)
            } else {
                val obj = JSONObject(raw)
                val lines = obj.optJSONArray("lines") ?: obj.optJSONArray("apis")
                if (lines != null) {
                    for (i in 0 until lines.length()) {
                        val item = lines.opt(i)
                        if (item is JSONObject) addObj(item)
                        else if (item is String) out += parseApiEntries(item)
                    }
                } else addObj(obj)
            }
            if (out.isNotEmpty()) return out.distinctBy { it.second }
        }
    }
    val out = mutableListOf<Pair<String, String>>()
    raw.lines().forEach { line ->
        val s = line.trim()
        if (s.isEmpty()) return@forEach
        val sep = when {
            '\t' in s -> '\t'
            '|' in s -> '|'
            else -> null
        }
        if (sep != null) {
            val name = s.substringBefore(sep).trim()
            val url = s.substringAfter(sep).trim()
            if (isApiUrl(url)) out += name.ifBlank { defaultName(url) } to url
        } else if (isApiUrl(s)) {
            out += defaultName(s) to s
        } else {
            // 名称 空格 URL
            val idx = s.lastIndexOf(' ')
            if (idx > 0) {
                val url = s.substring(idx + 1).trim()
                if (isApiUrl(url)) out += s.substring(0, idx).trim() to url
            }
        }
    }
    return out.distinctBy { it.second }
}

private fun isApiUrl(s: String): Boolean =
    (s.startsWith("http://") || s.startsWith("https://")) && s.length > 10 && ' ' !in s

private fun defaultName(url: String): String =
    runCatching { java.net.URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: "扫码接口"

private fun lanIpv4(): String? {
    val candidates = mutableListOf<Pair<Int, String>>()
    runCatching {
        val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
        for (iface in ifaces) {
            if (!iface.isUp || iface.isLoopback) continue
            for (addr in iface.inetAddresses) {
                if (addr is Inet4Address && addr.isSiteLocalAddress) {
                    val score = when {
                        iface.name.startsWith("wlan") -> 0
                        iface.name.startsWith("eth") -> 1
                        else -> 2
                    }
                    candidates += score to addr.hostAddress!!
                }
            }
        }
    }
    return candidates.minByOrNull { it.first }?.second
}

private fun qrBitmap(data: String, size: Int = 640): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(data, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size)
    for (y in 0 until size) for (x in 0 until size) {
        pixels[y * size + x] = if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }
    Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}.getOrNull()

/** 局域网配对服务：随机端口 + 一次性 token（随弹窗生成，关弹窗即停）。 */
private class QrPairServer(
    private val token: String,
    private val onEntries: (List<Pair<String, String>>, Boolean) -> Int,
) {
    @Volatile private var running = false
    private var socket: ServerSocket? = null
    val port: Int get() = socket?.localPort ?: 0

    fun start(): Boolean = runCatching {
        socket = ServerSocket(0)
        running = true
        thread(isDaemon = true, name = "qr-pair") {
            while (running) {
                val client = runCatching { socket?.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { handle(client) } }
            }
        }
        true
    }.getOrDefault(false)

    fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
    }

    private fun handle(client: Socket) {
        client.use { c ->
            c.soTimeout = 10_000
            val reader = BufferedReader(InputStreamReader(c.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(' ')
            val method = parts.getOrNull(0) ?: return
            val path = parts.getOrNull(1) ?: "/"
            var contentLength = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", true)) {
                    contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                }
            }
            val body = if (contentLength > 0) {
                val buf = CharArray(contentLength.coerceAtMost(64 * 1024))
                var read = 0
                while (read < buf.size) {
                    val n = reader.read(buf, read, buf.size - read)
                    if (n < 0) break
                    read += n
                }
                String(buf, 0, read)
            } else ""
            val query = path.substringAfter('?', "")
            val form = parseForm(body)
            val given = form["t"] ?: parseForm(query)["t"]
            val html: String
            if (given != token) {
                html = page("链接已失效", "<p>请回到电视/车机重新打开扫码输入，再扫一次二维码。</p>")
            } else if (method == "POST") {
                val entries = parseApiEntries(form["lines"].orEmpty())
                val added = if (entries.isEmpty()) 0 else onEntries(entries, form["active"] == "1")
                html = if (added > 0) page(
                    "已添加 $added 条接口",
                    "<p>接口已加入列表，可以回到电视/车机查看。需要继续添加可返回上一页。</p>" +
                        "<p><a href=\"/?t=$token\">继续添加</a></p>",
                ) else page("没有可添加的接口", "<p>请检查地址是否以 http:// 或 https:// 开头。</p><p><a href=\"/?t=$token\">返回重试</a></p>")
            } else {
                html = page(
                    "添加接口",
                    """
                    <form method="post" action="/add">
                    <input type="hidden" name="t" value="$token">
                    <p>每行一条，格式：名称|接口地址（名称可省略，只填地址也可以）</p>
                    <textarea name="lines" rows="6" placeholder="牛二|https://example.com/index.js.md5"></textarea>
                    <label><input type="checkbox" name="active" value="1" checked> 添加后设为当前接口（第一条）</label>
                    <button type="submit">提交到电视/车机</button>
                    </form>
                    """.trimIndent(),
                )
            }
            val bytes = html.toByteArray(Charsets.UTF_8)
            val out = c.getOutputStream()
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                    "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray()
            )
            out.write(bytes)
            out.flush()
        }
    }

    private fun parseForm(s: String): Map<String, String> =
        s.split('&').filter { it.contains('=') }.associate {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to
                URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }

    private fun page(title: String, body: String): String = """
        <!DOCTYPE html><html lang="zh-CN"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>$title</title><style>
        body{font-family:sans-serif;margin:24px;background:#111;color:#eee}
        textarea{width:100%;box-sizing:border-box;font-size:16px;padding:10px;border-radius:8px}
        button{width:100%;padding:14px;font-size:17px;margin-top:16px;border:0;border-radius:8px;background:#0aa;color:#fff}
        label{display:block;margin-top:14px;font-size:16px} a{color:#4dd}
        </style></head><body><h2>$title</h2>$body</body></html>
    """.trimIndent()
}

/** 显示二维码弹窗：手机扫码打开局域网配对页输入接口。 */
@Composable
fun QrPairDialog(
    onDismiss: () -> Unit,
    onReceived: (List<Pair<String, String>>, Boolean) -> Int,
) {
    var received by remember { mutableIntStateOf(0) }
    val token = remember {
        val bytes = ByteArray(9).also { SecureRandom().nextBytes(it) }
        bytes.joinToString("") { "%02x".format(it) }
    }
    val server = remember {
        QrPairServer(token) { entries, active ->
            val added = onReceived(entries, active)
            if (added > 0) received += added
            added
        }
    }
    val ip = remember { lanIpv4() }
    val started = remember { ip != null && server.start() }
    DisposableEffect(Unit) { onDispose { server.stop() } }
    val url = if (started && ip != null) "http://$ip:${server.port}/?t=$token" else null
    val bitmap = remember(url) { url?.let { qrBitmap(it) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("扫码输入接口", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                if (url == null || bitmap == null) {
                    Text("未获取到局域网地址，请确认设备已连接 Wi-Fi / 网线后重试。", fontSize = 15.sp)
                } else {
                    Text("手机扫码（与本设备同一 Wi-Fi），在网页里填接口地址提交", fontSize = 15.sp)
                    Spacer(Modifier.height(14.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(12.dp),
                    ) {
                        Image(bitmap.asImageBitmap(), contentDescription = "配对二维码", modifier = Modifier.size(280.dp))
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(url, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (received > 0) {
                        Spacer(Modifier.height(8.dp))
                        Text("已收到 $received 条接口", fontSize = 15.sp, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

fun hasCamera(context: Context): Boolean =
    context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

/** 摄像头扫码弹窗：扫接口二维码直接加入。无摄像头设备不显示入口（调用方判断）。 */
@Composable
fun QrScanDialog(
    onDismiss: () -> Unit,
    onReceived: (List<Pair<String, String>>, Boolean) -> Int,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var denied by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { ok -> granted = ok; denied = !ok }
    androidx.compose.runtime.LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("扫码添加接口", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                when {
                    granted -> {
                        Text("把接口二维码对准取景框", fontSize = 15.sp)
                        Spacer(Modifier.height(12.dp))
                        CameraPreview(
                            modifier = Modifier.fillMaxWidth().height(320.dp)
                                .clip(RoundedCornerShape(12.dp)),
                            onDecoded = { text ->
                                val entries = parseApiEntries(text)
                                if (entries.isNotEmpty()) {
                                    // 解码回调在相机线程，切回主线程再更新 UI
                                    Handler(Looper.getMainLooper()).post {
                                        onReceived(entries, true)
                                        onDismiss()
                                    }
                                }
                            },
                        )
                    }
                    denied -> Text("未授予摄像头权限，无法扫码。可在系统设置里开启后重试。", fontSize = 15.sp)
                    else -> Text("正在请求摄像头权限…", fontSize = 15.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@SuppressLint("MissingPermission")
@Composable
private fun CameraPreview(modifier: Modifier, onDecoded: (String) -> Unit) {
    val context = LocalContext.current
    val controller = remember { CameraQrController(context, onDecoded) }
    DisposableEffect(Unit) { onDispose { controller.close() } }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).also { view ->
                view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        st.setDefaultBufferSize(1280, 720)
                        controller.start(Surface(st))
                    }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        controller.close()
                        return true
                    }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
            }
        },
    )
}

private class CameraQrController(
    private val context: Context,
    private val onDecoded: (String) -> Unit,
) {
    private val thread = HandlerThread("qr-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val done = AtomicBoolean(false)
    @Volatile private var closed = false
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    @Volatile private var lastDecodeAt = 0L

    @SuppressLint("MissingPermission")
    fun start(preview: Surface) {
        if (closed) return
        val manager = context.getSystemService(CameraManager::class.java) ?: return
        val cameraId = runCatching {
            manager.cameraIdList.firstOrNull {
                manager.getCameraCharacteristics(it)
                    .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: manager.cameraIdList.firstOrNull()
        }.getOrNull() ?: return
        val imageReader = ImageReader.newInstance(1280, 720, ImageFormat.YUV_420_888, 2)
        reader = imageReader
        imageReader.setOnImageAvailableListener({ r ->
            val image = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                if (done.get() || now - lastDecodeAt < 200) return@setOnImageAvailableListener
                lastDecodeAt = now
                decode(image)?.let { text ->
                    if (done.compareAndSet(false, true)) onDecoded(text)
                }
            } finally {
                image.close()
            }
        }, handler)
        runCatching {
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (closed) { camera.close(); return }
                    device = camera
                    val surfaces = listOf(preview, imageReader.surface)
                    @Suppress("DEPRECATION")
                    camera.createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            if (closed) { s.close(); return }
                            session = s
                            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(preview)
                                addTarget(imageReader.surface)
                                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                            }.build()
                            runCatching { s.setRepeatingRequest(request, null, handler) }
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) = Unit
                    }, handler)
                }
                override fun onDisconnected(camera: CameraDevice) { camera.close() }
                override fun onError(camera: CameraDevice, error: Int) { camera.close() }
            }, handler)
        }
    }

    private fun decode(image: android.media.Image): String? = runCatching {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val width = image.width
        val height = image.height
        val data = ByteArray(width * height)
        val row = ByteArray(rowStride)
        for (y in 0 until height) {
            buffer.position(y * rowStride)
            val len = minOf(rowStride, buffer.remaining())
            buffer.get(row, 0, len)
            System.arraycopy(row, 0, data, y * width, minOf(width, len))
        }
        val source = PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false)
        val reader = MultiFormatReader().apply {
            setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
        }
        reader.decode(BinaryBitmap(HybridBinarizer(source))).text
    }.getOrNull()

    fun close() {
        if (closed) return
        closed = true
        runCatching { session?.close() }
        runCatching { device?.close() }
        runCatching { reader?.close() }
        thread.quitSafely()
    }
}
