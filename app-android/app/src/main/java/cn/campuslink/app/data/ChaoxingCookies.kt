package cn.campuslink.app.data

import android.webkit.CookieManager

/**
 * 清掉学习通的登录态 cookie。
 *
 * ## 为什么不能直接 removeAllCookies()
 *
 * `CookieManager` 是**整个 App 共用**的，不只学习通用。里面还存着用户
 * 在作业详情、成绩页之外打开的其它站点的登录态。一次 removeAllCookies
 * 会把这些一起踢掉 —— 用户只是学习通会话过期了，没理由连别的登录
 * 一起重来。
 *
 * 所以只按**学习通的域名**逐条过期。
 *
 * ## 为什么必须清这一份
 *
 * App 里有**两份**学习通 cookie：
 *   1. `SessionStore` 里存的那串（抓取时用）
 *   2. `CookieManager` 里 WebView 自己那份（登录页和作业详情页用）
 *
 * 会话过期时如果只清第 1 份，登录页一打开，WebView 手里那份**已经失效
 * 但仍然带 `_uid`** 的 cookie 会被登录页的"抓取"逻辑立刻认成登录成功，
 * 又把同一个坏 cookie 存回去 —— 刷新 → 过期 → 弹登录 → 立刻"登录成功"
 * → 再刷新，无限循环，用户一次都没机会输密码。
 */
object ChaoxingCookies {

    /**
     * 学习通会用到的域名。
     *
     * 登录、课程页、作业页分布在不同子域，cookie 是按 `.chaoxing.com`
     * 下发的，所以每个子域都要逐条过期一遍 —— [CookieManager.setCookie]
     * 只影响传入的那个 URL。
     */
    private val HOSTS = listOf(
        "https://passport2.chaoxing.com",
        "https://i.chaoxing.com",
        "https://mooc1.chaoxing.com",
        "https://mooc1-1.chaoxing.com",
        "https://mooc2.chaoxing.com",
        "https://mooc2-ans.chaoxing.com",
        "https://mobilelearn.chaoxing.com",
        "https://www.chaoxing.com",
        "https://chaoxing.com",
    )

    /**
     * 把 [cookie] 里的每个名字在 [HOSTS] 上过期掉。
     *
     * 传 null 时退化成"不看名字，直接让常见的那几个 key 过期" ——
     * 调用方拿不到原 cookie 时（比如换设备、数据被清过）也能兜底。
     */
    fun expire(cookie: String?) {
        val names = cookieNames(cookie).ifEmpty { FALLBACK_NAMES }
        val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
        runCatching {
            cm.setAcceptCookie(true)
            for (host in HOSTS) {
                for (name in names) {
                    // 三个字段缺一不可，少一个这条过期指令就**会被忽略**：
                    //
                    // - domain=.chaoxing.com
                    //   学习通的 cookie 是按父域下发的。只写 host 时，
                    //   CookieManager 认为"要在 mooc1.chaoxing.com 上新建一条
                    //   本域 cookie"，而那条父域 cookie 纹丝不动 ——
                    //   于是清了等于没清，登录页拿到的还是旧 _uid。
                    // - path=/  同上，路径对不上就新建一条而不是覆盖。
                    // - Expires=Thu, 01 Jan 1970 00:00:00 GMT
                    //   Android 的 CookieManager 认 Expires，不认 Max-Age，
                    //   只写 Max-Age 时同样被静默丢弃。
                    for (domainAttr in listOf("domain=.chaoxing.com; ", "")) {
                        for (path in listOf("/", "")) {
                            cm.setCookie(
                                host,
                                "$name=; ${domainAttr}Expires=Thu, 01 Jan 1970 00:00:00 GMT; " +
                                    "Max-Age=0" + (if (path.isNotEmpty()) "; path=$path" else ""),
                            )
                        }
                    }
                }
            }
            cm.flush()
        }
    }

    /** 从 "k1=v1; k2=v2" 里取出所有名字。纯函数，便于单测 */
    internal fun cookieNames(cookie: String?): List<String> {
        if (cookie.isNullOrBlank()) return emptyList()
        return cookie.split(';')
            .mapNotNull { pair ->
                val eq = pair.indexOf('=')
                if (eq <= 0) null else pair.substring(0, eq).trim().takeIf { it.isNotEmpty() }
            }
            .distinct()
    }

    /** 拿不到原 cookie 时，至少把学习通鉴权真正依赖的这几个清掉 */
    private val FALLBACK_NAMES = listOf("_uid", "UID", "_d", "fid", "uf", "lv", "vc", "vc3")
}
