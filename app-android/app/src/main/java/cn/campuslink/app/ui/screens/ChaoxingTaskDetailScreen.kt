package cn.campuslink.app.ui.screens

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.campuslink.app.CampusLinkApp
import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppTopBar
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.Tok

/**
 * 作业/考试详情。
 *
 * ## 有链接时走 WebView
 *
 * 作业里有题干、附件、提交框、批阅意见 —— 照着做一遍等于重写学习通。
 * 有原始页面就直接加载：既完整又不用维护。
 *
 * ## 没有链接时也不能只报"打不开"
 *
 * 实测（2026-11）学习通作业/考试列表页的每一条 `<li>` 都没有 href，
 * 进入作业/考试是页面脚本 `startTest(...)`/`openWork(...)` 触发的，
 * 解析不到可以跳转的地址。早先的版本在这种情况下整页只有一句
 * "没有详情链接"，用户点进来什么也没得到 —— 而这恰恰是最需要
 * 看到"哪门课、什么状态、什么时候截止"的时候。
 * 现在改成信息页：把已有的字段摊开，再看有没有课程页可以跳。
 *
 * ## cookie 怎么带进去
 *
 * 学习通的详情页靠 cookie 鉴权。WebView 的 cookie 与本机存储**不共享**，
 * 所以要在加载前把登录时抓到的整包 cookie 灌回 CookieManager。
 * 这是唯一一处把存储的 cookie 交给系统组件的地方，注释在此说明。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ChaoxingTaskDetailScreen(
    task: ChaoxingTask,
    onBack: () -> Unit,
    onGenerateBank: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as? CampusLinkApp
    var cookieLoaded by remember { mutableStateOf(false) }

    LaunchedEffect(task.taskId) {
        val cookie = app?.sessionStore?.chaoxingCookie()
        if (!cookie.isNullOrBlank()) {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            // 把 cookie 串拆回 "k=v" 逐条写入；学习通跨多个子域，两个都灌
            val domain = "chaoxing.com"
            cookie.split(';').map { it.trim() }.filter { it.contains('=') }.forEach { pair ->
                cm.setCookie("https://mooc1.chaoxing.com", "$pair; domain=.chaoxing.com; path=/")
                cm.setCookie("https://i.chaoxing.com", "$pair; domain=$domain; path=/")
            }
            cm.flush()
        }
        cookieLoaded = true
    }

    Column(
        Modifier
            .fillMaxSize()
            // 这页是叠在「待办」页上画的，不铺底色会把下面的待办透出来
            .background(AppColor.page())
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        AppTopBar(
            title = task.title,
            onBack = onBack,
            titleMaxLines = 2,
            actions = {
                if (onGenerateBank != null && !task.detailUrl.isNullOrBlank()) {
                    androidx.compose.material3.TextButton(onClick = onGenerateBank) {
                        Text(
                            "生成题库",
                            style = Tok.TypeScale.caption,
                            color = AppColor.accent(),
                        )
                    }
                }
            },
        )

        Text(
            "${task.courseName} · ${task.statusRaw}",
            style = Tok.TypeScale.caption,
            color = AppText.secondary(),
            modifier = Modifier.padding(horizontal = Tok.Space.lg, vertical = 6.dp),
        )
        if (onGenerateBank != null && task.detailUrl.isNullOrBlank()) {
            Text(
                "这条任务没有详情链接，暂时无法生成题库；请先在待办页刷新学习通。",
                style = Tok.TypeScale.caption,
                color = AppColor.warning(),
                modifier = Modifier.padding(horizontal = Tok.Space.lg, vertical = 2.dp),
            )
        }

        // 老数据里存的是相对路径（`/mooc-ans/work/...`）。WebView 会把它当成本地
        // 文件（`file:///mooc-ans/...`）打开，用户看到的是
        // "网页无法打开 / ERR_ACCESS_DENIED"。所以读出来时统一补成绝对地址 ——
        // 不等下一次刷新，用户点了就能进。
        val url = task.detailUrl
            ?.let { raw ->
                when {
                    raw.startsWith("//") -> "https:$raw"
                    raw.startsWith("/") -> "https://mooc1.chaoxing.com$raw"
                    else -> raw
                }
            }
            ?.takeIf { isChaoxingUrl(it) }
        if (url.isNullOrBlank()) {
            // 链接不是学习通的，或者根本没有链接，都走信息页 ——
            // 不能在"作业详情"这个壳里打开任意第三方页面（钓鱼面），
            // 也不能只报一句"打不开"。
            TaskInfoPane(task)
            return@Column
        }

        if (cookieLoaded) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        loadUrl(url)
                    }
                },
                // 必须显式 destroy：WebView 持有 Activity Context 和整份渲染进程，
                // 只靠组合器丢弃等于每看一次详情泄漏一个，且退出页面后
                // 它里面的学习通登录态还活着。
                onRelease = { view ->
                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                    view.destroy()
                },
                modifier = Modifier.fillMaxWidth().fillMaxSize(),
            )
        }
    }
}

/**
 * 只放行学习通自己的页面。
 *
 * 解析器对链接的要求很宽（含 `/` 或 `?` 就算），第三方链接一旦进了
 * 这个开了 JS 的 WebView，用户会在"作业详情"的壳里看到任意网页 ——
 * 这是最容易被拿来钓鱼的界面。相对路径按学习通处理。
 */
private fun isChaoxingUrl(raw: String): Boolean {
    val v = raw.trim()
    if (v.startsWith("/")) return true
    val host = runCatching { java.net.URI(v).host }.getOrNull()?.lowercase() ?: return false
    // 必须是"域名本身"或"它的子域"，不能只看后缀 ——
    // endsWith("chaoxing.com") 会把 evilchaoxing.com 也放进来，
    // 攻击者只要注册一个这种域名就能在这个开了 JS 的壳里钓鱼。
    return CHAOXING_HOSTS.any { host == it || host.endsWith(".$it") }
}

private val CHAOXING_HOSTS = listOf("chaoxing.com", "chaoxing.cn")
