package com.harugon.updater

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** ユーザー設定（16章）。 */
data class UpdateSettings(
    val autoUpdate: Boolean = true,
    val checkOnLaunch: Boolean = true,
    val unmeteredOnly: Boolean = true,
    val silentUpdate: Boolean = true,
)

/** 永続化した更新状態（12.3・19章「アプリプロセス終了」からの復旧用）。 */
internal data class PersistedInstall(
    val status: UpdateStatus,
    val target: UpdateInfo?,
    val sessionId: Int,
    val apkPath: String?,
)

private val Context.updaterDataStore: DataStore<Preferences> by preferencesDataStore(name = "harugon_updater")

/** 設定・状態・履歴・アクセストークンの保存（Jetpack DataStore）。 */
internal class UpdatePreferences(context: Context) {
    private val store = context.applicationContext.updaterDataStore
    private val json = Json { ignoreUnknownKeys = true }

    val settings: Flow<UpdateSettings> = store.data.map { p ->
        UpdateSettings(
            autoUpdate = p[AUTO] ?: true,
            checkOnLaunch = p[ON_LAUNCH] ?: true,
            unmeteredOnly = p[UNMETERED] ?: true,
            silentUpdate = p[SILENT] ?: true,
        )
    }

    val lastCheckedAt: Flow<Long?> = store.data.map { it[LAST_CHECKED] }
    val latestKnown: Flow<UpdateInfo?> = store.data.map { p -> p[LATEST]?.let { runCatching { json.decodeFromString(UpdateInfo.serializer(), it) }.getOrNull() } }
    val history: Flow<List<UpdateHistoryEntry>> = store.data.map { p ->
        p[HISTORY]?.let { runCatching { json.decodeFromString(ListSerializer(UpdateHistoryEntry.serializer()), it) }.getOrNull() }.orEmpty()
    }
    val hasAccessToken: Flow<Boolean> = store.data.map { it[TOKEN] != null }
    val onboardingShown: Flow<Boolean> = store.data.map { it[ONBOARDING] ?: false }

    suspend fun updateSettings(transform: (UpdateSettings) -> UpdateSettings) {
        val next = transform(settings.first())
        store.edit {
            it[AUTO] = next.autoUpdate
            it[ON_LAUNCH] = next.checkOnLaunch
            it[UNMETERED] = next.unmeteredOnly
            it[SILENT] = next.silentUpdate
        }
    }

    suspend fun recordCheck(at: Long, latest: UpdateInfo?) = store.edit {
        it[LAST_CHECKED] = at
        if (latest != null) it[LATEST] = json.encodeToString(UpdateInfo.serializer(), latest) else it.remove(LATEST)
    }

    suspend fun setOnboardingShown() = store.edit { it[ONBOARDING] = true }

    suspend fun persistInstall(value: PersistedInstall?) = store.edit {
        if (value == null) {
            it.remove(P_STATUS); it.remove(P_TARGET); it.remove(P_SESSION); it.remove(P_APK)
        } else {
            it[P_STATUS] = value.status.name
            if (value.target != null) it[P_TARGET] = json.encodeToString(UpdateInfo.serializer(), value.target) else it.remove(P_TARGET)
            it[P_SESSION] = value.sessionId
            if (value.apkPath != null) it[P_APK] = value.apkPath else it.remove(P_APK)
        }
    }

    suspend fun persistedInstall(): PersistedInstall? {
        val p = store.data.first()
        val status = p[P_STATUS]?.let { s -> UpdateStatus.entries.firstOrNull { it.name == s } } ?: return null
        val target = p[P_TARGET]?.let { runCatching { json.decodeFromString(UpdateInfo.serializer(), it) }.getOrNull() }
        return PersistedInstall(status, target, p[P_SESSION] ?: -1, p[P_APK])
    }

    suspend fun addHistory(entry: UpdateHistoryEntry) = store.edit { p ->
        val list = p[HISTORY]?.let { runCatching { json.decodeFromString(ListSerializer(UpdateHistoryEntry.serializer()), it) }.getOrNull() }.orEmpty()
        val next = (listOf(entry) + list).take(MAX_HISTORY)
        p[HISTORY] = json.encodeToString(ListSerializer(UpdateHistoryEntry.serializer()), next)
    }

    /** アクセストークンを Android Keystore の鍵で暗号化して保存する。null で削除。 */
    suspend fun setAccessToken(token: String?) = store.edit {
        if (token.isNullOrBlank()) it.remove(TOKEN) else it[TOKEN] = TokenCipher.encrypt(token.trim())
    }

    suspend fun accessToken(): String? = store.data.first()[TOKEN]?.let { runCatching { TokenCipher.decrypt(it) }.getOrNull() }

    private companion object {
        const val MAX_HISTORY = 20
        val AUTO = booleanPreferencesKey("auto_update")
        val ON_LAUNCH = booleanPreferencesKey("check_on_launch")
        val UNMETERED = booleanPreferencesKey("unmetered_only")
        val SILENT = booleanPreferencesKey("silent_update")
        val LAST_CHECKED = longPreferencesKey("last_checked_at")
        val LATEST = stringPreferencesKey("latest_known")
        val HISTORY = stringPreferencesKey("history")
        val TOKEN = stringPreferencesKey("access_token_enc")
        val ONBOARDING = booleanPreferencesKey("onboarding_shown")
        val P_STATUS = stringPreferencesKey("install_status")
        val P_TARGET = stringPreferencesKey("install_target")
        val P_SESSION = intPreferencesKey("install_session_id")
        val P_APK = stringPreferencesKey("install_apk_path")
    }
}

/** Android Keystore の AES-GCM 鍵による暗号化。鍵は端末外に出ない。 */
internal object TokenCipher {
    private const val ALIAS = "harugon_updater_access_token"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    fun decrypt(encoded: String): String {
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }
}
