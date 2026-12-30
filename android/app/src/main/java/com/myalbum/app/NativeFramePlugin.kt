package com.myalbum.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import androidx.core.content.FileProvider
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import androidx.activity.result.ActivityResult
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin
import java.io.File

/**
 * v2.0.0 NativeFrame 플러그인 (신규 작성).
 * JS 인터페이스: saveDeviceFiles({kind}), keepScreenOn({on}), openInApp({url}),
 * diag({msg}), consumePickRecovery().
 * 콜백: window.__onNativeFilesSaved, window.__onMassProgress, window.__onMemoryTrim.
 */
@CapacitorPlugin(name = "NativeFrame")
class NativeFramePlugin : Plugin() {

    override fun load() {
        ImportEngine.jsEval = { script ->
            activity?.runOnUiThread {
                try {
                    bridge?.webView?.evaluateJavascript(script, null)
                } catch (e: Exception) {
                    Log.w(TAG, "evaluateJavascript failed: ${e.message}")
                }
            }
        }
    }

    @PluginMethod
    fun saveDeviceFiles(call: PluginCall) {
        val kind = call.getString("kind", "photo") ?: "photo"
        val mode = call.getString("mode", "multi") ?: "multi"
        if (ImportEngine.isRunning()) {
            call.resolve(JSObject().put("started", false).put("busy", true))
            return
        }
        val intent = if (mode == "tree") {
            // 대량 가져오기: 폴더 하나만 받아 네이티브에서 열거한다.
            // 수천 장 다중 선택 결과 인텐트는 Binder 한계로 선택 직후 죽을 수 있다.
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                )
            }
        } else {
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                )
                if (kind == "audio") {
                    type = "*/*" // 모든 음악 파일 선택 허용 (v1.1.0 결정 유지)
                } else {
                    type = "image/*"
                }
            }
        }
        call.data.put("kind", kind)
        call.data.put("mode", mode)
        startActivityForResult(call, intent, "pickResult")
    }

    @ActivityCallback
    fun pickResult(call: PluginCall?, result: ActivityResult) {
        if (call == null) return
        // 어떤 예외도 앱을 죽이지 않는다 (구형 기기에서 선택 직후 크래시 방지)
        try {
            val kind = call.getString("kind", "photo") ?: "photo"
            val mode = call.getString("mode", "multi") ?: "multi"
            if (result.resultCode != Activity.RESULT_OK || result.data == null) {
                call.resolve(JSObject().put("cancelled", true))
                return
            }
            val data = result.data!!
            if (mode == "tree") {
                val treeUri = data.data
                if (treeUri == null) {
                    call.resolve(JSObject().put("cancelled", true))
                    return
                }
                ImportEngine.startTreeJob(context, kind, treeUri)
                call.resolve(
                    JSObject().put("started", true).put("total", -1).put("kind", kind)
                )
                return
            }
            val uris = mutableListOf<Uri>()
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    try { clip.getItemAt(i).uri?.let { uris.add(it) } }
                    catch (e: Exception) { Log.w(TAG, "clip item skipped: ${e.message}") }
                }
            } else {
                data.data?.let { uris.add(it) }
            }
            if (uris.isEmpty()) {
                call.resolve(JSObject().put("cancelled", true))
                return
            }
            // 무거운 처리는 ImportEngine 백그라운드에서. 여기서는 즉시 resolve.
            ImportEngine.startJob(context, kind, uris)
            call.resolve(
                JSObject().put("started", true).put("total", uris.size).put("kind", kind)
            )
        } catch (e: Exception) {
            Log.e(TAG, "pickResult failed", e)
            try { call.resolve(JSObject().put("cancelled", true).put("error", e.message ?: "pick failed")) }
            catch (e2: Exception) { Log.w(TAG, "pickResult resolve failed: ${e2.message}") }
        }
    }

    @PluginMethod
    fun keepScreenOn(call: PluginCall) {
        val on = call.getBoolean("on", false) ?: false
        activity?.runOnUiThread {
            try {
                if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } catch (e: Exception) {
                Log.w(TAG, "keepScreenOn failed: ${e.message}")
            }
        }
        call.resolve()
    }

    @PluginMethod
    fun openInApp(call: PluginCall) {
        val url = call.getString("url") ?: run { call.resolve(); return }
        try {
            if (url.startsWith("http://") || url.startsWith("https://")) {
                val intent = Intent(context, InAppWebActivity::class.java)
                    .putExtra(InAppWebActivity.EXTRA_URL, url)
                activity.startActivity(intent)
            } else {
                // mailto:, tg:// 등 커스텀 스킴은 OS 핸들러로
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                activity.startActivity(intent)
            }
        } catch (e: Exception) {
            Log.w(TAG, "openInApp failed: ${e.message}")
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e2: Exception) {
                Log.w(TAG, "openInApp fallback failed: ${e2.message}")
            }
        }
        call.resolve()
    }

    @PluginMethod
    fun diag(call: PluginCall) {
        val msg = call.getString("msg", "") ?: ""
        Log.i("MyAlbumDiag", msg)
        try {
            val f = File(context.filesDir, "diag.log")
            if (f.length() > 512 * 1024) f.writeText("")
            f.appendText("${System.currentTimeMillis()} $msg\n")
        } catch (e: Exception) {
            Log.w(TAG, "diag write failed: ${e.message}")
        }
        call.resolve()
    }

    @PluginMethod
    fun consumePickRecovery(call: PluginCall) {
        val resumed = ImportEngine.resumeIfNeeded(context)
        if (resumed == null) {
            call.resolve(JSObject().put("resumed", false))
        } else {
            val (kind, done, total) = resumed
            call.resolve(
                JSObject().put("resumed", true).put("kind", kind)
                    .put("done", done).put("total", total)
            )
        }
    }

    /**
     * v2.0.6: 새 버전 APK를 앱 안에서 다운로드해 설치 화면까지 연다.
     * 진행률은 window.__onUpdateProgress({percent}) 콜백.
     * 설치 허용(알 수 없는 앱)이 없으면 허용 설정 화면을 열고 needPermission 반환.
     */
    @PluginMethod
    fun downloadAndInstallApk(call: PluginCall) {
        val url = call.getString("url") ?: run {
            call.resolve(JSObject().put("ok", false).put("error", "no-url")); return
        }
        val rawName = call.getString("name", "MyAlbum_Update_Android.apk") ?: "MyAlbum_Update_Android.apk"
        val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        if (!safeName.endsWith("_Android.apk", ignoreCase = true)) {
            call.resolve(JSObject().put("ok", false).put("error", "bad-name")); return
        }
        if (updateDownloadRunning) {
            call.resolve(JSObject().put("ok", false).put("error", "busy")); return
        }
        // 설치 허용 확인 (API 26+; 탭 S3 Android 9 포함)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + context.packageName)
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                activity.startActivity(intent)
            } catch (e: Exception) {
                Log.w(TAG, "unknown-sources settings failed: ${e.message}")
            }
            call.resolve(JSObject().put("ok", false).put("needPermission", true))
            return
        }
        updateDownloadRunning = true
        call.setKeepAlive(true)
        Thread {
            try {
                val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                val part = File(dir, "$safeName.part")
                val dest = File(dir, safeName)
                downloadFollow(url, part) { received, total ->
                    val percent = if (total > 0) (received * 100 / total).toInt() else -1
                    if (percent >= 0) {
                        ImportEngine.jsEval?.invoke(
                            "try{window.__onUpdateProgress&&window.__onUpdateProgress({percent:$percent})}catch(e){}"
                        )
                    }
                }
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) throw Exception("rename failed")
                val uri = FileProvider.getUriForFile(
                    context, context.packageName + ".fileprovider", dest
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.runOnUiThread {
                    try { activity.startActivity(intent) }
                    catch (e: Exception) { Log.w(TAG, "install intent failed: ${e.message}") }
                }
                call.resolve(JSObject().put("ok", true))
            } catch (e: Exception) {
                Log.w(TAG, "apk update download failed: ${e.message}")
                call.resolve(JSObject().put("ok", false).put("error", e.message ?: "download failed"))
            } finally {
                updateDownloadRunning = false
                call.setKeepAlive(false)
            }
        }.start()
    }

    /** github.com / *.githubusercontent.com 만 허용하며 리다이렉트를 직접 따라간다. */
    private fun downloadFollow(startUrl: String, dest: File, onProgress: (Long, Long) -> Unit) {
        var current = startUrl
        var redirects = 0
        while (true) {
            val u = URL(current)
            val hostOk = u.protocol == "https" &&
                (u.host == "github.com" || u.host.endsWith(".githubusercontent.com"))
            if (!hostOk) throw Exception("bad host")
            val conn = u.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 30000
            conn.readTimeout = 60000
            conn.setRequestProperty("User-Agent", "MyAlbum-Updater")
            val code = conn.responseCode
            if (code in intArrayOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location") ?: throw Exception("redirect without location")
                conn.disconnect()
                if (++redirects > 5) throw Exception("too many redirects")
                current = URL(u, loc).toString()
                continue
            }
            if (code != 200) { conn.disconnect(); throw Exception("HTTP $code") }
            val total = conn.contentLengthLong
            var received = 0L
            var lastSent = 0L
            conn.inputStream.use { input ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        received += n
                        val now = System.currentTimeMillis()
                        if (now - lastSent > 300) { lastSent = now; onProgress(received, total) }
                    }
                }
            }
            conn.disconnect()
            onProgress(received, total)
            if (total > 0 && received != total) throw Exception("size mismatch")
            return
        }
    }

    companion object {
        private const val TAG = "NativeFrame"
        @Volatile private var updateDownloadRunning = false
    }
}
