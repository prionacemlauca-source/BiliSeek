package com.biliseek.core.network

import com.biliseek.core.network.internal.BiliCookieJar
import com.biliseek.core.network.internal.BiliCredentials
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cookie 作用域：账号 / 指纹 Cookie 只能发给 B 站自己的 HTTPS 主机。
 * 全部用内存里的假凭据，不访问真实服务。
 */
class BiliCookieJarTest {

    private val credentials = BiliCredentials(
        buvid3 = "b3",
        buvid4 = "b4",
        ticket = "ticket",
        ticketExpiresAt = 0,
        wbiImgKey = "img",
        wbiSubKey = "sub",
        wbiFetchedAt = 0,
        activated = true,
        bNut = "1700000000",
    )
    private val session = BiliSession(
        sessData = "sess",
        biliJct = "jct",
        dedeUserId = "10001",
        refreshToken = "refresh",
    )

    private fun jar(
        credentials: BiliCredentials = this.credentials,
        session: BiliSession = this.session,
        clock: () -> Long = System::currentTimeMillis,
    ) = BiliCookieJar({ credentials }, { session }, clock)

    private fun cookie(
        name: String,
        value: String,
        domain: String = "bilibili.com",
        path: String = "/",
        expiry: Long? = null,
    ) = Cookie.Builder()
        .name(name)
        .value(value)
        .domain(domain)
        .path(path)
        .secure()
        .apply { if (expiry != null) expiresAt(expiry) }
        .build()

    @Test
    fun `账号凭据只发给 B 站 HTTPS 主机`() {
        val jar = jar()
        val bili = "https://api.bilibili.com/x/web-interface/nav".toHttpUrl()
        val names = jar.loadForRequest(bili).map { it.name }
        assertTrue(names.contains("SESSDATA"))
        assertTrue(names.contains("bili_jct"))
        assertTrue(names.contains("DedeUserID"))

        // 短链、字幕 CDN、伪造后缀、明文 HTTP 都不带账号 Cookie。
        assertTrue(jar.loadForRequest("https://b23.tv/AbCd123".toHttpUrl()).isEmpty())
        assertTrue(jar.loadForRequest("https://aisubtitle.hdslb.com/a.json".toHttpUrl()).isEmpty())
        assertTrue(jar.loadForRequest("https://bilibili.com.evil.example/x".toHttpUrl()).isEmpty())
        assertTrue(jar.loadForRequest("https://evilbilibili.com/x".toHttpUrl()).isEmpty())
        assertTrue(jar.loadForRequest("http://api.bilibili.com/x".toHttpUrl()).isEmpty())
    }

    @Test
    fun `未登录时不注入账号 Cookie`() {
        val names = jar(session = BiliSession.EMPTY)
            .loadForRequest("https://api.bilibili.com/x".toHttpUrl())
            .map { it.name }
        assertFalse(names.contains("SESSDATA"))
        assertTrue(names.contains("buvid3"))
    }

    @Test
    fun `账号态清空后内存里的旧账号 Cookie 不再补回`() {
        val jar = jar(credentials = BiliCredentials.EMPTY, session = BiliSession.EMPTY)
        val api = "https://api.bilibili.com/x".toHttpUrl()
        val old = cookie("SESSDATA", "old")
        jar.saveFromResponse(api, listOf(old))
        assertTrue(jar.loadForRequest(api).none { it.name == "SESSDATA" })
    }

    @Test
    fun `服务器 Cookie 只在域名和路径都匹配时发送`() {
        val jar = jar(credentials = BiliCredentials.EMPTY, session = BiliSession.EMPTY)
        val api = "https://api.bilibili.com/x".toHttpUrl()
        val cookie = cookie("theme", "abc", path = "/x")
        jar.saveFromResponse(api, listOf(cookie))

        assertTrue(jar.loadForRequest("https://api.bilibili.com/x/1".toHttpUrl()).any { it.name == "theme" })
        assertFalse(jar.loadForRequest("https://api.bilibili.com/y/1".toHttpUrl()).any { it.name == "theme" })
        assertFalse(jar.loadForRequest("https://b23.tv/x/1".toHttpUrl()).any { it.name == "theme" })
    }

    @Test
    fun `非 B 站主机下发的 Cookie 不进入内存缓存`() {
        val jar = jar(credentials = BiliCredentials.EMPTY, session = BiliSession.EMPTY)
        val shortLink = "https://b23.tv/AbCd123".toHttpUrl()
        val cookie = cookie("theme", "abc", domain = "b23.tv")
        jar.saveFromResponse(shortLink, listOf(cookie))
        assertTrue(jar.loadForRequest("https://b23.tv/AbCd123".toHttpUrl()).isEmpty())
    }

    @Test
    fun `clear 清掉登出后的服务器 Cookie`() {
        val jar = jar(credentials = BiliCredentials.EMPTY, session = BiliSession.EMPTY)
        val api = "https://api.bilibili.com/x".toHttpUrl()
        val cookie = cookie("theme", "abc")
        jar.saveFromResponse(api, listOf(cookie))
        assertTrue(jar.loadForRequest(api).any { it.name == "theme" })

        jar.clear()
        assertTrue(jar.loadForRequest(api).none { it.name == "theme" })
    }

    @Test
    fun `服务器 Cookie 到期后不再发送`() {
        var now = 1_000_000L
        val jar = jar(credentials = BiliCredentials.EMPTY, session = BiliSession.EMPTY, clock = { now })
        val api = "https://api.bilibili.com/x".toHttpUrl()
        val cookie = cookie("theme", "abc", expiry = now + 1_000)
        jar.saveFromResponse(api, listOf(cookie))
        assertTrue(jar.loadForRequest(api).any { it.name == "theme" })

        now += 1_001
        assertTrue(jar.loadForRequest(api).none { it.name == "theme" })
    }

    @Test
    fun `服务器下发过期 Cookie 时从缓存删除`() {
        var now = 1_000_000L
        val jar = jar(credentials = BiliCredentials.EMPTY, session = BiliSession.EMPTY, clock = { now })
        val api = "https://api.bilibili.com/x".toHttpUrl()
        jar.saveFromResponse(api, listOf(cookie("theme", "abc", expiry = now + 60_000)))
        assertTrue(jar.loadForRequest(api).any { it.name == "theme" })

        jar.saveFromResponse(api, listOf(cookie("theme", "gone", expiry = now)))
        assertTrue(jar.loadForRequest(api).none { it.name == "theme" })
    }
}
