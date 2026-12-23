package cn.campuslink.app.data.remote

import android.util.Log
import cn.campuslink.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * 把底层网络异常翻译成用户能行动的话。
 *
 * OkHttp 的异常原文（`UnknownHostException` / `Connection reset` /
 * `SSLHandshakeException`…）对用户没有意义，而它们对应的处置完全不同：
 * 解析失败 = 没网；连接重置 / 证书中断 = 链路被阻断（换网络或代理）。
 *
 * 非网络层异常返回 null，由调用方按原样展示。
 *
 * 实测场景： Supabase 项目域名在国内部分网络被 TCP 重置，
 * 手机浏览器报 `ERR_CONNECTION_RESET`，到这里就是一句
 * "连不上同步服务器（连接被重置）" —— 一眼能看出不是账号问题。
 */
internal fun friendlyNetworkMessage(e: Throwable): String? = when {
    e is UnknownHostException -> "域名解析失败，当前网络可能没通"
    e is SocketTimeoutException -> "连接同步服务器超时，当前网络到服务器太慢"
    e is SSLException ->
        "到同步服务器的安全连接被中断，当前网络可能阻断了它。" +
            "可尝试更换 Wi-Fi / 移动数据，或使用代理"
    e is ConnectException || e is java.net.SocketException ->
        "连不上同步服务器（连接被重置），当前网络可能阻断了它。" +
            "可尝试更换 Wi-Fi / 移动数据，或使用代理"
    else -> null
}

/**
 * 云同步客户端（Supabase）。
 *
 * ## 为什么直接打 PostgREST 而不是引入 Supabase SDK
 *
 * 我们只需要四件事：登录、刷新 token、下拉、上传。Supabase 官方 SDK
 * （supabase-kt）拖进来的是整个 GoTrue + PostgREST + Realtime + Storage，
 * 几百个协程传递依赖，而这里 OkHttp + 五个接口就够。
 *
 * 安全性**不依赖这个客户端**：数据隔离由数据库的 RLS 策略保证
 * （`user_id = auth.uid()`）。anon key 被打进包、被反编译都无所谓 ——
 * 没有有效 token 的人，那些行对他不存在。
 *
 * ## 端点
 *
 * | 作用 | 端点 |
 * |---|---|
 * | 注册 | POST /auth/v1/signup |
 * | 登录 | POST /auth/v1/token?grant_type=password |
 * | 刷新 | POST /auth/v1/token?grant_type=refresh_token |
 * | 下拉 | GET /rest/v1/timetable_entries?select=* |
 * | 上传 | POST /rest/v1/timetable_entries?on_conflict=entry_id |
 */
