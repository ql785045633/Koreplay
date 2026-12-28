package com.github.tvbox.osc.mobile

import android.content.Context
import android.util.Base64
import android.util.Log
import com.github.tvbox.osc.util.HawkConfig
import com.github.tvbox.osc.util.HistoryHelper
import com.orhanobut.hawk.Hawk
import java.io.File
import java.net.Socket
import java.util.zip.ZipInputStream
import org.json.JSONObject

/**
 * BYD 车机版预置包播种（仅车机 flavor，TV 版不播种）：
 *
 * - JmwPower VPM 插件市场：assets/preset/jmwpower.vpm.b64 解码后走
 *   VpmRuntime 完整验签安装，首次自动启用；标记位保证用户卸载后不复活。
 * - DS binary 服务包（plugin.json + arm64 ELF）：Koreplay 本体没有 DSPlayer
 *   宿主，这里做最小托管——首次解包到 filesDir/preset-ds/<id>，每次启动
 *   若端口未监听则拉起进程，并预置一条 web:// 接口行指向本地服务。
 *   targetSdk 28 允许执行应用私有目录内的 ELF；若车机 SELinux 拦截，
 *   进程起不来只记日志，不影响主应用（真机待验证）。
 * - DS node 服务包由 nodeprojects 扩展的 PresetNodeSeeder 播种到
 *   Node 项目管理器，本文件不处理。
 *
 * 预置包以 base64 文本资产随 APK 打包（仓库经 push-files 推送二进制
 * 不可靠），首次启动流式解码，不常驻内存。
 */
object PresetSeeder {

    private const val TAG = "PresetSeeder"
    private const val PREFS = "byd_preset"
    private const val KEY_VPM_SEEDED = "jmwpower_vpm_seeded_v1"
    private const val KEY_DS_SEEDED = "ds_binary_seeded_v1"

    private data class BinaryService(
        val id: String,
        val asset: String,
        val lineName: String,
        val port: Int,
    )

    private val binaryServices = listOf(
        BinaryService("musick", "preset/ds-musick.zip.b64", "MusicK", 2591),
        BinaryService("duojudrama", "preset/ds-duojudrama.zip.b64", "多聚短剧", 2593),
        BinaryService("tgdrama", "preset/ds-tgdrama.zip.b64", "TG短剧库", 5278),
        BinaryService("huangli", "preset/ds-huangli.zip.b64", "老黄历", 5261),
        BinaryService("chinaciv", "preset/ds-chinaciv.zip.b64", "文明中国", 5260),
    )

    private val processes = mutableMapOf<String, Process>()

    /** 在后台线程调用；任何失败只记日志，不阻断启动。 */
    fun seed(context: Context) {
        if (BuildConfig.TV_MODE) return
        val app = context.applicationContext
        runCatching { seedVpm(app) }.onFailure { Log.e(TAG, "seed vpm failed", it) }
        runCatching { seedBinaryServices(app) }.onFailure { Log.e(TAG, "seed ds binary failed", it) }
    }

