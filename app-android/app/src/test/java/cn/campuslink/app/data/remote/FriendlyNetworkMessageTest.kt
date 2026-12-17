package cn.campuslink.app.data.remote

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

/**
 * 网络异常分类的单元测试。
 *
 * 分类错了的后果不是崩，而是用户看到一句驴唇不对马嘴的提示 ——
 * 比如连接被重置却说成"账号或密码不对"，会把排查方向整个带偏。
 * 所以每一类都必须落在正确的关键词上。
 */
class FriendlyNetworkMessageTest {

    @Test
    fun `DNS 失败要提示解析`() {
        val msg = friendlyNetworkMessage(UnknownHostException("supabase.co"))
        assertTrue(msg!!.contains("解析"))
    }

    @Test
    fun `超时要提示超时`() {
        val msg = friendlyNetworkMessage(SocketTimeoutException("timeout"))
        assertTrue(msg!!.contains("超时"))
    }

    @Test
    fun `连接重置要提示阻断与换网络`() {
        val msg = friendlyNetworkMessage(SocketException("Connection reset by peer"))
        assertTrue(msg!!.contains("重置"))
        assertTrue(msg.contains("代理") || msg.contains("Wi-Fi"))
    }

    @Test
    fun `连接被拒要提示连不上`() {
        val msg = friendlyNetworkMessage(ConnectException("Connection refused"))
        assertTrue(msg!!.contains("连不上") || msg.contains("重置"))
    }

    @Test
    fun `证书握手失败要提示安全连接`() {
        val msg = friendlyNetworkMessage(SSLHandshakeException("handshake_failure"))
        assertTrue(msg!!.contains("安全连接"))
    }

    @Test
    fun `TLS 被中间人打断也提示安全连接`() {
        val msg = friendlyNetworkMessage(SSLException("Connection reset"))
        assertTrue(msg!!.contains("安全连接"))
    }

    @Test
    fun `非网络异常返回 null 交给调用方原样展示`() {
        assertNull(friendlyNetworkMessage(IllegalStateException("业务炸了")))
        assertNull(friendlyNetworkMessage(AuthException("Invalid login credentials", 400)))
    }
}
