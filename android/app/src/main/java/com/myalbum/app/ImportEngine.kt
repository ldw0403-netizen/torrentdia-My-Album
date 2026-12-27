package com.myalbum.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * v2.0.0 사진/음악 가져오기 엔진.
 *
 * 사진: 원본 복사 금지. 한 장씩 순차로 bounds -> inSampleSize 축소 디코딩 ->
 * EXIF 회전 보정 -> 최대변 1280px -> WebP 품질 80 저장 -> recycle -> 60ms 텀.
 * GIF는 변환 제외하고 원본을 그대로 복사한다.
 * 음악: 기존 방식대로 원본 복사(64KB 스트리밍).
 *
 * 결과는 25개 청크 단위로 JS(window.__onNativeFilesSaved)에 전달하고,
 * 진행률은 window.__onMassProgress로 보낸다. 작업 목록(import_job.json)과
 * 완료 저널(import_done.txt)을 파일로 남겨 앱이 죽어도 이어서 처리한다.
 * 복구 시에는 이미 변환된 분을 다시 보내고 JS가 path로 중복 제거한다.
 */
object ImportEngine {
    private const val TAG = "MyAlbumImport"
    private const val CHUNK = 25
    private const val MAX_SIDE = 1280
    private const val WEBP_QUALITY = 80
    private const val PHOTO_DELAY_MS = 60L
    private const val AUDIO_DELAY_MS = 30L

