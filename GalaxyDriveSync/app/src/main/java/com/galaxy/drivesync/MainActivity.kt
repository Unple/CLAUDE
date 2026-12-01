package com.galaxy.drivesync

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings as AndroidSettings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.galaxy.drivesync.databinding.ActivityMainBinding
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity

/**
 * 📱 앱 화면
 *  ① 구글 계정 연결  ② 폴더 고르기  ③ 설정  ④ 지금 동기화 / 상태 보기
 */
class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding

    // 구글 "허용하시겠어요?" 창의 결과를 받는 곳
    private val authLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
            val data = r.data
            if (data == null) { toast("연결을 취소했어요"); return@registerForActivityResult }
            try {
                val result = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data)
                onAuthorized(result)
            } catch (e: Exception) {
                toast("연결 실패: ${e.message}")
            }
        }

    // 폴더 고르기 창의 결과를 받는 곳
    private val folderPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) onFolderPicked(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.loginButton.setOnClickListener { connectGoogle() }
        b.addFolderButton.setOnClickListener { folderPicker.launch(null) }

        b.autoSwitch.isChecked = Settings.isAuto(this)
        b.wifiSwitch.isChecked = Settings.isWifiOnly(this)
        b.autoSwitch.setOnCheckedChangeListener { _, on -> Settings.setAuto(this, on); SyncScheduler.apply(this) }
        b.wifiSwitch.setOnCheckedChangeListener { _, on -> Settings.setWifiOnly(this, on); SyncScheduler.apply(this) }

        b.syncNowButton.setOnClickListener {
            if (Settings.loadFolders(this).isEmpty()) { toast("먼저 폴더를 추가해 주세요"); return@setOnClickListener }
            SyncScheduler.runNow(this)
            b.statusText.text = "상태: 동기화 대기/진행 중… (Wi-Fi 설정 확인)"
        }

        b.batteryButton.setOnClickListener {
            startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            toast("목록에서 '${getString(R.string.app_name)}' → '제한 없음'으로 바꿔주세요")
        }

        b.resetButton.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("처음부터 다시 올릴까요?")
                .setMessage("보낸 기록을 지우고, 다음 동기화 때 모든 파일을 다시 올립니다.\n(드라이브의 '${Settings.DRIVE_ROOT_FOLDER}' 폴더를 지웠을 때 사용)")
                .setPositiveButton("다시 올리기") { _, _ ->
                    Ledger(this).clearAll()
                    toast("기록을 지웠어요. '지금 동기화'를 눌러주세요")
                }
                .setNegativeButton("취소", null)
                .show()
        }

        // 동기화가 끝나면 상태 글자 새로고침
        val wm = WorkManager.getInstance(this)
        listOf(SyncScheduler.NOW, SyncScheduler.AUTO).forEach { name ->
            wm.getWorkInfosForUniqueWorkLiveData(name).observe(this) { infos ->
                val running = infos.any { it.state == WorkInfo.State.RUNNING }
                b.statusText.text = if (running) "상태: 🔄 동기화 중…" else "상태: " + Settings.loadStatus(this)
            }
        }

        SyncScheduler.apply(this)
    }

    override fun onResume() {
        super.onResume()
        refreshAccount()
        refreshFolders()
        b.statusText.text = "상태: " + Settings.loadStatus(this)
    }

    // ---------------- ① 구글 계정 ----------------

    private fun connectGoogle() {
        Identity.getAuthorizationClient(this)
            .authorize(DriveAuth.request(null))      // null = 계정 고르기 창 띄우기
            .addOnSuccessListener { result ->
                val pi = result.pendingIntent
                if (result.hasResolution() && pi != null) {
                    authLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                } else {
                    onAuthorized(result)
                }
            }
            .addOnFailureListener { e ->
                toast("연결 실패: ${e.message}\n(Google Cloud 설정을 확인하세요)")
            }
    }

    private fun onAuthorized(result: AuthorizationResult) {
        if (result.accessToken == null) { toast("권한을 받지 못했어요"); return }
        Settings.setAccount(this, DriveAuth.emailOf(result))
        Settings.setAuthorized(this, true)
        refreshAccount()
        toast("구글 드라이브 연결 완료!")
    }

    private fun refreshAccount() {
        val ok = Settings.isAuthorized(this)
        val email = Settings.getAccount(this)
        b.accountText.text = when {
            ok && email != null -> "✅ 연결됨: $email"
            ok -> "✅ 연결됨"
            else -> "아직 연결 안 됨"
        }
        b.loginButton.text = if (ok) "다른 계정으로 다시 연결" else "구글 계정 연결하기"
    }

    // ---------------- ② 폴더 ----------------

    private fun onFolderPicked(uri: Uri) {
        // "앱을 다시 켜도 이 폴더를 계속 볼 수 있게" 영구 출입증 받기
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)

        val docId = DocumentsContract.getTreeDocumentId(uri)          // 예) "primary:DCIM/Camera"
        val name = docId.substringAfterLast(':').substringAfterLast('/').ifBlank { "저장소 전체" }

        if (Settings.addFolder(this, uri.toString(), name) == null) {
            toast("이미 등록된 폴더예요")
        } else {
            toast("'$name' 폴더를 추가했어요")
        }
        refreshFolders()
    }

    private fun refreshFolders() {
        val list: LinearLayout = b.folderList
        list.removeAllViews()
        val folders = Settings.loadFolders(this)
        if (folders.isEmpty()) {
            list.addView(TextView(this).apply { text = "아직 없음 — 아래 버튼으로 추가하세요"; setPadding(0, 8, 0, 8) })
            return
        }
        for (f in folders) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 8, 0, 8)
            }
            val label = TextView(this).apply {
                text = "📁 ${f.name}\n→ 드라이브: ${Settings.DRIVE_ROOT_FOLDER}/${f.name}"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val del = Button(this).apply {
                text = "빼기"
                setOnClickListener { removeFolder(f) }
            }
            row.addView(label)
            row.addView(del)
            list.addView(row)
        }
    }

    private fun removeFolder(f: SyncFolder) {
        AlertDialog.Builder(this)
            .setTitle("'${f.name}' 동기화를 멈출까요?")
            .setMessage("드라이브에 이미 올라간 파일은 지워지지 않아요.")
            .setPositiveButton("멈추기") { _, _ ->
                try {
                    contentResolver.releasePersistableUriPermission(
                        Uri.parse(f.treeUri), Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) { }
                Settings.removeFolder(this, f.id)
                Ledger(this).deleteByPrefix("${f.id}|")
                refreshFolders()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
