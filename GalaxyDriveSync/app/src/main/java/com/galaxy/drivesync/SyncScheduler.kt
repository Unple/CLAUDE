package com.galaxy.drivesync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * ⏰ "알람 시계" — 우체부를 언제 깨울지 정합니다.
 *
 * WorkManager는 앱을 닫아도, 폰을 재부팅해도 알람을 기억해요.
 * (안드로이드 규칙상 가장 짧은 주기는 15분)
 */
object SyncScheduler {
    const val AUTO = "auto_sync"
    const val NOW = "sync_now"

    private fun constraints(ctx: Context) = Constraints.Builder()
        .setRequiredNetworkType(
            if (Settings.isWifiOnly(ctx)) NetworkType.UNMETERED   // Wi-Fi
            else NetworkType.CONNECTED                             // 아무 인터넷
        )
        .setRequiresBatteryNotLow(true)                            // 배터리 부족하면 쉬기
        .build()

    /** 설정에 맞게 자동 동기화 켜기/끄기 */
    fun apply(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        if (!Settings.isAuto(ctx)) {
            wm.cancelUniqueWork(AUTO)
            return
        }
        val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints(ctx))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(AUTO, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    /** "지금 동기화" 버튼 */
    fun runNow(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(
                    if (Settings.isWifiOnly(ctx)) NetworkType.UNMETERED else NetworkType.CONNECTED
                ).build()
            )
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, req)
    }
}
