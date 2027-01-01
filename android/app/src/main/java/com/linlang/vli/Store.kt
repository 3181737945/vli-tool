package com.linlang.vli

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 本机存储。
 *
 * 设备标识与上次购买汇总存普通 SharedPreferences（MODE_PRIVATE，仅本应用可读）。
 * 登录会话（含 cookie）先用 AndroidKeyStore 里的 AES-256-GCM 密钥加密，
 * 再把密文存进同一份 SharedPreferences，相当于 iOS 版的钥匙串；
 * 这样不用引入 EncryptedSharedPreferences 的 AndroidX 依赖。
 * 退出登录时清除会话密文。密钥不离开设备，备份/换机后旧密文无法解密，
 * 会按未登录处理，需要重新登录。
 */
class Store(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // MARK: - 设备标识

    fun loadOrCreateDevice(): DeviceProfile {
        prefs.getString(KEY_DEVICE, null)?.let { text ->
            JsonHelper.parseObject(text)?.let { json ->
                DeviceProfile.fromJson(json)?.let { return it }
            }
        }
        val created = DeviceProfile.generate()
        prefs.edit().putString(KEY_DEVICE, created.toJson().toString()).apply()
        return created
    }

    // MARK: - 登录会话（加密）

    fun saveSession(session: SessionInfo) {
        val plain = session.toJson().toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, sessionKey())
        val encrypted = cipher.doFinal(plain)
        // 存法：Base64(IV) + ":" + Base64(密文)
        val stored = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
        prefs.edit().putString(KEY_SESSION, stored).apply()
    }

    fun loadSession(): SessionInfo? {
        val stored = prefs.getString(KEY_SESSION, null) ?: return null
        return try {
            val parts = stored.split(":", limit = 2)
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val encrypted = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, sessionKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plain = cipher.doFinal(encrypted)
            val json = JSONObject(String(plain, Charsets.UTF_8))
            SessionInfo.fromJson(json)
        } catch (e: Exception) {
            // 密钥失效（换机恢复、清数据等）或数据损坏：清掉，按未登录处理。
            clearSession()
            null
        }
    }

    fun clearSession() {
        prefs.edit().remove(KEY_SESSION).apply()
    }

    private fun sessionKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    // MARK: - 上次购买汇总

    fun saveLastRun(summary: BuyRunSummary) {
        prefs.edit().putString(KEY_LAST_RUN, summary.toJson().toString()).apply()
    }

    fun loadLastRun(): BuyRunSummary? {
        val text = prefs.getString(KEY_LAST_RUN, null) ?: return null
        val json = JsonHelper.parseObject(text) ?: return null
        return BuyRunSummary.fromJson(json)
    }

    companion object {
        private const val PREFS_NAME = "vli-store"
        private const val KEY_DEVICE = "device-profile-v1"
        private const val KEY_SESSION = "session-v1-encrypted"
        private const val KEY_LAST_RUN = "last-buy-run-v1"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "com.linlang.vli.session-key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
