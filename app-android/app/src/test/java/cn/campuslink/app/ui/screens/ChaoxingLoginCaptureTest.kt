package cn.campuslink.app.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 登录页"抓 cookie"的判据。
 *
 * 这里守的是**无限刷新**那个 bug：会话过期时 WebView 里会留下一个
 * 已经失效、但仍然带 `_uid` 的旧 cookie。如果登录页把它当成"这次登录
 * 成功"，就会把同一个坏 cookie 存回去 —— 刷新 → 过期 → 弹登录 →
 * 秒成功 → 再刷新，用户一次都没机会输密码。
 */
class ChaoxingLoginCaptureTest {

    private val stale = "_uid=123; UID=123; fid=456; _d=abc"

    @Test
    fun `新登录的 cookie 被接受`() {
        assertTrue(shouldAcceptCookie("_uid=999; UID=999", stale))
    }

    @Test
    fun `和快照完全一样的旧 cookie 被拒绝`() {
        // 这正是死循环的入口：页面一加载完，cookie 和进来时一模一样
        assertFalse(shouldAcceptCookie(stale, stale))
    }

    @Test
    fun `没有 _uid 说明还停在登录页`() {
        assertFalse(shouldAcceptCookie("_d=abc; fid=1", ""))
        assertFalse(shouldAcceptCookie("_d=abc; fid=1", stale))
    }

    @Test
    fun `空 cookie 被拒绝`() {
        assertFalse(shouldAcceptCookie(null, stale))
        assertFalse(shouldAcceptCookie("", ""))
        assertFalse(shouldAcceptCookie("   ", ""))
    }

    @Test
    fun `快照为空时任何带 _uid 的 cookie 都能接受`() {
        // 正常路径：过期时 cookie 已清干净，登录页进来快照是空的
        assertTrue(shouldAcceptCookie(stale, ""))
    }

    @Test
    fun `uid 值变了就算新会话`() {
        // 用户用同一个账号重新登录，_uid 可能相同，但其它字段会刷新 ——
        // 只要整串不同就该接受
        assertTrue(shouldAcceptCookie("_uid=123; UID=123; fid=456; _d=newValue", stale))
    }
}
