package com.galaxy.drivesync

import android.accounts.Account
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.tasks.await

/**
 * 🔑 "창고 열쇠" 담당
 *
 * drive.file 권한 = "이 앱이 만든 파일만" 만질 수 있는 열쇠예요.
 * 내 드라이브의 다른 파일은 절대 못 봐서 안전합니다.
 */
object DriveAuth {
    private val DRIVE_FILE = Scope("https://www.googleapis.com/auth/drive.file")

    fun request(email: String?): AuthorizationRequest {
        val b = AuthorizationRequest.builder().setRequestedScopes(listOf(DRIVE_FILE))
        // 계정이 여러 개인 폰에서도 매번 같은 계정을 쓰도록 지정
        if (email != null) b.setAccount(Account(email, "com.google"))
        return b.build()
    }

    /** 결과에서 이메일 꺼내기 (화면 표시 + 다음번 자동 로그인용) */
    @Suppress("DEPRECATION")
    fun emailOf(result: AuthorizationResult): String? =
        try { result.toGoogleSignInAccount()?.email } catch (e: Exception) { null }

    /**
     * 백그라운드(화면 없이)에서 열쇠 받기.
     * 처음 한 번 화면에서 "허용"을 눌렀다면 여기서는 조용히 바로 받아집니다.
     * @return 열쇠(access token). 다시 로그인이 필요하면 null
     */
    suspend fun tokenSilently(ctx: Context): String? {
        val email = Settings.getAccount(ctx)
        val result = Identity.getAuthorizationClient(ctx).authorize(request(email)).await()
        return if (result.hasResolution()) null else result.accessToken
    }
}
