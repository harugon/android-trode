package com.harugon.trode.lock

import android.content.Context
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.util.Log

/** 本人の確認の結果 */
enum class AuthResult {
    OK,

    /** 本人がやめた（すぐにもう一度は出さない） */
    DECLINED,

    /** 画面を離れたなどで途切れた・出せなかった */
    INTERRUPTED
}

/**
 * 指紋・顔か、端末の画面ロック（PIN など）で本人かを確かめる OS の画面を出す
 *
 * minSdk 35 なので OS の BiometricPrompt をそのまま使う（androidx 版は FragmentActivity が要る）。
 * 指紋や顔の情報はアプリには届かない。
 */
object DeviceAuth {
    private const val TAG = "DeviceAuth"

    /**
     * @param context 画面（Activity）の Context
     * @return 閉じるときに使う合図
     */
    fun show(context: Context, title: String, onResult: (AuthResult) -> Unit): CancellationSignal {
        val signal = CancellationSignal()
        try {
            BiometricPrompt.Builder(context)
                .setTitle(title)
                .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL)
                .setConfirmationRequired(false)
                .build()
                .authenticate(signal, context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(AuthResult.OK)

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) =
                        onResult(if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED) AuthResult.DECLINED else AuthResult.INTERRUPTED)
                })
        } catch (e: RuntimeException) {
            // 一部の端末で、OS の画面を出せないことがある。落とさずに、もう一度押せるようにする
            Log.w(TAG, "本人の確認の画面を出せませんでした", e)
            onResult(AuthResult.INTERRUPTED)
        }
        return signal
    }
}