    private val executor = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)

    /** JS 콜백 전달자. 플러그인이 등록한다. */
    @Volatile var jsEval: ((String) -> Unit)? = null

    /** 마지막 항목 실패 사유 (open/bounds/decode/compress/copy/security 등). done 보고에 집계한다. */
    @Volatile private var lastFailReason: String = ""

    private fun jobFile(ctx: Context) = File(ctx.filesDir, "import_job.txt")
    private fun legacyJobFile(ctx: Context) = File(ctx.filesDir, "import_job.json")
    private fun journalFile(ctx: Context) = File(ctx.filesDir, "import_done.txt")

    fun isRunning(): Boolean = running.get()

    /**
     * 새 작업 시작 (다중 선택). 선택 결과 처리는 전부 백그라운드에서 한다.
     * 갤럭시 탭 S3(Android 9, RAM 4GB) 기준: 메인 스레드에서 수천 개 URI를
     * JSON으로 직렬화/쓰기하면 선택 직후 크래시·ANR 위험이 있어 스트리밍으로 쓴다.
     */
    fun startJob(ctxIn: Context, kind: String, uris: List<Uri>) {
        val ctx = ctxIn.applicationContext
        submit(ctx) {
            writeJobStreaming(ctx, kind, uris.asSequence().map { it.toString() })
            // 지속 권한은 앱당 상한(약 512개)이 있어 소량일 때만 잡는다.
            // 대량은 변환을 바로 시작해 임시 권한으로 읽는다.
            if (uris.size <= 400) {
                uris.forEach { uri ->
                    try {
                        ctx.contentResolver.takePersistableUriPermission(
                            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "persistable permission failed: ${e.message}")
                    }
                }
            }
            runJob(ctx)
        }
    }

    /**
     * 폴더 단위 가져오기 (대량용). 트리 URI 하나만 인텐트로 받아
     * 하위 파일을 네이티브 백그라운드에서 열거한다. 수천 장을 다중 선택하면
     * 결과 인텐트(ClipData+URI 권한 부여)가 Binder 1MB 한계에 걸려
     * 선택 직후 앱이 죽을 수 있어, 대량은 이 경로가 정식 경로다.
     */
    fun startTreeJob(ctxIn: Context, kind: String, treeUri: Uri) {
        val ctx = ctxIn.applicationContext
        submit(ctx) {
            try {
                ctx.contentResolver.takePersistableUriPermission(
                    treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) {
                Log.w(TAG, "tree persistable permission failed: ${e.message}")
            }
            val count = writeJobStreaming(ctx, kind, enumerateTree(ctx, kind, treeUri))
            Log.i(TAG, "tree enumerated kind=$kind count=$count")
            if (count == 0) {
                jobFile(ctx).delete(); journalFile(ctx).delete()
                Log.w(TAG, "tree enumeration empty kind=$kind uri=$treeUri")
                sendProgress("error", 0, 0, 0, kind, "empty-or-no-match")
                return@submit
            }
            runJob(ctx)
        }
    }

    /** 작업 파일 스트리밍 쓰기: 1행 kind, 이후 URI 한 줄에 하나. 반환: URI 개수. */
    private fun writeJobStreaming(ctx: Context, kind: String, uriStrings: Sequence<String>): Int {
        var count = 0
        jobFile(ctx).bufferedWriter().use { w ->
            w.write(kind); w.newLine()
            for (u in uriStrings) {
                w.write(u); w.newLine(); count++
            }
        }
        journalFile(ctx).writeText("")
        return count
    }

    /** 트리 하위 파일 열거 (재귀, 깊이 8, 최대 20000개). 실패 항목은 건너뛴다. */
    private fun enumerateTree(ctx: Context, kind: String, treeUri: Uri): Sequence<String> = sequence {
        val rootId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: Exception) {
            Log.w(TAG, "tree id failed: ${e.message}"); return@sequence
        }
        val audioExt = setOf("mp3","m4a","aac","ogg","oga","opus","wav","flac","wma","aiff","aif","ape","mka","mp2","dsf","dff","dts","ac3","caf","amr","mkv","webm")
        val photoExt = setOf("jpg","jpeg","png","gif","webp","bmp","avif","heic","heif")
        var emitted = 0
        val stack = ArrayDeque<Pair<String, Int>>()
        stack.addLast(rootId to 0)
        while (stack.isNotEmpty() && emitted < 20000) {
            val (docId, depth) = stack.removeLast()
            val childrenUri = try {
                DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            } catch (e: Exception) { continue }
            val cursor = try {
                ctx.contentResolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME
                    ), null, null, null
                )
            } catch (e: Exception) {
                Log.w(TAG, "tree query failed: ${e.message}"); null
            } ?: continue
            val children = mutableListOf<Triple<String, String, String>>()
            cursor.use { c ->
                while (c.moveToNext()) {
                    try {
                        children.add(Triple(c.getString(0) ?: continue, c.getString(1) ?: "", c.getString(2) ?: ""))
                    } catch (e: Exception) {
                        Log.w(TAG, "tree item skipped: ${e.message}")
                    }
                }
            }
            for ((childId, mime, name) in children) {
                if (emitted >= 20000) break
                try {
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (depth < 8) stack.addLast(childId to depth + 1)
                        continue
                    }
                    val ext = name.substringAfterLast('.', "").lowercase()
                    val match = if (kind == "audio") {
                        mime.startsWith("audio/") || ext in audioExt
                    } else {
                        mime.startsWith("image/") || ext in photoExt
                    }
                    if (!match) continue
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                    emitted++
                    yield(docUri.toString())
                } catch (e: Exception) {
                    Log.w(TAG, "tree item skipped: ${e.message}")
                }
            }
        }
    }

    /** 중단된 작업이 있으면 이어서 처리한다. 반환: (kind, done, total) 또는 null. */
    fun resumeIfNeeded(ctx: Context): Triple<String, Int, Int>? {
        return try {
            val (kind, total) = readJobHeader(ctx) ?: return null
            val done = readJournal(ctx).size
            if (total == 0) {
                jobFile(ctx).delete(); legacyJobFile(ctx).delete(); journalFile(ctx).delete()
                return null
            }
            submit(ctx) { runJob(ctx) }
            Triple(kind, done, total)
        } catch (e: Exception) {
            Log.w(TAG, "resume check failed: ${e.message}")
            null
        }
    }

    /** 작업 파일 헤더/개수만 스트리밍으로 읽는다 (구 JSON 형식도 호환). */
    private fun readJobHeader(ctx: Context): Pair<String, Int>? {
        val jf = jobFile(ctx)
        if (jf.exists()) {
            var kind = "photo"; var count = 0; var first = true
            jf.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (first) { kind = line.trim().ifEmpty { "photo" }; first = false }
                    else if (line.isNotBlank()) count++
                }
            }
            return kind to count
        }
        val legacy = legacyJobFile(ctx)
        if (legacy.exists()) {
            val job = JSONObject(legacy.readText())
            return job.optString("kind", "photo") to (job.optJSONArray("uris")?.length() ?: 0)
        }
        return null
    }

    /** 작업 URI 목록 로드 (수천 개 문자열은 수백 KB 수준이라 구형 기기에서도 안전). */
    private fun readJobUris(ctx: Context): Pair<String, List<String>>? {
        val jf = jobFile(ctx)
        if (jf.exists()) {
            var kind = "photo"; var first = true
            val uris = mutableListOf<String>()
            jf.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (first) { kind = line.trim().ifEmpty { "photo" }; first = false }
                    else if (line.isNotBlank()) uris.add(line.trim())
                }
            }
            return kind to uris
        }
        val legacy = legacyJobFile(ctx)
        if (legacy.exists()) {
            val job = JSONObject(legacy.readText())
            val arr = job.optJSONArray("uris") ?: JSONArray()
            return job.optString("kind", "photo") to List(arr.length()) { arr.optString(it) }
        }
        return null
    }

    /** 백그라운드 단일 스레드에서 작업 실행. 어떤 예외도 앱을 죽이지 않는다. */
    private fun submit(ctx: Context, block: () -> Unit) {
        if (!running.compareAndSet(false, true)) return
        val appCtx = ctx.applicationContext
        ImportService.start(appCtx)
        executor.execute {
            try {
                block()
            } catch (e: Exception) {
                Log.e(TAG, "job failed", e)
                sendProgress("error", 0, 0, 0, "photo", "job:" + (e.javaClass.simpleName))
            } finally {
                running.set(false)
                ImportService.stop(appCtx)
            }
        }
    }

    private data class JournalEntry(val index: Int, val saved: String, val name: String)

    private fun readJournal(ctx: Context): List<JournalEntry> {
        val f = journalFile(ctx)
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size < 3) null
            else JournalEntry(parts[0].toIntOrNull() ?: return@mapNotNull null, parts[1], parts[2])
        }
    }

    private fun appendJournal(ctx: Context, e: JournalEntry) {
        journalFile(ctx).appendText("${e.index}\t${e.saved}\t${e.name.replace("\t", " ")}\n")
    }

    private fun runJob(ctx: Context) {
        val (kind, uriList) = readJobUris(ctx) ?: return
        val total = uriList.size
        val journal = readJournal(ctx).toMutableList()
        val doneIdx = journal.map { it.index }.toHashSet()
        var ok = journal.count { it.saved.isNotEmpty() }

        sendProgress("start", total, journal.size, ok, kind)

        // 복구 경로: 이미 변환된 분을 청크로 재전송 (JS가 path로 중복 제거)
        val already = journal.filter { it.saved.isNotEmpty() }
        already.chunked(CHUNK).forEach { chunk ->
            sendChunk(kind, chunk.map { it.saved to it.name })
        }

        val pendingChunk = mutableListOf<Pair<String, String>>()
        val failReasons = mutableMapOf<String, Int>()
        var processed = journal.size
        for (i in 0 until total) {
            if (i in doneIdx) continue
            val uri = Uri.parse(uriList[i])
            val name = displayName(ctx, uri) ?: "file_$i"
            lastFailReason = ""
            val saved = try {
                if (kind == "audio") copyAudio(ctx, uri, i, name)
                else convertPhoto(ctx, uri, i, name)
            } catch (e: SecurityException) {
                lastFailReason = "security"
                Log.w(TAG, "item $i permission denied: ${e.message}")
                null
            } catch (e: Exception) {
                if (lastFailReason.isEmpty()) lastFailReason = "exception:" + e.javaClass.simpleName
                Log.w(TAG, "item $i failed: ${e.message}")
                null
            }
            if (saved == null) {
                val r = lastFailReason.ifEmpty { "unknown" }
                failReasons[r] = (failReasons[r] ?: 0) + 1
            }
            val entry = JournalEntry(i, saved ?: "", name)
            appendJournal(ctx, entry)
            journal.add(entry)
            processed++
            if (saved != null) {
                ok++
                pendingChunk.add(saved to name)
            }
            if (pendingChunk.size >= CHUNK) {
                sendChunk(kind, pendingChunk.toList())
                pendingChunk.clear()
                sendProgress("progress", total, processed, ok, kind)
            } else if (processed % CHUNK == 0) {
                sendProgress("progress", total, processed, ok, kind)
            }
            Thread.sleep(if (kind == "audio") AUDIO_DELAY_MS else PHOTO_DELAY_MS)
        }
        if (pendingChunk.isNotEmpty()) sendChunk(kind, pendingChunk.toList())
        val reasonSummary = failReasons.entries.joinToString(",") { "${it.key}=${it.value}" }
        if (reasonSummary.isNotEmpty()) Log.w(TAG, "job done with failures total=$total ok=$ok reasons=$reasonSummary")
        sendProgress("done", total, processed, ok, kind, reasonSummary)
        jobFile(ctx).delete(); legacyJobFile(ctx).delete()
        journalFile(ctx).delete()
    }

    private fun displayName(ctx: Context, uri: Uri): String? {
        return try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun convertPhoto(ctx: Context, uri: Uri, index: Int, name: String): String? {
        val mime = ctx.contentResolver.getType(uri) ?: ""
        val dir = File(ctx.filesDir, "photos").apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        if (mime == "image/gif" || name.lowercase().endsWith(".gif")) {
            val out = File(dir, "ma_p_${stamp}_$index.gif")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(out).use { input.copyTo(it, 64 * 1024) }
            } ?: run { lastFailReason = "open"; return null }
            if (!out.exists() || out.length() == 0L) { lastFailReason = "copy-empty"; return null }
            return "file://" + out.absolutePath
        }
        // 1) bounds만 먼저 읽는다.
        // 주의: inJustDecodeBounds=true면 decodeStream은 규격상 null을 반환한다.
        // openInputStream(uri)?.use { decodeStream(...) } ?: return null 로 쓰면
        // 스트림이 정상으로 열려도 use의 반환값(null)에 엘비스가 발동해 전량 실패한다.
        // (v2.0.1 실기기: 폴더 가져오기 진행은 도는데 ok=0, 사진 0장 — 이 버그였다)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsInput = ctx.contentResolver.openInputStream(uri)
            ?: run { lastFailReason = "open"; return null }
        boundsInput.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) { lastFailReason = "bounds"; return null }
        // 2) inSampleSize로 줄여 디코딩 (최대변이 1280 이상으로 남는 가장 큰 2의 거듭제곱)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: run { lastFailReason = "decode"; return null }
        try {
            // 3) EXIF 회전 보정
            val orientation = try {
                ctx.contentResolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            } catch (e: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
            }
            if (!matrix.isIdentity) {
                val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
                if (rotated !== bmp) { bmp.recycle(); bmp = rotated }
            }
            // 4) 최대변 1280으로 스케일
            val maxSide = maxOf(bmp.width, bmp.height)
            if (maxSide > MAX_SIDE) {
                val scale = MAX_SIDE.toFloat() / maxSide
                val scaled = Bitmap.createScaledBitmap(
                    bmp,
                    maxOf(1, Math.round(bmp.width * scale)),
                    maxOf(1, Math.round(bmp.height * scale)),
                    true
                )
                if (scaled !== bmp) { bmp.recycle(); bmp = scaled }
            }
            // 5) 저장: API 30+ WebP 품질 80, 그 미만(갤럭시 탭 S3 Android 9 등)은 JPEG 품질 80.
            // 구형 WebView/Capacitor 로컬 서버는 .webp MIME을 못 알아내 표시가 깨질 수 있어
            // 구형 기기에서는 확실히 표시되는 JPEG로 저장한다.
            val useWebp = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
            val out = File(dir, "ma_p_${stamp}_$index." + if (useWebp) "webp" else "jpg")
            val format = if (useWebp) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.JPEG
            val okCompress = FileOutputStream(out).use { fos ->
                bmp.compress(format, WEBP_QUALITY, fos)
            }
            if (!okCompress || !out.exists() || out.length() == 0L) {
                try { out.delete() } catch (e: Exception) { /* ignore */ }
                lastFailReason = "compress"
                Log.w(TAG, "compress failed index=$index webp=$useWebp")
                return null
            }
            return "file://" + out.absolutePath
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    private fun copyAudio(ctx: Context, uri: Uri, index: Int, name: String): String? {
        val dir = File(ctx.filesDir, "audio").apply { mkdirs() }
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        val out = File(dir, "ma_a_${System.currentTimeMillis()}_${index}_$safe")
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(out).use { input.copyTo(it, 64 * 1024) }
        } ?: run { lastFailReason = "open"; return null }
        if (!out.exists() || out.length() == 0L) { lastFailReason = "copy-empty"; return null }
        return "file://" + out.absolutePath
    }

    private fun sendChunk(kind: String, items: List<Pair<String, String>>) {
        if (items.isEmpty()) return
        val arr = JSONArray()
        items.forEach { (saved, name) ->
            arr.put(JSONObject().put("saved", saved).put("name", name))
        }
        val payload = JSONObject().put(if (kind == "audio") "audio" else "photos", arr)
        eval("window.__onNativeFilesSaved && window.__onNativeFilesSaved($payload)")
    }

    private fun sendProgress(stage: String, total: Int, done: Int, ok: Int, kind: String, reason: String = "") {
        val p = JSONObject()
            .put("stage", stage).put("total", total).put("done", done)
            .put("ok", ok).put("kind", kind).put("reason", reason)
        eval("window.__onMassProgress && window.__onMassProgress($p)")
    }

    private fun eval(script: String) {
        try {
            jsEval?.invoke(script)
        } catch (e: Exception) {
            Log.w(TAG, "js eval failed: ${e.message}")
        }
    }
}
