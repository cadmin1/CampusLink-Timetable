package cn.campuslink.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学习通 cookie 名字的提取。
 *
 * 这段逻辑决定了登出/过期时**要清哪些 key**。清少了，WebView 里那个
 * 已经失效的 `_uid` 还活着，登录页会在第一帧就把坏 cookie 认成登录成功，
 * 形成"过期 → 弹登录 → 立刻成功 → 又过期"的死循环；清多了，
 * 会把用户其它网站（AI 网页）的登录一起踢掉。
 */
class ChaoxingCookiesTest {

    @Test
    fun `从 cookie 串里取出所有 key`() {
        val names = ChaoxingCookies.cookieNames("_uid=123; UID=123; fid=456; _d=abc==")
        assertEquals(listOf("_uid", "UID", "fid", "_d"), names)
    }

    @Test
    fun `值里带分号以外的特殊字符不影响解析`() {
        // base64 值里常有 = 和 /，按**第一个**等号切分才不会截错名字
        assertEquals(listOf("_d"), ChaoxingCookies.cookieNames("_d=aGVsbG8=/world=="))
    }

    @Test
    fun `空串和 null 返回空列表`() {
        assertTrue(ChaoxingCookies.cookieNames(null).isEmpty())
        assertTrue(ChaoxingCookies.cookieNames("").isEmpty())
        assertTrue(ChaoxingCookies.cookieNames("   ").isEmpty())
    }

    @Test
    fun `没有等号的片段被忽略`() {
        // 有些站点会下发 flag 形式的 cookie；没有名字就没有可清的 key
        assertEquals(listOf("_uid"), ChaoxingCookies.cookieNames("$_NO_NAME; _uid=1; ="))
    }

    @Test
    fun `重复的 key 只出现一次`() {
        assertEquals(listOf("_uid"), ChaoxingCookies.cookieNames("_uid=1; _uid=2"))
    }

    private companion object {
        /** 一个不含等号的片段，用常量避免被当成变量插值 */
        const val _NO_NAME = "noequals"
    }
}
