package com.galaxy.drivesync

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 📒 앱의 "설정 메모장"
 * - 어떤 폴더를 지켜볼지
 * - 어떤 구글 계정을 쓰는지
 * - 자동/Wi-Fi 설정, 마지막 동기화 결과
 * 를 폰 안에 작게 저장해 둡니다. (SharedPreferences)
 */
data class SyncFolder(
    val id: String,          // 폴더마다 붙이는 고유 번호
    val treeUri: String,     // 안드로이드가 준 "폴더 출입증" 주소
    val name: String         // 화면/드라이브에 보일 폴더 이름
)

object Settings {
    private const val PREF = "drive_sync_settings"

    /** 드라이브에 만들어질 가장 바깥 폴더 이름 */
    const val DRIVE_ROOT_FOLDER = "갤럭시 동기화"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    // ---------- 폴더 목록 ----------
    fun loadFolders(ctx: Context): List<SyncFolder> {
        val raw = prefs(ctx).getString("folders", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            SyncFolder(o.getString("id"), o.getString("uri"), o.getString("name"))
        }
    }

    private fun saveFolders(ctx: Context, list: List<SyncFolder>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("uri", it.treeUri).put("name", it.name))
        }
        prefs(ctx).edit().putString("folders", arr.toString()).apply()
    }

    fun addFolder(ctx: Context, treeUri: String, name: String): SyncFolder? {
        val list = loadFolders(ctx)
        if (list.any { it.treeUri == treeUri }) return null   // 이미 등록된 폴더
        // 같은 이름 폴더가 있으면 드라이브에서 섞이지 않게 번호를 붙임
        var finalName = name
        var n = 2
        while (list.any { it.name == finalName }) finalName = "$name ($n)".also { n++ }
        val f = SyncFolder(UUID.randomUUID().toString(), treeUri, finalName)
        saveFolders(ctx, list + f)
        return f
    }

    fun removeFolder(ctx: Context, id: String) {
        saveFolders(ctx, loadFolders(ctx).filterNot { it.id == id })
    }

    // ---------- 계정 ----------
    fun getAccount(ctx: Context): String? = prefs(ctx).getString("account", null)
    fun setAccount(ctx: Context, email: String?) =
        prefs(ctx).edit().putString("account", email).apply()

    fun isAuthorized(ctx: Context) = prefs(ctx).getBoolean("authorized", false)
    fun setAuthorized(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("authorized", v).apply()

    // ---------- 스위치 ----------
    fun isAuto(ctx: Context) = prefs(ctx).getBoolean("auto", true)
    fun setAuto(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("auto", v).apply()

    fun isWifiOnly(ctx: Context) = prefs(ctx).getBoolean("wifiOnly", true)
    fun setWifiOnly(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("wifiOnly", v).apply()

    // ---------- 마지막 결과 ----------
    fun saveStatus(ctx: Context, message: String) {
        val time = SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(Date())
        prefs(ctx).edit().putString("status", "[$time] $message").apply()
    }

    fun loadStatus(ctx: Context): String =
        prefs(ctx).getString("status", null) ?: "아직 동기화한 적 없음"
}