class SupabaseSyncClient(
    private val url: String = BuildConfig.SUPABASE_URL,
    private val anonKey: String = BuildConfig.SUPABASE_ANON_KEY,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
    }

    /**
     * 带应用级重试的调用。
     *
     * 移动网络抖一下（连接被重置、读超时）是常事，跨境请求更明显。
     * OkHttp 自带的 retryOnConnectionFailure 只对"连接还没建起来"的失败
     * 有效；对**建连后读响应时被 reset** 无效，而后者在弱网下更常见。
     *
     * 退避 500ms → 1500ms：第一次失败多半是瞬时抖动；第二次再失败
     * 大概率是持续阻断，再等也是白等，直接报错让用户看见。
     *
     * **整个函数切 IO 线程**：所有走 withRetry 的都是阻塞 OkHttp 调用，
     * 而调用方（viewModelScope.launch）默认跑在主线程。Android 直接抛
     * NetworkOnMainThreadException —— 不切线程的登录/同步全都会
     * "网络异常，请稍后重试"。auth 三条路径实测踩过，这里一次性兜住全部。
     */
    private suspend fun <T> withRetry(block: suspend () -> Result<T>): Result<T> =
        withContext(Dispatchers.IO) {
            // 本地模式下**一个字节都不发**。这里拦而不是让调用方判断：
            // 调用点有几十个，靠"记得判断"迟早漏一个，而漏一个就意味着
            // "用户明明选了离线，App 还在偷偷上传课表"。
            // 与 ApiClient.requireOnline 同一套架构约束。
            if (localOnly) {
                return@withContext Result.failure(
                    SyncException("当前处于本地模式，未联网", httpCode = 0),
                )
            }
            var last = block()
            var delayMs = 500L
            repeat(2) { attempt ->
                if (last.isSuccess) return@withContext last
                // 4xx 是"请求本身有问题"（密码错、令牌失效、权限不足），
                // 重试只会把错误凭证反复提交三次并让用户多等 2 秒。
                // 只有 5xx / 408 / 429 / 网络层失败才值得重试。
                val code = last.exceptionOrNull()?.let { (it as? SyncException)?.httpCode } ?: 0
                if (code in 400..499 && code != 408 && code != 429) return@withContext last
                delay(delayMs)
                delayMs *= 3
                last = block()
                if (last.isSuccess) {
                    Log.i(TAG, "重试第 ${attempt + 1} 次后成功")
                    return@withContext last
                }
            }
            last
        }

    /**
     * 本地模式开关。由 TimetableRepository.setLocalOnly 统一设置。
     *
     * @Volatile：设置方在主线程，读取方在 IO 线程。
     */
    @Volatile
    var localOnly: Boolean = false

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** 是否配置了地址和 key。没配置时同步功能整体停用（App 仍可完全离线用）。 */
    val configured: Boolean
        get() = url.isNotBlank() && anonKey.isNotBlank()

    // ---------------------------------------------------------------- 登录 / 注册

    suspend fun signUp(email: String, password: String): Result<AuthSession> =
        auth("/auth/v1/signup", buildJson("email" to email, "password" to password))

    suspend fun signIn(email: String, password: String): Result<AuthSession> =
        auth(
            "/auth/v1/token?grant_type=password",
            buildJson("email" to email, "password" to password),
        )

    suspend fun refresh(refreshToken: String): Result<AuthSession> =
        auth(
            "/auth/v1/token?grant_type=refresh_token",
            buildJson("refresh_token" to refreshToken),
        )

    /**
     * 认证请求（注册/登录/刷新）。
     *
     * 线程切换由 withRetry 统一负责（它整体跑在 Dispatchers.IO 上），
     * 这里不再重复包一层。
     */
    private suspend fun auth(path: String, body: String): Result<AuthSession> =
        withRetry {
            runCatching {
                val req = Request.Builder()
                    .url("$url$path")
                    .header("apikey", anonKey)
                    .header("Content-Type", "application/json")
                    .post(body.toRequestBody(JSON_MEDIA))
                    .build()
                http.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) throw AuthException(parseError(text), resp.code)
                    json.decodeFromString<AuthSession>(text)
                }
                }.recoverCatching { e ->
                    Log.w(TAG, "auth failed: $path", e)
                    throw if (e is AuthException) e
                    else AuthException(
                        friendlyNetworkMessage(e) ?: "网络异常，请稍后重试",
                        0,
                    )
                }
        }

    // ---------------------------------------------------------------- 下拉

    /**
     * 拉取当前用户的全部条目（含墓碑）。
     *
     * 不做增量：课表一年几百行，全量拉取的流量以 KB 计，
     * 而增量查询要多传一个游标、多一条出错路径 —— 不值得。
     *
     * @param sinceIso 可选。给了就只拉这个时间之后变过的行（ISO-8601）。
     */
    suspend fun fetchEntries(
        accessToken: String,
        sinceIso: String? = null,
    ): Result<List<RemoteEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val query = buildString {
                append("/rest/v1/timetable_entries?select=*&order=updated_at.asc")
                if (sinceIso != null) append("&updated_at=gt.$sinceIso")
            }
            val req = Request.Builder()
                .url("$url$query")
                .header("apikey", anonKey)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw SyncException(parseError(text), resp.code)
                json.decodeFromString<List<RemoteEntry>>(text)
            }
        }
    }

    // ---------------------------------------------------------------- 上传

    /**
     * 上传一条（upsert）。
     *
     * `on_conflict=entry_id` + `Prefer: resolution=merge-duplicates` 让
     * PostgREST 按主键合并：存在则更新，不存在则插入。每条一次请求 ——
     * 课表一次同步最多几十条，串行可接受，也避免批量接口的部分失败难处理。
     *
     * @return 服务端返回的行（带权威 server_version 与 updated_at）
     */
    suspend fun upsertEntry(
        accessToken: String,
        entry: RemoteEntry,
    ): Result<RemoteEntry> = withContext(Dispatchers.IO) {
        runCatching {
            val body = json.encodeToString(RemoteEntry.serializer(), entry)
            val req = Request.Builder()
                // 参数名是 on_conflict（下划线），写成 on-conflict 会报
                // PGRST100 "failed to parse filter" —— PostgREST 把连字符
                // 当成了过滤表达式的一部分
                .url("$url/rest/v1/timetable_entries?on_conflict=entry_id")
                .header("apikey", anonKey)
                .header("Authorization", "Bearer $accessToken")
                .header("Prefer", "resolution=merge-duplicates,return=representation")
                .post(body.toRequestBody(JSON_MEDIA))
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw SyncException(parseError(text), resp.code)
                // return=representation 返回的是数组；取第一行
                json.decodeFromString<List<RemoteEntry>>(text).first()
            }
        }
    }

    // ---------------------------------------------------------------- 通用表操作
    //
    // 学期 / 作息 / 调课 / 待办 四张表结构一样（复合主键 + 同样的 RLS），
    // 所以用泛型统一处理，不为每张表写一遍几乎相同的代码。

    /**
     * 拉一整张表。
     *
     * @param sinceIso 只拉这个时刻之后变过的行（ISO-8601）。给了就走增量，
     *                 null 拉全量。**必须同时考虑 deleted_at** ——
     *                 删除也发生在过去，只看 updated_at 会漏掉墓碑。
     *
     * 失败时返回 `Result.failure`，由调用方决定是"整次同步失败"还是"跳过这张表"。
     */
    suspend fun <T> fetchTable(
        token: String,
        table: String,
        serializer: KSerializer<T>,
        sinceIso: String? = null,
    ): Result<List<T>> = withRetry {
        runCatching {
            val query = buildString {
                append("/rest/v1/$table?select=*&order=updated_at.asc")
                if (sinceIso != null) {
                    // or 语法：变过的行 + 被删掉的行
                    append("&or=(updated_at.gt.$sinceIso,deleted_at.gt.$sinceIso)")
                }
            }
            val req = Request.Builder()
                .url("$url$query")
                .header("apikey", anonKey)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw SyncException(parseError(text), resp.code)
                json.decodeFromString(ListSerializer(serializer), text)
            }
        }
    }

    /**
     * 带自定义过滤条件的整表查询（需要登录令牌）。
     * 例：`share_code=eq.XXXX&revoked_at=is.null&deleted_at=is.null`
     */
    suspend fun <T> fetchTableWhere(
        token: String,
        table: String,
        serializer: KSerializer<T>,
        query: String,
    ): Result<List<T>> = withRetry {
        runCatching {
            val req = Request.Builder()
                .url("$url/rest/v1/$table?select=*&$query")
                .header("apikey", anonKey)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw SyncException(parseError(text), resp.code)
                json.decodeFromString(ListSerializer(serializer), text)
            }
        }
    }

    /**
     * 公共题库只读接口（/public/v1/ 下）：只带 apikey，不要求登录。
     * 例：`/public/v1/banks`、`/public/v1/banks/{id}`
     */
    suspend fun <T> fetchPublic(
        path: String,
        serializer: KSerializer<T>,
    ): Result<T> = withRetry {
        runCatching {
            val req = Request.Builder()
                .url("$url$path")
                .header("apikey", anonKey)
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw SyncException(parseError(text), resp.code)
                json.decodeFromString(serializer, text)
            }
        }
    }

    /**
     * 写入 / 撤销共享快照（POST /public/v1/share，需登录令牌）。
     * 分享后调用：服务端写入 shared/shares/{share_code}.json 快照，
     * 其他用户才能按分享码导入副本。返回 false 表示服务端没有该路由。
     */
    suspend fun syncPublicShare(token: String, payload: JsonObject): Result<Boolean> = withRetry {
        runCatching {
            val req = Request.Builder()
                .url("$url/public/v1/share")
                .header("apikey", anonKey)
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@use false
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw SyncException(parseError(text), resp.code)
                true
            }
        }
    }

    /**
     * 发布 / 撤销发布到云端公共题库（POST /public/v1/publish，需登录令牌）。
     * 只更新公开目录项（题数由调用方传入）；题目快照由 syncPublicShare 写入。
     * 返回 false 表示服务端没有该路由（Supabase 直连部署），调用方走回落逻辑。
     */
    suspend fun publishPublicBank(token: String, payload: JsonObject): Result<Boolean> = withRetry {
        runCatching {
            val req = Request.Builder()
                .url("$url/public/v1/publish")
                .header("apikey", anonKey)
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@use false
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw SyncException(parseError(text), resp.code)
                true
            }
        }
    }

    /**
     * 公开题库浏览（不要求作者是自己，RLS 允许读取 visibility = PUBLIC 的行）。
     */
    suspend fun <T> fetchTableAnon(
        table: String,
        serializer: KSerializer<T>,
        query: String,
    ): Result<List<T>> = withRetry {
        runCatching {
            val req = Request.Builder()
                .url("$url/rest/v1/$table?select=*&$query")
                .header("apikey", anonKey)
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw SyncException(parseError(text), resp.code)
                json.decodeFromString(ListSerializer(serializer), text)
            }
        }
    }

    /**
     * 写一行（upsert）。
     *
     * @param conflict 冲突目标列，逗号分隔。复合主键要写全：
     *                `user_id,term_id`。写成 `on-conflict`（连字符）会被
     *                PostgREST 当成过滤表达式，报 PGRST100。
     * @param payload  行内容（JsonObject）
     */
    suspend fun <T> upsertRow(
        token: String,
        table: String,
        conflict: String,
        payload: JsonObject,
        serializer: KSerializer<T>,
    ): Result<T> = withRetry {
        runCatching {
            val req = Request.Builder()
                .url("$url/rest/v1/$table?on_conflict=$conflict")
                .header("apikey", anonKey)
                .header("Authorization", "Bearer $token")
                .header("Prefer", "resolution=merge-duplicates,return=representation")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw SyncException(parseError(text), resp.code)
                json.decodeFromString(ListSerializer(serializer), text).first()
            }
        }
    }

    /**
     * 批量写多行（一次请求）。
     *
     * ## 为什么要批量
     *
     * 逐条上传时 13 门课 = 13 次 HTTPS 往返，跨境每次 400ms 起步，
     * 光握手就五六秒。PostgREST 原生支持一次 POST 数组做 bulk upsert，
     * 同样 13 门课变成 1 次往返。
     *
     * @param payloads 行内容列表，与返回值一一对应
     */
    suspend fun <T> upsertRows(
        token: String,
        table: String,
        conflict: String,
        payloads: List<JsonObject>,
        serializer: KSerializer<T>,
    ): Result<List<T>> = withRetry {
        if (payloads.isEmpty()) return@withRetry Result.success(emptyList())
        runCatching {
            val body = payloads.joinToString(prefix = "[", postfix = "]")
            val req = Request.Builder()
                .url("$url/rest/v1/$table?on_conflict=$conflict")
                .header("apikey", anonKey)
                .header("Authorization", "Bearer $token")
                .header("Prefer", "resolution=merge-duplicates,return=representation")
                .post(body.toRequestBody(JSON_MEDIA))
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw SyncException(parseError(text), resp.code)
                json.decodeFromString(ListSerializer(serializer), text)
            }
        }
    }

    /** 读取当前用户的资料（昵称） */
    suspend fun fetchProfile(token: String): Result<RemoteProfile?> =
        fetchTable(token, "user_profiles", RemoteProfile.serializer())
            .map { it.firstOrNull() }

    /** 写入当前用户的资料（昵称 + 选中的作息表） */
    suspend fun upsertProfile(
        token: String,
        userId: String,
        nickname: String?,
        periodScheduleId: String? = null,
    ): Result<RemoteProfile> = upsertRow(
        token = token,
        table = "user_profiles",
        conflict = "user_id",
        payload = buildJsonObject {
            put("user_id", userId)
            put("nickname", nickname)
            // null 不下发：否则"本机还没选作息表"会把云端已记的值擦掉
            if (periodScheduleId != null) put("period_schedule_id", periodScheduleId)
        },
        serializer = RemoteProfile.serializer(),
    )

    /**
     * 取当前 token 对应的用户。
     *
     * 冷启动时用它验证本地令牌还有效 —— 比旧后端那套 /auth/me 轻，
     * 而且 Supabase 自己就能答，不用绕回自建服务。
     *
     * 返回 null = token 已失效（过期或被吊销），调用方应清理会话。
     */
    suspend fun currentUser(token: String): Result<AuthUser?> = withRetry {
        runCatching {
            val req = Request.Builder()
                .url("$url/auth/v1/user")
                .header("apikey", anonKey)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.code == 401) return@use null
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw SyncException(parseError(text), resp.code)
                json.decodeFromString<AuthUser>(text)
            }
        }
    }

    /** 退出登录（让服务端的 refresh token 作废）。失败不影响本地登出。 */
    suspend fun signOut(accessToken: String) {
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$url/auth/v1/logout")
                    .header("apikey", anonKey)
                    .header("Authorization", "Bearer $accessToken")
                    .post("".toRequestBody(JSON_MEDIA))
                    .build()
                http.newCall(req).execute().close()
            }
        }
    }

    // ---------------------------------------------------------------- 工具

    // 用 kotlinx.serialization 的 buildJsonObject 构造请求体。
    // 不手拼 JSON：手写在转义上极易出错（实际踩过：'":' 被写成字符字面量
    // 直接编译不过），交给序列化库最稳。
    private fun buildJson(vararg pairs: Pair<String, String>): String =
        kotlinx.serialization.json.buildJsonObject {
            pairs.forEach { (k, v) -> put(k, v) }
        }.toString()

    private fun parseError(text: String): String = runCatching {
        val obj = json.parseToJsonElement(text)
        obj.jsonObjectOrNull("error_description")
            ?: obj.jsonObjectOrNull("msg")
            ?: obj.jsonObjectOrNull("message")
            ?: "服务器返回错误"
    }.getOrDefault("网络异常（${text.take(80)}）")

    private fun kotlinx.serialization.json.JsonElement.jsonObjectOrNull(key: String): String? =
        (this as? kotlinx.serialization.json.JsonObject)?.get(key)
            ?.let { it as? kotlinx.serialization.json.JsonPrimitive }?.content

    companion object {
        private const val TAG = "SupabaseSync"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}

