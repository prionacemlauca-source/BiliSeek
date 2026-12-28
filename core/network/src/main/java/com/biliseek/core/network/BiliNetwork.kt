package com.biliseek.core.network

import android.content.Context
import com.biliseek.core.network.internal.BILI_ORIGIN
import com.biliseek.core.network.internal.BILI_USER_AGENT
import com.biliseek.core.network.internal.BiliCookieJar
import com.biliseek.core.network.internal.HeaderInterceptor
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

/**
 * `:core:network` 的装配入口，也是本模块对外的门面。
 *
 * 单例。M1 阶段手工装配，等引入 DI 框架再迁移。
 */
class BiliNetwork private constructor(context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    val sessionStore: SessionStore = SessionStore(context.applicationContext)

    /** 内存里的服务器下发的 Cookie。登出时必须清掉，避免旧账号凭据在同一进程里继续被携带。 */
    private val cookieJar = BiliCookieJar({ authGate.current }, { sessionStore.current })

    private val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(HeaderInterceptor())
        // 评论配图上传（multipart）：几 MB 的图在手机网络上，下面默认的读 20 秒 / 写 10 秒不够（10-24 真机超时）。
        // 只放宽等待时间，不重试
        .addInterceptor { chain ->
            if (chain.request().body is okhttp3.MultipartBody) {
                chain.withWriteTimeout(UPLOAD_TIMEOUT_S, TimeUnit.SECONDS)
                    .withReadTimeout(UPLOAD_TIMEOUT_S, TimeUnit.SECONDS)
                    .proceed(chain.request())
            } else {
                chain.proceed(chain.request())
            }
        }
        .apply {
            if (BuildConfig.DEBUG) {
                // 只记「方法 + 固定路径 + 状态码 + 耗时」。
                // 不记 URL 查询串（含 qrcode_key / csrf 等）、请求头、响应头、正文。
                addInterceptor { chain ->
                    val request = chain.request()
                    val started = System.nanoTime()
                    val response = chain.proceed(request)
                    val elapsedMs = (System.nanoTime() - started) / 1_000_000
                    android.util.Log.d(
                        "BiliSeekHttp",
                        "${request.method} ${request.url.encodedPath} -> ${response.code} (${elapsedMs}ms)",
                    )
                    response
                }
            }
        }
        .cookieJar(cookieJar)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    val api: BiliApi = Retrofit.Builder()
        .baseUrl("https://api.bilibili.com/")
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(BiliApi::class.java)

    val authGate: AuthGate =
        AuthGate(context.applicationContext, api, csrfProvider = { sessionStore.current.biliJct })

    val cookieRefresher: CookieRefresher = CookieRefresher(api, sessionStore)

    /** B3 全局风控闸门。进程单例，跨所有请求共享冷却/限速状态。 */
    private val riskCooldown = com.biliseek.core.network.internal.RiskCooldown()
    private val requestThrottle = com.biliseek.core.network.internal.RequestThrottle()

    val loginManager: LoginManager = LoginManager(api, sessionStore, authGate, cookieJar::clear)

    val repository: BiliRepository = BiliRepository(
        api, authGate, sessionStore, cookieRefresher, riskCooldown, requestThrottle,
        onSessionExpired = { loginManager.expire() },
    )

    /**
     * 播放器取流时要用的请求头。
     * B 站 CDN 校验 Referer，ExoPlayer 的 DataSource 必须带上，否则 403。
     */
    val mediaRequestHeaders: Map<String, String> = mapOf(
        "User-Agent" to BILI_USER_AGENT,
        "Referer" to "$BILI_ORIGIN/",
        "Origin" to BILI_ORIGIN,
    )

    companion object {
        private const val UPLOAD_TIMEOUT_S = 60

        @Volatile
        private var instance: BiliNetwork? = null

        fun get(context: Context): BiliNetwork =
            instance ?: synchronized(this) {
                instance ?: BiliNetwork(context).also { instance = it }
            }
    }
}
