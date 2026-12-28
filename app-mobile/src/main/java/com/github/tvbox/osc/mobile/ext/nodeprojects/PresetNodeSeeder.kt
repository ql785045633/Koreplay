package com.github.tvbox.osc.mobile.ext.nodeprojects

import android.content.Context
import android.util.Log
import android.util.Base64
import java.util.zip.ZipInputStream
import com.github.tvbox.osc.mobile.ext.nodeprojects.model.DependencyState
import com.github.tvbox.osc.mobile.ext.nodeprojects.model.PackageInspector
import com.github.tvbox.osc.mobile.ext.nodeprojects.model.ProjectConfig
import com.github.tvbox.osc.mobile.ext.nodeprojects.model.ProjectRecord
import com.github.tvbox.osc.mobile.ext.nodeprojects.model.ProjectStorageMode
import com.github.tvbox.osc.mobile.ext.nodeprojects.model.ProjectStore
import java.io.File

/**
 * BYD 车机版 DS node 服务包预置（仅车机 flavor）：
 * base64 资产首次解包到 Node 项目管理器的托管目录并登记项目，
 * 之后由 autoStartProjects 按配置自启。标记位保证用户删除后不复活。
 *
 * - 阅读源·Node聚合：零依赖，engines>=18，自启。
 * - 书架·图书馆：需 Node>=22.5（node:sqlite），内置 Node v24 满足，自启；
 *   包内 Windows 版 better_sqlite3.node 为残留文件，dist 未引用。
 * - 多聚聚合 djnode：tlsclientwrapper 依赖 koffi，包内只有 win32-x64
 *   原生库、安卓 arm64 缺失，相关平台功能大概率起不来，故预置但不自启，
 *   用户可在 Node 项目页手动启动验证，失败只影响该项目。
 */
object PresetNodeSeeder {

    private const val TAG = "PresetNodeSeeder"
    private const val PREFS = "byd_preset"
    private const val KEY_SEEDED = "ds_node_seeded_v1"

    private data class PresetProject(
        val id: String,
        val name: String,
        val asset: String,
        val workDir: String,
        val entry: String,
        val port: Int,
        val autoStart: Boolean,
    )

    private val presets = listOf(
        PresetProject(
            id = "preset-legado-node", name = "阅读源 · Node聚合",
            asset = "preset/ds-legado-node.zip.b64",
            workDir = "legado-node", entry = "index.js", port = 13000, autoStart = true,
        ),
        PresetProject(
            id = "preset-shelf", name = "书架 · 图书馆",
            asset = "preset/ds-shelf.zip.b64",
            workDir = "legado-shelf-library", entry = "dist/index.js", port = 5269, autoStart = true,
        ),
        PresetProject(
            id = "preset-djnode", name = "多聚聚合-node版",
            asset = "preset/ds-djnode.zip.b64",
            workDir = "djnode", entry = "index.js", port = 5689, autoStart = false,
        ),
    )

    /** 在后台线程调用；失败只记日志。 */
    fun seed(context: Context) {
        // 扩展层不直接引用本体 BuildConfig（release 拆分编译），反射读取 TV 门控
        val tvMode = runCatching {
            Class.forName("com.github.tvbox.osc.mobile.BuildConfig")
                .getField("TV_MODE").getBoolean(null)
        }.getOrDefault(false)
        if (tvMode) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_SEEDED, false)) return
        val store = ProjectStore(app)
        var allOk = true
        for (preset in presets) {
            runCatching { seedOne(app, store, preset) }
                .onFailure {
                    allOk = false
                    Log.e(TAG, "seed ${preset.id} failed", it)
                }
        }
        // 全部成功才落标记；失败的下次启动重试，已登记的跳过。
        if (allOk) prefs.edit().putBoolean(KEY_SEEDED, true).apply()
    }

    private fun seedOne(context: Context, store: ProjectStore, preset: PresetProject) {
        if (store.get(preset.id) != null) return
        val dir = store.projectDirectory(preset.id)
        if (!File(dir, preset.workDir).isDirectory) {
            val staging = File(context.cacheDir, "${preset.id}.zip")
            decodeAsset(context, preset.asset, staging)
            try {
                extractZip(staging, dir)
            } finally {
                staging.delete()
            }
        }
        val workDir = File(dir, preset.workDir)
        require(workDir.isDirectory) { "预置包缺少工作目录 ${preset.workDir}" }
        val packageInfo = PackageInspector.inspect(workDir)
        val hasNodeModules = File(workDir, "node_modules").isDirectory
        store.save(
            ProjectRecord(
                id = preset.id,
                name = preset.name,
                directory = dir.absolutePath,
                packageInfo = packageInfo,
                config = ProjectConfig(
                    entry = preset.entry,
                    cwd = preset.workDir,
                    port = preset.port,
                    serviceMode = true,
                    autoRestart = preset.autoStart,
                    autoStart = preset.autoStart,
                ),
                dependencyState = when {
                    !packageInfo.hasDependencies -> DependencyState.NOT_REQUIRED
                    hasNodeModules -> DependencyState.INSTALLED
                    else -> DependencyState.MISSING
                },
                storageMode = ProjectStorageMode.MANAGED,
            )
        )
        Log.i(TAG, "seeded ${preset.id} autoStart=${preset.autoStart}")
    }

    private fun decodeAsset(context: Context, asset: String, target: File) {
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

    private fun extractZip(zip: File, dir: File) {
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