// ---------------------------------------------------------------- 数据模型

/**
 * 云端的课表条目。字段名与 supabase-schema.sql 一一对应，
 * `@SerialName` 让 kotlinx 输出 snake_case，直接对上 PostgREST。
 */
@Serializable
data class RemoteEntry(
    @SerialName("entry_id") val entryId: String,
    @SerialName("user_id") val userId: String,
    @SerialName("term_id") val termId: String,
    @SerialName("course_code") val courseCode: String? = null,
    @SerialName("course_name") val courseName: String,
    @SerialName("teaching_class_code") val teachingClassCode: String? = null,
    @SerialName("teacher_name") val teacherName: String? = null,
    @SerialName("day_of_week") val dayOfWeek: Int,
    @SerialName("period_start") val periodStart: Int,
    @SerialName("period_end") val periodEnd: Int,
    @SerialName("start_time") val startTime: String? = null,
    @SerialName("end_time") val endTime: String? = null,
    @SerialName("week_pattern") val weekPattern: String,
    @SerialName("week_numbers") val weekNumbers: String? = null,
    @SerialName("classroom_raw") val classroomRaw: String? = null,
    @SerialName("note") val note: String? = null,
    @SerialName("color") val color: String? = null,
    @SerialName("source") val source: String,
    @SerialName("server_version") val serverVersion: Long = 1,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

/** Supabase Auth 的登录响应 */
@Serializable
data class AuthSession(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: Long = 3600,
    @SerialName("token_type") val tokenType: String = "bearer",
    val user: AuthUser? = null,
)

@Serializable
data class AuthUser(
    val id: String,
    val email: String? = null,
)

class AuthException(message: String, val httpCode: Int) : IOException(message)
class SyncException(message: String, val httpCode: Int) : IOException(message)

// ---------------------------------------------------------------- 扩展表 DTO
//
// 字段名与 supabase-schema-extended.sql 一一对应。
// 复合主键的表（terms / period_schedules / timetable_overrides / todos）
// 都带 user_id —— upsert 时冲突目标要写 `user_id,xxx_id`。

@Serializable
data class RemoteTerm(
    @SerialName("user_id") val userId: String,
    @SerialName("term_id") val termId: String,
    val name: String,
    /** 开学日 ISO yyyy-MM-dd */
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("is_current") val isCurrent: Boolean = false,
    @SerialName("sort_key") val sortKey: Long = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

@Serializable
data class RemoteSchedule(
    @SerialName("user_id") val userId: String,
    @SerialName("schedule_id") val scheduleId: String,
    val name: String,
    /** 节次时间，格式 `1|8:25|9:05;2|9:10|9:50` */
    @SerialName("periods_raw") val periodsRaw: String,
    @SerialName("author_name") val authorName: String? = null,
    val source: String = "LOCAL",
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

@Serializable
data class RemoteOverride(
    @SerialName("user_id") val userId: String,
    @SerialName("override_id") val overrideId: String,
    @SerialName("entry_id") val entryId: String,
    val date: String,
    val cancelled: Boolean = false,
    @SerialName("day_of_week") val dayOfWeek: Int? = null,
    @SerialName("period_start") val periodStart: Int? = null,
    @SerialName("period_end") val periodEnd: Int? = null,
    @SerialName("classroom_raw") val classroomRaw: String? = null,
    val note: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

@Serializable
data class RemoteTodo(
    @SerialName("user_id") val userId: String,
    @SerialName("todo_id") val todoId: String,
    val title: String,
    val detail: String? = null,
    @SerialName("due_date") val dueDate: String? = null,
    @SerialName("due_time") val dueTime: String? = null,
    val priority: Int = 0,
    val done: Boolean = false,
    @SerialName("done_at") val doneAt: Long? = null,
    @SerialName("course_name") val courseName: String? = null,
    @SerialName("remind_minutes") val remindMinutes: Int? = null,
    @SerialName("term_id") val termId: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

@Serializable
data class RemoteProfile(
    @SerialName("user_id") val userId: String,
    val nickname: String? = null,
    /**
     * 当前选中的作息表 id。内置方案（之江学院/通用…）每台设备都有，
     * 自建方案要靠 period_schedules 表同步，这里同步"选了哪个"。
     */
    @SerialName("period_schedule_id") val periodScheduleId: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

// ---------------------------------------------------------------- 刷题模块 DTO
//
// 字段名与 docs/supabase-quiz.sql 中的 quiz_* 表一一对应。
// 个人数据表主键均为 (user_id, xxx_id)，RLS 走 user_id = auth.uid()；
// quiz_shares 另有一条只读策略，允许按 share_code 读取未撤销的分享。

@Serializable
data class RemoteQuizBank(
    @SerialName("user_id") val userId: String,
    @SerialName("bank_id") val bankId: String,
    val name: String,
    val description: String? = null,
    val visibility: String = "PRIVATE",
    @SerialName("source_share_id") val sourceShareId: String? = null,
    @SerialName("source_author_id") val sourceAuthorId: String? = null,
    /** 绑定课程（v14 新增，旧后端忽略未知字段） */
    @SerialName("bound_course_name") val boundCourseName: String? = null,
    /** 自动生成题库的来源标识（v14 新增） */
    @SerialName("source_key") val sourceKey: String? = null,
    /** 自动生成题库的来源详情页地址（v14 新增） */
    @SerialName("source_url") val sourceUrl: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

@Serializable
data class RemoteQuizQuestion(
    @SerialName("user_id") val userId: String,
    @SerialName("question_id") val questionId: String,
    @SerialName("bank_id") val bankId: String,
    val type: String,
    val stem: String,
    @SerialName("options_json") val optionsJson: String? = null,
    @SerialName("answer_json") val answerJson: String,
    val analysis: String? = null,
    @SerialName("tags_json") val tagsJson: String? = null,
    @SerialName("images_json") val imagesJson: String? = null,
    @SerialName("answer_images_json") val answerImagesJson: String? = null,
    val difficulty: Int = 2,
    val source: String = "MANUAL",
    @SerialName("source_hash") val sourceHash: String? = null,
    /** 自动生成题目的稳定来源标识（v14 新增） */
    @SerialName("source_key") val sourceKey: String? = null,
    @SerialName("created_at") val createdAt: Long = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

@Serializable
data class RemoteQuizSession(
    @SerialName("user_id") val userId: String,
    @SerialName("session_id") val sessionId: String,
    @SerialName("bank_id") val bankId: String,
    val mode: String,
    @SerialName("started_at") val startedAt: Long,
    @SerialName("finished_at") val finishedAt: Long? = null,
    @SerialName("total_count") val totalCount: Int = 0,
    @SerialName("correct_count") val correctCount: Int = 0,
    @SerialName("wrong_count") val wrongCount: Int = 0,
    @SerialName("skipped_count") val skippedCount: Int = 0,
    @SerialName("duration_ms") val durationMs: Long = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

@Serializable
data class RemoteQuizAnswer(
    @SerialName("user_id") val userId: String,
    @SerialName("answer_id") val answerId: String,
    @SerialName("session_id") val sessionId: String,
    @SerialName("question_id") val questionId: String,
    @SerialName("question_snapshot_json") val questionSnapshotJson: String,
    @SerialName("user_answer_json") val userAnswerJson: String,
    @SerialName("correct_answer_json") val correctAnswerJson: String,
    val result: String,
    @SerialName("self_rating") val selfRating: String? = null,
    @SerialName("asked_at") val askedAt: Long = 0,
    @SerialName("answered_at") val answeredAt: Long = 0,
    @SerialName("duration_ms") val durationMs: Long = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

@Serializable
data class RemoteQuizWrongItem(
    @SerialName("user_id") val userId: String,
    @SerialName("wrong_id") val wrongId: String,
    @SerialName("question_id") val questionId: String,
    @SerialName("bank_id") val bankId: String,
    @SerialName("last_answer_id") val lastAnswerId: String? = null,
    @SerialName("wrong_count") val wrongCount: Int = 0,
    @SerialName("correct_streak") val correctStreak: Int = 0,
    val mastered: Boolean = false,
    @SerialName("mastered_at") val masteredAt: Long? = null,
    @SerialName("next_review_at") val nextReviewAt: Long? = null,
    @SerialName("updated_at_ms") val updatedAtMs: Long = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

@Serializable
data class RemoteQuizFavorite(
    @SerialName("user_id") val userId: String,
    @SerialName("favorite_id") val favoriteId: String,
    @SerialName("question_id") val questionId: String,
    @SerialName("created_at") val createdAt: Long = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

@Serializable
data class RemoteQuizShare(
    @SerialName("user_id") val userId: String,
    @SerialName("share_id") val shareId: String,
    @SerialName("bank_id") val bankId: String,
    @SerialName("share_code") val shareCode: String,
    val visibility: String = "PUBLIC",
    @SerialName("expires_at") val expiresAt: Long? = null,
    /** 云端是 timestamptz（ISO-8601 字符串），客户端解析为 epoch ms */
    @SerialName("revoked_at") val revokedAt: String? = null,
    @SerialName("created_at") val createdAt: Long = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)