    private fun seedVpm(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_VPM_SEEDED, false)) return
        val staged = File(context.cacheDir, "preset-jmwpower.vpm")
        decodeAsset(context, "preset/jmwpower.vpm.b64", staged)
        try {
            val installed = com.github.tvbox.osc.mobile.plugins.vpm.VpmRuntime.installPresetFile(staged)
            Log.i(TAG, "jmwpower vpm preset installed=$installed")
            // 安装成功或已存在都落标记：用户之后卸载不复活。
            prefs.edit().putBoolean(KEY_VPM_SEEDED, true).apply()
        } finally {
            staged.delete()
        }
    }

    private fun seedBinaryServices(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val firstSeed = !prefs.getBoolean(KEY_DS_SEEDED, false)
        val root = File(context.filesDir, "preset-ds")
        for (service in binaryServices) {
            runCatching {
                val dir = File(root, service.id)
                if (firstSeed || !File(dir, "plugin.json").isFile) {
                    extractPresetZip(context, service.asset, dir)
                    prepareBinary(dir)
                }
                startService(dir, service)
            }.onFailure { Log.e(TAG, "ds service ${service.id} failed", it) }
        }
        if (firstSeed) {
            seedApiLines()
            prefs.edit().putBoolean(KEY_DS_SEEDED, true).apply()
        }
    }

    /** 预置 web:// 接口行指向本地 DS 服务；只播种一次，用户删掉不加回。 */
    private fun seedApiLines() {
        val existing: ArrayList<String> = Hawk.get(HawkConfig.API_LINE_LIST, ArrayList())
        val existingUrls = existing.map { HistoryHelper.getApiLineUrl(it) }.toMutableSet()
        val merged = ArrayList(existing)
        for (service in binaryServices) {
            val url = "web://http://127.0.0.1:${service.port}/"
            if (existingUrls.add(url)) {
                merged.add(HistoryHelper.buildApiLine(service.lineName, url))
            }
        }
        Hawk.put(HawkConfig.API_LINE_LIST, merged)
    }

    /**
     * plugin.json 的 binaries.android 指向 ELF。个别包 zip 条目名是未置
     * UTF-8 标志的中文，解包后文件名与清单对不上：清单路径不存在时，
     * 取目录内最大的 ELF 文件复制到清单路径。
     */
    private fun prepareBinary(dir: File) {
        val manifest = JSONObject(File(dir, "plugin.json").readText(Charsets.UTF_8))
        val declared = manifest.optJSONObject("binaries")?.optString("android").orEmpty()
        require(declared.isNotBlank()) { "plugin.json 缺少 binaries.android" }
        val target = File(dir, declared)
        if (!target.isFile) {
            val elf = dir.walkTopDown().filter { it.isFile && isElf(it) }
                .maxByOrNull { it.length() }
                ?: error("预置包内未找到 ELF 可执行文件")
            target.parentFile?.mkdirs()
            elf.copyTo(target, overwrite = true)
        }
        target.setExecutable(true, false)
    }

    private fun isElf(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val magic = ByteArray(4)
            input.read(magic) == 4 &&
                magic[0] == 0x7F.toByte() && magic[1] == 'E'.code.toByte() &&
                magic[2] == 'L'.code.toByte() && magic[3] == 'F'.code.toByte()
        }
    }.getOrDefault(false)

    private fun startService(dir: File, service: BinaryService) {
        synchronized(processes) {
            if (processes[service.id]?.isAlive == true) return
        }
        if (portListening(service.port)) {
            Log.i(TAG, "ds service ${service.id} already listening on ${service.port}")
            return
        }
        val manifest = JSONObject(File(dir, "plugin.json").readText(Charsets.UTF_8))
        val declared = manifest.optJSONObject("binaries")?.optString("android").orEmpty()
        val binary = File(dir, declared)
        require(binary.isFile) { "ELF 不存在：$declared" }
        binary.setExecutable(true, false)
        val params = manifest.optString("params").split(Regex("\\s+")).filter { it.isNotBlank() }
        val env = manifest.optJSONObject("env")
        val builder = ProcessBuilder(listOf(binary.absolutePath) + params)
            .directory(dir)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(File(dir, "service.log")))
        if (env != null) {
            val keys = env.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                builder.environment()[key] = env.optString(key)
            }
        }
        val process = builder.start()
        synchronized(processes) { processes[service.id] = process }
        Log.i(TAG, "ds service ${service.id} started pid=${runCatching { process.pid() }.getOrNull()}")
    }

    private fun portListening(port: Int): Boolean = runCatching {
        Socket("127.0.0.1", port).use { true }
    }.getOrDefault(false)

    /** 解码 base64 资产到目标文件（最大约 15 MB 文本，整包解码）。 */
    internal fun decodeAsset(context: Context, asset: String, target: File) {
        target.parentFile?.mkdirs()
        val parts = generateSequence(1) { it + 1 }
            .map { "$asset.$it" }
            .takeWhile { runCatching { context.assets.open(it).close() }.isSuccess }
            .toList()
        val text = if (parts.isEmpty()) {
            context.assets.open(asset).use { it.readBytes() }
        } else {
            parts.fold(ByteArray(0)) { acc, part -> acc + context.assets.open(part).use { it.readBytes() } }
        }
        target.writeBytes(Base64.decode(text, Base64.DEFAULT))
    }

    private fun extractPresetZip(context: Context, asset: String, dir: File) {
        val staging = File(context.cacheDir, "preset-${dir.name}.zip")
        decodeAsset(context, asset, staging)
        try {
            extractZip(staging, dir)
        } finally {
            staging.delete()
        }
    }

    internal fun extractZip(zip: File, dir: File) {
        dir.mkdirs()
        val rootPath = dir.canonicalPath
        ZipInputStream(zip.inputStream().buffered(), Charsets.UTF_8).use { input ->
            var entry = input.nextEntry
            while (entry != null) {
                val out = File(dir, entry.name)
                require(out.canonicalPath.startsWith(rootPath + File.separator) ||
                    out.canonicalPath == rootPath) { "zip 条目路径穿越：${entry.name}" }
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                }
                input.closeEntry()
                entry = input.nextEntry
            }
        }
    }
}
