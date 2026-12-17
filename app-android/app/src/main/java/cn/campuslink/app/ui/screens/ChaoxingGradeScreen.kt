package cn.campuslink.app.ui.screens

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.campuslink.app.CampusLinkApp
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.AppTopBar
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.pressableClick

/**
 * 课程综合成绩。
 *
 * ## 为什么是 WebView 而不是自己解析
 *
 * 学习通的「综合成绩」页（`mooc2-ans/mycourse/stu?...&pageHeader=6`）
 * 是**脚本渲染**的：服务端返回的 HTML 里只有导航和诚信承诺书，
 * 分数由页面里的 JS 再发一次请求才出现。抓静态 HTML 只能拿到一张
 * 空壳 —— 这也是为什么之前按 `studentgrade` 那套地址一路 404。
 *
 * 所以这里直接把官方页面加载出来：数据永远和 App 里一致，
 * 也不用跟着学习通的成绩算法改代码。
 *
 * ## URL 怎么来的
 *
 * `stucoursemiddle?...&ismooc2=1&v=2` 会 302 到新版课程页，Location 里
 * 带着一个 mooc2-ans 专用的 `enc`（和 mooc1 那个不是同一个）。
 * 这个 enc 有时效，所以**每次打开现换一次**，不缓存。
 *
 * 换到新版页面后把 `pageHeader=-1` 改成 `6`，落到的才是成绩标签页。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ChaoxingGradeScreen(
    courseId: String,
    classId: String,
    cpi: String?,
    courseName: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as? CampusLinkApp
    var cookieLoaded by remember { mutableStateOf(false) }
    var headerApplied by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var retriedOnce by remember { mutableStateOf(false) }

    val entryUrl = buildString {
        append("https://mooc1.chaoxing.com/visit/stucoursemiddle")
        append("?courseid=").append(courseId)
        append("&clazzid=").append(classId)
        cpi?.let { append("&cpi=").append(it) }
        append("&ismooc2=1&v=2")
    }

    LaunchedEffect(courseId) {
        val cookie = app?.sessionStore?.chaoxingCookie()
        if (!cookie.isNullOrBlank()) {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            // 新版课程页在 mooc2-ans 子域，cookie 必须按 .chaoxing.com 灌，
            // 只写 mooc1 的话页面会当成未登录
            cookie.split(';').map { it.trim() }.filter { it.contains('=') }.forEach { pair ->
                cm.setCookie("https://mooc2-ans.chaoxing.com", "$pair; domain=.chaoxing.com; path=/")
                cm.setCookie("https://mooc1.chaoxing.com", "$pair; domain=.chaoxing.com; path=/")
            }
            cm.flush()
        }
        cookieLoaded = true
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(AppColor.page())
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        AppTopBar(title = courseName, onBack = onBack, titleMaxLines = 2)
        Text(
            "综合成绩 · 来自学习通",
            style = Tok.TypeScale.caption,
            color = AppText.secondary(),
            modifier = Modifier.padding(horizontal = Tok.Space.lg, vertical = 6.dp),
        )

        if (cookieLoaded) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        webView = this
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // 学习通的新版页面按桌面宽度排版（1200px 以上）。
                        // 不开 wideViewPort 的话右侧的分数会被裁在屏幕外 ——
                        // 用户看到的是一张"什么都没有"的成绩页。
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                // 302 到新版课程页之后，把标签页钉在「成绩」上。
                                // 只改一次：改完的地址里已经是 6，再改就死循环了
                                val u = url ?: return
                                if (!headerApplied && u.contains("mooc2-ans") && u.contains("pageHeader=")) {
                                    headerApplied = true
                                    view.loadUrl(u.replace(Regex("pageHeader=-?\\d+"), "pageHeader=6"))
                                }
                            }

                            override fun onReceivedError(
                                view: WebView,
                                request: WebResourceRequest,
                                error: WebResourceError,
                            ) {
                                // 主文档失败才提示；子资源（图片/样式）失败不该盖住整页
                                if (!request.isForMainFrame) return
                                // TLS 类错误在移动网络/代理下常常是一次性的（握手被掐断），
                                // 自动重来一次往往就过了；只重试一次，避免死循环
                                if (!retriedOnce) {
                                    retriedOnce = true
                                    headerApplied = false
                                    // 延迟期间 WebView 可能已被 onRelease 销毁
                                    // （用户 600ms 内返回/旋转），那时 loadUrl 会抛。
                                    view.postDelayed({
                                        if (view.url != null || view.progress >= 0) {
                                            runCatching { view.loadUrl(entryUrl) }
                                        }
                                    }, 600)
                                    return
                                }
                                errorText = error.description?.toString() ?: "网页无法打开"
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                errorText = null
                            }
                        }
                        loadUrl(entryUrl)
                    }
                },
                onRelease = { view ->
                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                    view.destroy()
                },
                modifier = Modifier.fillMaxWidth().fillMaxSize(),
            )
        }

        errorText?.let { msg ->
            Column(
                // 放在 WebView 之后时，如果不占权重就分不到高度 ——
                // 错误提示会被挤成 0 像素，用户只看到一片白。
                Modifier.fillMaxWidth().weight(1f).padding(Tok.Space.lg),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            ) {
                Text(
                    "学习通的成绩页没能打开：$msg",
                    style = Tok.TypeScale.caption,
                    color = AppText.tertiary(),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(Tok.Space.sm))
                Text(
                    "这台手机的网页组件（WebView）打不开学习通，可以先看上面的\"已批作业平均分\"。",
                    style = Tok.TypeScale.micro,
                    color = AppText.tertiary(),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(Tok.Space.md))
                Text(
                    "重试",
                    style = Tok.TypeScale.callout,
                    color = AppColor.accent(),
                    modifier = Modifier
                        .pressableClick(onClick = {
                            errorText = null
                            retriedOnce = false
                            headerApplied = false
                            webView?.loadUrl(entryUrl)
                        }, pressedScale = 0.95f)
                        .padding(horizontal = Tok.Space.lg, vertical = Tok.Space.xs),
                )
            }
        }
    }
}
