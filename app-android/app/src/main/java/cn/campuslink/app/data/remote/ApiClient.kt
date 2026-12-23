package cn.campuslink.app.data.remote

import cn.campuslink.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 业务错误：携带服务端错误码，供 UI 做文案映射 */
class ApiException(
    val code: String,
    override val message: String,
    val httpStatus: Int,
) : Exception(message)

/**
 * 极简 API 客户端。
 *
 * 选 OkHttp + kotlinx.serialization 而非 Retrofit：依赖更少、启动更快，
 * 本项目接口数量可控。序列化器显式传入，避免 inline reified 的编译陷阱。
 *
 * 安全提示：**这里不做任何权限判断**。客户端只是把服务端的拒绝
 * 翻译成用户可理解的提示（docs/01 红线 5：客户端 UI 不是安全边界）。
 */
class ApiClient(
    private val baseUrl: String = BuildConfig.API_BASE_URL,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    /** 访问令牌。null 表示未登录。 */
    @Volatile
    var accessToken: String? = null

    /** 设备标识，用于服务端设备级限流与撤销 */
    @Volatile
    var deviceId: String? = null

    /**
     * 本地模式（用户显式选择离线）。
     *
     * 打开后**所有请求直接短路**，一个字节都不发出去。
     *
     * 为什么要在传输层拦而不是在业务层判：业务层有几十个调用点，
     * 靠"记得判断"迟早会漏；而漏掉一个就意味着"用户明明选了离线，
     * App 还在偷偷联网"。课表是离线优先的功能，这条必须由架构保证。
     */
    @Volatile
    var localOnly: Boolean = false

    /**
     * 网络可达性回调。
     *
     * 每次请求结束后上报一次：拿到任何 HTTP 响应（哪怕是 4xx）都说明网络通；
     * 只有 IO 异常才算不可达。
     *
     * 为什么不用 `ConnectivityManager`：它只知道"有没有连着 WiFi/蜂窝"，
     * 不知道"我们的服务端能不能到达"。校园网里这两种情况经常不一致，
     * 用系统状态会给出"网络正常"的假象。
     */
    @Volatile
    var onNetworkReachable: ((Boolean) -> Unit)? = null

    /**
     * 站点根地址（去掉 REST 前缀），供 WebSocket 连接使用。
     * Socket.IO 的命名空间 `/ws` 挂在根上，不在 `/api/v1` 下。
     */
    val rootUrl: String get() = baseUrl.removeSuffix("/api/v1").removeSuffix("/")

    suspend fun <T> get(
        path: String,
        deserializer: KSerializer<T>,
    ): T = call("GET", path, null, null, deserializer)

    /**
     * 允许 `data` 为 null 的 GET。
     *
     * 有些接口"没有数据"是正常结果而不是错误。用要求 data 非空的 `get`
     * 会把这种情况报成"响应缺少数据"，然后 UI 就会显示一个不存在的错误。
     */
    suspend fun <T> getOrNull(
        path: String,
        deserializer: KSerializer<T>,
    ): T? {
        val text = execute("GET", path, null, null)
        if (text.isBlank()) return null
        val envelope = try {
            json.decodeFromString(ApiEnvelope.serializer(deserializer), text)
        } catch (e: Exception) {
            throw ApiException("RES_PARSE_ERROR", e.message ?: "响应解析失败", 200)
        }
        return envelope.data
    }

    suspend fun <B, T> post(
        path: String,
        serializer: KSerializer<B>,
        body: B,
        deserializer: KSerializer<T>,
    ): T = call("POST", path, serializer, body, deserializer)

    /** 无请求体的 POST（如触发扫描、确认告知） */
    suspend fun <T> postEmpty(
        path: String,
        deserializer: KSerializer<T>,
    ): T = call("POST", path, null, null, deserializer)

    /**
     * 服务端返回 void 的写操作（编辑/删除等）。
     *
     * 统一响应体在 `data` 为空时不会序列化该字段，所以不能复用
     * 要求 data 非空的 `call` —— 否则这些接口会全部报"响应缺少数据"。
     */
    suspend fun <B> patchVoid(
        path: String,
        serializer: KSerializer<B>,
        body: B,
    ) = callVoid("PATCH", path, serializer, body)

    suspend fun deleteVoid(path: String) = callVoid("DELETE", path, null, null)

    suspend fun postVoid(path: String) = callVoid("POST", path, null, null)

    suspend fun <B, T> patch(
        path: String,
        serializer: KSerializer<B>,
        body: B,
        deserializer: KSerializer<T>,
    ): T = call("PATCH", path, serializer, body, deserializer)

    suspend fun <T> delete(
        path: String,
        deserializer: KSerializer<T>,
    ): T = call("DELETE", path, null, null, deserializer)

    /**
     * 上传单个文件（multipart/form-data）。
     *
     * 注意：**解析与校验全部在服务端**（docs/04 §1）。
     * 客户端只负责把原始字节送上去、把服务端返回的预览渲染出来，
     * 不在本地做任何"看起来对不对"的判断 —— 两端各写一套必然漂移。
     */
    suspend fun <T> uploadFile(
        path: String,
        fieldName: String,
        filename: String,
        bytes: ByteArray,
        deserializer: KSerializer<T>,
        /** 与文件同行的普通表单字段（如证件提交要带学号） */
        extraFields: Map<String, String> = emptyMap(),
    ): T = withContext(Dispatchers.IO) {
        requireOnline()
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
        for ((k, v) in extraFields) multipart.addFormDataPart(k, v)
        val body = multipart
            .addFormDataPart(
                fieldName,
                filename,
                bytes.toRequestBody("application/octet-stream".toMediaType()),
            )
            .build()

        val builder = Request.Builder().url(baseUrl + path).post(body)
        accessToken?.let { builder.header("Authorization", "Bearer $it") }
        deviceId?.let { builder.header("X-Device-Id", it) }

        val response = try {
            http.newCall(builder.build()).execute()
        } catch (e: IOException) {
            onNetworkReachable?.invoke(false)
            throw ApiException("NET_UNREACHABLE", e.message ?: "网络不可用", 0)
        }
        onNetworkReachable?.invoke(true)

        response.use { res ->
            val text = res.body?.string().orEmpty()
            if (text.isBlank()) {
                throw ApiException("EMPTY_BODY", "服务端返回空响应", res.code)
            }
            val envelope = try {
                json.decodeFromString(ApiEnvelope.serializer(deserializer), text)
            } catch (e: Exception) {
                throw ApiException("RES_PARSE_ERROR", e.message ?: "响应解析失败", res.code)
            }
            if (!res.isSuccessful || envelope.ok != true) {
                val err = envelope.error
                throw ApiException(
                    err?.code ?: "INTERNAL_ERROR",
                    err?.message ?: "请求失败",
                    res.code,
                )
            }
            envelope.data ?: throw ApiException("EMPTY_DATA", "响应缺少数据", res.code)
        }
    }

    /** 本地模式下不发任何请求 */
    private fun requireOnline() {
        if (localOnly) {
            throw ApiException("OFFLINE_MODE", "当前处于本地模式，未联网", 0)
        }
    }

    private suspend fun <B, T> call(
        method: String,
        path: String,
        serializer: KSerializer<B>?,
        body: B?,
        deserializer: KSerializer<T>,
    ): T {
        val text = execute(method, path, serializer, body)
        if (text.isBlank()) {
            throw ApiException("EMPTY_DATA", "响应缺少数据", 200)
        }
        val envelope = try {
            json.decodeFromString(ApiEnvelope.serializer(deserializer), text)
        } catch (e: Exception) {
            throw ApiException("RES_PARSE_ERROR", e.message ?: "响应解析失败", 200)
        }
        return envelope.data ?: throw ApiException("EMPTY_DATA", "响应缺少数据", 200)
    }

    /** 不关心返回体的写操作 */
    private suspend fun <B> callVoid(
        method: String,
        path: String,
        serializer: KSerializer<B>?,
        body: B?,
    ) {
        execute(method, path, serializer, body)
    }

    /**
     * 执行请求并校验统一响应体，返回原始响应文本。
     *
     * 用 `ApiEnvelope<JsonElement>` 校验而不是业务类型：这样"请求是否成功"
     * 与"如何解析 data"解耦，void 接口与返回对象的接口能共用同一条路径。
     */
    private suspend fun <B> execute(
        method: String,
        path: String,
        serializer: KSerializer<B>?,
        body: B?,
    ): String = withContext(Dispatchers.IO) {
        requireOnline()
        val builder = Request.Builder().url(baseUrl + path)
        accessToken?.let { builder.header("Authorization", "Bearer $it") }
        deviceId?.let { builder.header("X-Device-Id", it) }

        val payload: String? = if (serializer != null && body != null) {
            json.encodeToString(serializer, body)
        } else {
            null
        }

        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            "POST" -> builder.post((payload ?: "").toRequestBody(jsonMedia))
            "PATCH" -> builder.patch((payload ?: "").toRequestBody(jsonMedia))
            else -> throw IllegalArgumentException("unsupported method $method")
        }

        val response = try {
            http.newCall(builder.build()).execute()
        } catch (e: IOException) {
            onNetworkReachable?.invoke(false)
            throw ApiException("NET_UNREACHABLE", e.message ?: "网络不可用", 0)
        }
        onNetworkReachable?.invoke(true)

        response.use { res ->
            val text = res.body?.string().orEmpty()
            if (text.isBlank()) {
                // 空体：成功即视为 void 写操作完成，失败才报错
                if (!res.isSuccessful) {
                    throw ApiException("EMPTY_BODY", "服务端返回空响应", res.code)
                }
                return@use ""
            }
            val envelope = try {
                json.decodeFromString(ENVELOPE_READER, text)
            } catch (e: Exception) {
                throw ApiException("RES_PARSE_ERROR", e.message ?: "响应解析失败", res.code)
            }
            if (!res.isSuccessful || envelope.ok != true) {
                val err = envelope.error
                throw ApiException(
                    err?.code ?: "INTERNAL_ERROR",
                    err?.message ?: "请求失败",
                    res.code,
                )
            }
            text
        }
    }

    /** 未包装的原始调用（健康检查等无 envelope 的场景预留） */
    suspend fun getRawJson(path: String): JsonElement = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(baseUrl + path).get().build()
        http.newCall(req).execute().use { res ->
            val text = res.body?.string().orEmpty()
            json.parseToJsonElement(text)
        }
    }

    private companion object {
        /** 只关心 ok/error 的宽松读取器，与业务 data 类型解耦 */
        val ENVELOPE_READER = ApiEnvelope.serializer(JsonElement.serializer())
    }
}
