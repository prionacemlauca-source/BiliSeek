package com.biliseek.core.network

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/** 账号凭据。未登录时为 [EMPTY]。 */
data class BiliSession(
    val sessData: String,
    val biliJct: String,
    val dedeUserId: String,
    val refreshToken: String,
    /** B 站用户名（标题栏显示）。登录成功后从 nav 接口补拉。 */
    val uname: String = "",
    /** 头像 URL（标题栏头像圆圈）。`//i0.hdslb.com/...` 需补协议。 */
    val face: String = "",
) {
    val isLoggedIn: Boolean get() = sessData.isNotBlank()

    companion object {
        val EMPTY = BiliSession("", "", "", "")
    }
}

private val Context.sessionDataStore by preferencesDataStore(name = "biliseek_session")

/**
 * 账号会话存储。
 *
 * 与风控凭据（[AuthGate]）分开管理：登出只清账号，buvid / ticket 要保留——
 * 那是设备身份，重新种植反而更像异常行为。
 *
 * 落盘的字段用 [SessionCipher]（Android Keystore AES-GCM）加密；旧版明文在首次读取时自动迁移。
 */
class SessionStore internal constructor(
    private val context: Context,
    private val cipher: SessionCipher,
) {
    constructor(context: Context) : this(context, AndroidKeystoreSessionCipher())

    private val _session = MutableStateFlow(BiliSession.EMPTY)
    val session: StateFlow<BiliSession> = _session.asStateFlow()

    /** 供 CookieJar 同步读取。 */
    @Volatile
    var current: BiliSession = BiliSession.EMPTY
        private set

    suspend fun load() {
        val p = context.sessionDataStore.data.first()
        val restored = BiliSession(
            sessData = decode(p[KEY_SESSDATA]),
            biliJct = decode(p[KEY_JCT]),
            dedeUserId = decode(p[KEY_UID]),
            refreshToken = decode(p[KEY_REFRESH]),
            uname = decode(p[KEY_UNAME]),
            face = decode(p[KEY_FACE]),
        )
        current = restored
        _session.value = restored
        // 旧版本存的是明文：读出来后立刻重写成密文。
        if (needsMigration(p)) save(restored)
    }

    suspend fun save(session: BiliSession) {
        current = session
        _session.value = session
        context.sessionDataStore.edit { p ->
            p[KEY_SESSDATA] = encode(session.sessData)
            p[KEY_JCT] = encode(session.biliJct)
            p[KEY_UID] = encode(session.dedeUserId)
            p[KEY_REFRESH] = encode(session.refreshToken)
            p[KEY_UNAME] = encode(session.uname)
            p[KEY_FACE] = encode(session.face)
        }
    }

    suspend fun clear() {
        current = BiliSession.EMPTY
        _session.value = BiliSession.EMPTY
        context.sessionDataStore.edit { it.clear() }
    }

    private fun encode(value: String): String {
        if (value.isEmpty()) return ""
        // Keystore 不可用时宁可不落盘，也不把明文会话写进磁盘；内存里的登录态仍可用到进程结束。
        return runCatching { ENC_PREFIX + cipher.encrypt(value) }
            .getOrElse {
                Log.w(TAG, "会话字段加密失败，本次不落盘", it)
                ""
            }
    }

    private fun decode(value: String?): String {
        if (value.isNullOrEmpty()) return ""
        if (!value.startsWith(ENC_PREFIX)) return value
        return cipher.decrypt(value.removePrefix(ENC_PREFIX)).orEmpty()
    }

    private fun needsMigration(p: Preferences): Boolean = SESSION_KEYS.any { key ->
        val value = p[key].orEmpty()
        value.isNotEmpty() && !value.startsWith(ENC_PREFIX)
    }

    private companion object {
        const val TAG = "BiliSeekSession"
        const val ENC_PREFIX = "enc:v1:"

        val KEY_SESSDATA = stringPreferencesKey("sessdata")
        val KEY_JCT = stringPreferencesKey("bili_jct")
        val KEY_UID = stringPreferencesKey("dede_user_id")
        val KEY_REFRESH = stringPreferencesKey("refresh_token")
        val KEY_UNAME = stringPreferencesKey("uname")
        val KEY_FACE = stringPreferencesKey("face")

        val SESSION_KEYS = listOf(KEY_SESSDATA, KEY_JCT, KEY_UID, KEY_REFRESH, KEY_UNAME, KEY_FACE)
    }
}
