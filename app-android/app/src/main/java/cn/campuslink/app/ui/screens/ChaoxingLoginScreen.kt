package cn.campuslink.app.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppTopBar
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.Tok

/**
 * 学习通登录：用 WebView 打开官方登录页，登录成功后抓 cookie。
 *
 * ## 为什么不自己发登录请求
 *
 * 学习通的密码是 AES 加密后提交的，而且**服务端会按风险决定是否弹滑块验证码**
 * （换设备、换 IP、连续失败都会触发）。纯 HTTP 登录遇到验证码就彻底没辙，
 * 而 WebView 里它就是官方页面的一部分，用户自己滑一下就过去了。
 *
 * 这样做还有一个额外好处：**密码不经过我们任何代码**，也就不必为它的
 * 存储和传输担责。
 *
 * ## 什么时候算登录成功
 *
 * 不看 URL 是否是某个固定地址（学习通登录后会跳多个中转页），
 * 而是看 cookie 里有没有 `_uid` —— 这是三个独立开源实现共同采用的判据，
 * 也是学习通鉴权的实际依据。抓到就把**整包 cookie** 存下来：
 * 只挑 `_uid` 存的话，学习通哪天换了判定依据就会静默失效。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ChaoxingLoginScreen(
    onLoggedIn: (cookie: String) -> Unit,
    onBack: () -> Unit,
) {
    var loading by remember { mutableStateOf(true) }
    var capturing by remember { mutableStateOf(false) }

    // 打开登录页那一刻 WebView 里已有的 cookie。
    //
    // 正常情况下它应该是空的（会话过期时已经被清掉了）。但万一是"过期
    // 判定"和"清 cookie"之间出了问题、WebView 里还留着那个坏 `_uid`，
    // 登录页会在**第一帧就判定登录成功**，把坏 cookie 存回去 ——
    // 于是又过期、又弹登录页，用户一次都没机会输密码。
    //
    // 记下快照，只接受**和它不一样**的 cookie 作为登录成功。
    val baseline = remember {
        fun read(): String = runCatching {
            CookieManager.getInstance().getCookie("https://i.chaoxing.com").orEmpty()
        }.getOrDefault("")

        val existing = read()
        // 兜底：进来时如果 WebView 还带着 _uid，说明是个没被清干净的旧会话。
        // 先把它过期掉，否则这一页会在加载完第一帧就"登录成功"。
        if (!existing.contains("_uid=")) {
            existing
        } else {
            cn.campuslink.app.data.ChaoxingCookies.expire(existing)
            // 快照必须是**清完之后**的真实状态，不能直接写 ""。
            //
            // 写 "" 的话，万一这次过期没生效（域名/路径没对上、系统忽略
            // 了过期指令），WebView 里那个坏 cookie 就和 "" 不相等，
            // tryCaptureCookie 照样把它当成"这次登录的结果"存回去 ——
            // 循环原封不动。清完再读一次，坏 cookie 才会和快照相等而被拒。
            read()
        }
    }

    BackHandler { onBack() }

    Column(
        Modifier
            .fillMaxSize()
            // 这页叠在「待办」页上画，必须自己铺底色，否则下面的内容会透上来
            .background(AppColor.page())
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        AppTopBar(title = "登录学习通", onBack = onBack)

        Text(
            "登录由学习通官方页面完成。我们不会保存你的密码，" +
                "只保留登录状态用于读取作业与考试。",
            style = Tok.TypeScale.caption,
            color = AppText.secondary(),
            modifier = Modifier.padding(horizontal = Tok.Space.lg, vertical = Tok.Space.sm),
        )

        if (loading) {
            LinearProgressIndicator(
                Modifier.fillMaxWidth().padding(horizontal = Tok.Space.lg),
                color = AppColor.accent(),
            )
        }

        Box(Modifier.fillMaxSize()) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString =
                            "Mozilla/5.0 (Linux; Android 14; Pixel) AppleWebKit/537.36 " +
                                "(KHTML, like Gecko) Chrome/118.0.0.0 Mobile Safari/537.36"
                        // 第三方 cookie 必须开：学习通的登录态跨多个子域
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                                loading = true
                            }

                            override fun onPageFinished(v: WebView?, url: String?) {
                                loading = false
                                tryCaptureCookie(
                                    url = url,
                                    alreadyCapturing = capturing,
                                    baseline = baseline,
                                    onCaptured = { cookie ->
                                        capturing = true
                                        onLoggedIn(cookie)
                                        true
                                    },
                                    isCapturing = { capturing },
                                )
                            }
                        }
                        loadUrl("https://passport2.chaoxing.com/login?refer=https%3A%2F%2Fi.chaoxing.com")
                    }
                },
                update = { /* 不重建 WebView：重建会丢掉登录过程中的表单状态 */ },
                // 必须显式 destroy：WebView 持有 Activity Context 和整份渲染进程。
                // 登录页在"会话过期 → 重新登录"的循环里会被反复创建，
                // 不释放就是每过期一次泄漏一个 WebView。
                onRelease = { view ->
                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                    view.destroy()
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * 页面加载完成时尝试取 cookie。
 *
 * 抽成顶层函数是为了能被单独读懂：判据只有一条 ——
 * **有没有 `_uid`**。有就是登录成功，取整包返回。
 */
private fun tryCaptureCookie(
    url: String?,
    alreadyCapturing: Boolean,
    /** 打开登录页之前 WebView 里已有的 cookie */
    baseline: String,
    onCaptured: (String) -> Boolean,
    isCapturing: () -> Boolean,
) {
    if (isCapturing()) return
    val target = url?.takeIf { it.isNotBlank() } ?: "https://i.chaoxing.com"
    val cookie = CookieManager.getInstance().getCookie(target) ?: return
    if (!shouldAcceptCookie(cookie, baseline)) return
    onCaptured(cookie)
}

/**
 * 这条 cookie 是不是"这次登录"的结果。
 *
 * 两条判据缺一不可：
 *  1. 带 `_uid` —— 学习通鉴权的实际依据，没有它说明还停在登录页；
 *  2. 和打开登录页时的快照**不同** —— 完全相同说明是那个没被清干净的
 *     旧会话。认了它就会把坏 cookie 存回去，形成
 *     "过期 → 弹登录 → 立刻成功 → 又过期" 的死循环。
 */
internal fun shouldAcceptCookie(cookie: String?, baseline: String): Boolean {
    if (cookie.isNullOrBlank()) return false
    if (!cookie.contains("_uid=")) return false
    return cookie != baseline
}
