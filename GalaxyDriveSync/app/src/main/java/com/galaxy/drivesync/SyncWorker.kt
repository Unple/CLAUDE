package com.galaxy.drivesync

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * 🚚 "우체부" — 실제 동기화를 한 번 수행하는 일꾼
 *
 * 순서:
 *  1. 열쇠(로그인 토큰) 받기
 *  2. 드라이브에 "갤럭시 동기화" 폴더 준비
 *  3. 등록된 폴더마다: 파일 목록 훑기 → 장부와 비교 → 새/바뀐 것만 올리기 → 장부에 적기
 *  4. 결과 메모 남기기
 */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    companion object {
        /** 우체부가 두 명 동시에 일하지 않도록 하는 자물쇠 */
        private val lock = Mutex()
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!lock.tryLock()) return@withContext Result.success()   // 이미 누가 일하는 중
        try {
            runSync()
        } finally {
            lock.unlock()
        }
    }

    private suspend fun runSync(): Result {
        val ctx = applicationContext
        val folders = Settings.loadFolders(ctx)
        if (folders.isEmpty()) {
            Settings.saveStatus(ctx, "등록된 폴더가 없어요")
            return Result.success()
        }

        // 1) 열쇠
        val firstToken = try {
            DriveAuth.tokenSilently(ctx)
        } catch (e: Exception) {
            Settings.saveStatus(ctx, "로그인 확인 실패(인터넷?) – 곧 다시 시도")
            return Result.retry()
        }
        if (firstToken == null) {
            Settings.setAuthorized(ctx, false)
            Settings.saveStatus(ctx, "⚠️ 구글 계정을 다시 연결해 주세요")
            return Result.failure()
        }
        var usedFirst = false
        val drive = DriveClient {
            if (!usedFirst) { usedFirst = true; firstToken }
            else DriveAuth.tokenSilently(ctx) ?: throw DriveException(401, "로그인 만료")
        }
        val ledger = Ledger(ctx)
        val cr = ctx.contentResolver

        var uploaded = 0
        var updated = 0
        var failed = 0
        var skippedFolders = 0

        try {
            // 2) 드라이브 맨 바깥 폴더
            val rootId = folderId(ledger, drive, "__root__", Settings.DRIVE_ROOT_FOLDER, "root")

            // 3) 폴더마다
            for (folder in folders) {
                val tree = Uri.parse(folder.treeUri)
                val files = try {
                    LocalScanner.scan(ctx, tree)
                } catch (e: SecurityException) {
                    skippedFolders++          // 폴더 출입증이 사라진 경우 (폴더 삭제 등)
                    continue
                }

                val baseKey = "${folder.id}|"
                val baseId = folderId(ledger, drive, baseKey, folder.name, rootId)

                for (f in files) {
                    if (isStopped) break      // 시스템이 "그만!" 하면 멈춤 (다음 번에 이어서)

                    val key = baseKey + f.relPath
                    val old = ledger.getFile(key)
                    if (old != null && old.size == f.size && old.modified == f.modified) continue // 이미 보냄

                    try {
                        val newId = if (old != null) {
                            // 바뀐 파일 → 덮어쓰기 (드라이브에서 지워졌으면 새로 올림)
                            drive.update(cr, f, old.driveId)?.also { updated++ }
                        } else null
                        val finalId = newId ?: run {
                            val parentId = ensurePath(ledger, drive, folder, f.relPath, baseId)
                            drive.upload(cr, f, parentId).also { uploaded++ }
                        }
                        ledger.putFile(key, FileRecord(f.size, f.modified, finalId))
                    } catch (e: DriveException) {
                        if (e.code == 404) {
                            // 드라이브에서 폴더가 지워진 경우: 폴더 기록을 비우고 다음에 다시 만들기
                            ledger.clearFolders()
                            throw e
                        }
                        if (e.code == 401 || e.code == 403 || e.code >= 500) throw e
                        failed++
                    } catch (e: java.io.FileNotFoundException) {
                        failed++               // 훑은 뒤에 지워진 파일 → 건너뜀
                    } catch (e: java.io.IOException) {
                        throw e                // 인터넷 끊김 → 아래에서 "나중에 다시"
                    } catch (e: Exception) {
                        failed++               // 이 파일만 문제 → 다음 파일 계속
                    }
                }
            }
        } catch (e: java.io.IOException) {
            Settings.saveStatus(ctx, "인터넷 문제로 중단 (올림 $uploaded, 수정 $updated) – 곧 다시 시도")
            return Result.retry()
        } catch (e: DriveException) {
            Settings.saveStatus(ctx, "${e.message?.take(80)} – 곧 다시 시도")
            return if (e.code == 401) Result.failure() else Result.retry()
        }

        // 4) 결과 메모
        val msg = buildString {
            append("✅ 완료: 새 파일 $uploaded개, 수정 $updated개")
            if (failed > 0) append(", 실패 $failed개")
            if (skippedFolders > 0) append("\n⚠️ 열 수 없는 폴더 $skippedFolders개 (다시 추가해 주세요)")
            if (isStopped) append(" (중간에 멈춤 – 다음에 이어서)")
        }
        Settings.saveStatus(ctx, msg)
        return Result.success()
    }

    /** 장부에 폴더 번호가 있으면 그걸 쓰고, 없으면 드라이브에서 찾거나 만들기 */
    private suspend fun folderId(ledger: Ledger, drive: DriveClient, key: String, name: String, parentId: String): String {
        ledger.getFolder(key)?.let { return it }
        val id = drive.findOrCreateFolder(name, parentId)
        ledger.putFolder(key, id)
        return id
    }

    /** "사진/2026/a.jpg" 라면 드라이브에 "사진" → "2026" 폴더를 차례로 준비 */
    private suspend fun ensurePath(
        ledger: Ledger, drive: DriveClient, folder: SyncFolder, relPath: String, baseId: String
    ): String {
        val dirs = relPath.split("/").dropLast(1)
        var parent = baseId
        var key = "${folder.id}|"
        for (d in dirs) {
            key += "$d/"
            parent = folderId(ledger, drive, key, d, parent)
        }
        return parent
    }
}
