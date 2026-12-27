package com.myalbum.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.view.WindowManager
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

    companion object {
        private const val TAG = "NativeFrame"
    }
}
