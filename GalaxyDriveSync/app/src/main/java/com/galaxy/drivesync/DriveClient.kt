package com.galaxy.drivesync

import android.content.ContentResolver
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** 드라이브가 "안 돼!" 라고 답했을 때 */
class DriveException(val code: Int, msg: String) : Exception("드라이브 오류 $code: $msg")

/**
 * 📮 "업로더" — 구글드라이브와 직접 대화하는 일꾼
 *
 * 하는 일은 딱 3가지:
 *  1) 폴더 찾기/만들기
 *  2) 새 파일 올리기
 *  3) 바뀐 파일 덮어쓰기
 *
 * @param tokenProvider 열쇠를 주는 함수 (열쇠가 만료되면 새로 받으려고 함수로 받음)
 */
class DriveClient(private val tokenProvider: suspend () -> String) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(5, TimeUnit.MINUTES)
        .build()

    private val json = "application/json; charset=UTF-8".toMediaType()
    private var token: String? = null

    private suspend fun auth(): String = token ?: tokenProvider().also { token = it }

    /** 요청 보내기. 열쇠가 만료(401)됐으면 새 열쇠로 한 번 더 시도 */
    private suspend fun call(build: (String) -> Request): Response {
        var res = http.newCall(build(auth())).execute()
        if (res.code == 401) {
            res.close()
            token = null
            res = http.newCall(build(auth())).execute()
        }
        return res
    }

    private fun Response.bodyOrThrow(): String = use {
        val text = body?.string().orEmpty()
        if (!isSuccessful) throw DriveException(code, text.take(300))
        text
    }

    // ---------------- 1) 폴더 ----------------

    /** parentId 안에서 name 폴더를 찾고, 없으면 만듭니다. → 폴더 번호 반환 */
    suspend fun findOrCreateFolder(name: String, parentId: String): String {
        val safe = name.replace("\\", "\\\\").replace("'", "\\'")
        val q = "name = '$safe' and mimeType = 'application/vnd.google-apps.folder' " +
                "and '$parentId' in parents and trashed = false"
        val url = "https://www.googleapis.com/drive/v3/files?fields=files(id)&q=" +
                URLEncoder.encode(q, "UTF-8")
        val found = JSONObject(call { t -> Request.Builder().url(url).header("Authorization", "Bearer $t").build() }
            .bodyOrThrow()).getJSONArray("files")
        if (found.length() > 0) return found.getJSONObject(0).getString("id")

        val meta = JSONObject()
            .put("name", name)
            .put("mimeType", "application/vnd.google-apps.folder")
            .put("parents", JSONArray().put(parentId))
        val created = call { t ->
            Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files?fields=id")
                .header("Authorization", "Bearer $t")
                .post(meta.toString().toRequestBody(json))
                .build()
        }.bodyOrThrow()
        return JSONObject(created).getString("id")
    }

    // ---------------- 2) & 3) 파일 ----------------

    /** 새 파일 올리기 → 드라이브 파일 번호 반환 */
    suspend fun upload(cr: ContentResolver, file: LocalFile, parentId: String): String {
        val meta = JSONObject().put("name", file.name).put("parents", JSONArray().put(parentId))
        val session = startSession("POST", "https://www.googleapis.com/upload/drive/v3/files", meta, file)
        return sendContent(session, cr, file)
    }

    /**
     * 이미 올린 파일 덮어쓰기 (드라이브 안에서 같은 파일로 유지, 이전 버전은 드라이브가 보관)
     * @return 파일 번호. 드라이브에서 지워져서 없으면 null
     */
    suspend fun update(cr: ContentResolver, file: LocalFile, driveId: String): String? {
        return try {
            val session = startSession(
                "PATCH", "https://www.googleapis.com/upload/drive/v3/files/$driveId", JSONObject(), file
            )
            sendContent(session, cr, file)
        } catch (e: DriveException) {
            if (e.code == 404) null else throw e
        }
    }

    /**
     * "이어 올리기(resumable)" 방식 1단계: 드라이브에게 "이런 파일 보낼게요" 알리고 전용 주소 받기.
     * 큰 동영상도 안정적으로 올라갑니다.
     */
    private suspend fun startSession(method: String, baseUrl: String, meta: JSONObject, file: LocalFile): String {
        val res = call { t ->
            val b = Request.Builder()
                .url("$baseUrl?uploadType=resumable&fields=id")
                .header("Authorization", "Bearer $t")
                .header("X-Upload-Content-Type", file.mime)
            if (file.size >= 0) b.header("X-Upload-Content-Length", file.size.toString())
            b.method(method, meta.toString().toRequestBody(json)).build()
        }
        res.use {
            if (!it.isSuccessful) throw DriveException(it.code, it.body?.string().orEmpty().take(300))
            return it.header("Location") ?: throw DriveException(it.code, "업로드 주소를 못 받음")
        }
    }

    /** 2단계: 받은 주소로 파일 내용 흘려보내기 */
    private fun sendContent(sessionUrl: String, cr: ContentResolver, file: LocalFile): String {
        val body = object : RequestBody() {
            override fun contentType() =
                file.mime.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()
            override fun contentLength() = file.size
            override fun writeTo(sink: BufferedSink) {
                val input = cr.openInputStream(file.uri) ?: error("파일을 열 수 없음: ${file.relPath}")
                input.source().use { sink.writeAll(it) }
            }
        }
        // 세션 주소 자체에 권한이 들어 있어 Authorization 헤더가 필요 없습니다.
        val req = Request.Builder().url(sessionUrl).put(body).build()
        return JSONObject(http.newCall(req).execute().bodyOrThrow()).getString("id")
    }
}
