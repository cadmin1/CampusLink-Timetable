package cn.campuslink.app.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

/**
 * DataStore 文件。
 *
 * ## 为什么带 replaceFileCorruptionHandler
 *
 * 没有它时，只要偏好文件有一个字节对不上（写到一半被杀、系统清理、
 * 或者用户手动改过），**每次启动都会抛 CorruptionException 然后进程直接
 * 退出** —— 用户连界面都看不到，只能卸载重装。而这里面存的全是
 * 可重建的东西：令牌、手机号、几个开关。丢了重新登录一次就回来了，
 * 远远好过"App 打不开"。
 *
 * 所以损坏时直接换一份空的，让 App 能正常启动。
 */
private val Context.dataStore by preferencesDataStore(
    name = "campuslink_session",
    corruptionHandler = ReplaceFileCorruptionHandler {
        android.util.Log.w("SessionStore", "偏好文件损坏，已重置为空白", it)
        emptyPreferences()
    },
)

/**
 * 会话与本地偏好。
 *
 * 客户端只缓存令牌与纯展示用偏好，不做任何权限判定 ——
 * 权限一律由服务端在请求时实时判定。本地多存一份判定结果，
 * 只会制造"显示的状态和实际不符"的不一致。
 */
class SessionStore(private val context: Context) {

    companion object {
        /**
         * 默认提前 15 分钟。
         *
         * 不是 5 分钟：从宿舍走到教学楼往往就要十分钟，5 分钟时才提醒
         * 等于"你已经迟到了"。也不是 30 分钟：那会儿人还在做别的事，
         * 提醒会被划掉。
         */
        const val DEFAULT_REMINDER_MINUTES = 15
    }

    private object Keys {
        val ACCESS_TOKEN = stringPreferencesKey("access_token")
        val REFRESH_TOKEN = stringPreferencesKey("refresh_token")
        val DEVICE_ID = stringPreferencesKey("device_id")
        val USER_ID = stringPreferencesKey("user_id")
        val NICKNAME = stringPreferencesKey("nickname")
        /** 用户显式选择的离线模式 —— 优先于网络状态（docs/01 §G） */
        val OFFLINE_MANUAL = booleanPreferencesKey("offline_manual")
        val CURRENT_TERM = stringPreferencesKey("current_term")
        /** 首次发言前的告知是否已在本地展示过（真正的判定在服务端） */
        val DISCLOSURE_SEEN = booleanPreferencesKey("disclosure_seen")

        /**
         * 最近一次成功拿到的 `userState`。
         *
         * 只用于**离线时**把界面显示成"上次已知的状态"，不作为任何权限依据 ——
         * 服务端每次都实时派生，客户端的缓存值改不动任何东西。
         * 没有它的话，断网启动会把人显示成"未登录"，用户会以为账号掉了。
         */
        val CACHED_USER_STATE = stringPreferencesKey("cached_user_state")

        /**
         * 是否已经引导过用户设置开学日。
         *
         * 只提示一次：反复弹会让用户觉得在被打扰。用户跳过之后，
         * 周次条上仍留着「设置开学日」入口，随时能补。
         */
        val START_DATE_PROMPTED = booleanPreferencesKey("start_date_prompted")

        /**
         * 上课前是否把手机调成振动。
         *
         * 参考 WakeUp 课程表：响铃的手机在课堂上很尴尬，而"记得手动静音"
         * 这件事本身就会忘。**下课不自动恢复** —— 下课时间未必准，
         * 自动恢复会打断还在讲课的老师，所以由通知提示用户自己恢复。
         */
        val MUTE_ON_CLASS = booleanPreferencesKey("mute_on_class")

        /** 选用的作息时间表 id（见 PeriodSchedules）。空 = 不显示时间 */
        val PERIOD_SCHEDULE = stringPreferencesKey("period_schedule")

        /**
         * 是否已经索要过通知权限。
         *
         * 只问一次：每次启动都弹，用户会烦而且多半点拒绝。
         * 拒绝之后入口留在「我的 → 上课提醒」，
         * 那里的自检区会告诉他到底是哪一步不对。
         */
        val NOTIFY_PERMISSION_ASKED = booleanPreferencesKey("notify_permission_asked")

        val REMINDER_ENABLED = booleanPreferencesKey("reminder_enabled")
        /** 提前多少分钟提醒 */
        val REMINDER_MINUTES = intPreferencesKey("reminder_minutes")

        /**
         * 学习通登录后的 cookie 串（整包，不是单个 `_uid`）。
         *
         * 为什么存整包：学习通的鉴权 cookie 实际有 UID/_uid/_d/uf/vc3/LV 多个，
         * 且没有任何官方文档说清哪些是必需的。只挑 `_uid` 存，一旦哪天
         * 学习通换了判定依据，抓取会突然全部失败而看不出原因；整包重放最稳。
         *
         * 明文存放：它与本机登录态同级，位于应用私有目录（非 root 不可读）。
         * 加密要多引一个 security-crypto 依赖，对这个场景收益不足。
         * **代价是日志里绝不能打印它的值**。
         */
        val CHAOXING_COOKIE = stringPreferencesKey("chaoxing_cookie")

        /** 学习通登录的手机号。只用于界面回显"当前登录的是哪个账号"，不存密码 */
        val CHAOXING_PHONE = stringPreferencesKey("chaoxing_phone")

        /** 刷题中途退出后的练习快照（JSON），用于兼容旧版单条记录 */
        val QUIZ_PRACTICE = stringPreferencesKey("quiz_practice")
        /** 所有题库的练习快照（JSON map：owner::bankId -> snapshot JSON） */
        val QUIZ_PRACTICES = stringPreferencesKey("quiz_practices")
    }

    val accessToken: Flow<String?> = context.dataStore.data.map { it[Keys.ACCESS_TOKEN] }
    val refreshToken: Flow<String?> = context.dataStore.data.map { it[Keys.REFRESH_TOKEN] }
    val deviceId: Flow<String?> = context.dataStore.data.map { it[Keys.DEVICE_ID] }
    val userId: Flow<String?> = context.dataStore.data.map { it[Keys.USER_ID] }
    /**
     * 账号展示名（`@` 前的用户名）。**只写不读** —— 界面显示走
     * UiState.account 派生，这个槽位只是登录时留的一份本地记录。
     */
    val nickname: Flow<String?> = context.dataStore.data.map { it[Keys.NICKNAME] }
    val offlineManual: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.OFFLINE_MANUAL] ?: false }
    val currentTerm: Flow<String?> = context.dataStore.data.map { it[Keys.CURRENT_TERM] }
    val disclosureSeen: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.DISCLOSURE_SEEN] ?: false }
    val cachedUserState: Flow<String?> =
        context.dataStore.data.map { it[Keys.CACHED_USER_STATE] }

    suspend fun saveSession(
        accessToken: String,
        refreshToken: String,
        userId: String,
        deviceId: String,
        nickname: String,
    ) {
        context.dataStore.edit {
            it[Keys.ACCESS_TOKEN] = accessToken
            it[Keys.REFRESH_TOKEN] = refreshToken
            it[Keys.USER_ID] = userId
            it[Keys.DEVICE_ID] = deviceId
            it[Keys.NICKNAME] = nickname
        }
    }

    /** 缓存最近一次已知的 userState，供离线启动时展示 */
    suspend fun cacheUserState(userState: String) {
        context.dataStore.edit { it[Keys.CACHED_USER_STATE] = userState }
    }

    /**
     * 最近一次登录写的展示名（用户名，不带邮箱域名）。
     *
     * 冷启动时先用它点亮界面 —— 网络校验（可能几秒，也可能失败）
     * 返回前不该出现"已登录但没名字"的空档。
     */
    suspend fun currentDisplayName(): String? = nickname.first()

    suspend fun currentCachedUserState(): String? = cachedUserState.first()

    suspend fun clearSession() {
        context.dataStore.edit {
            it.remove(Keys.ACCESS_TOKEN)
            it.remove(Keys.REFRESH_TOKEN)
            it.remove(Keys.USER_ID)
            it.remove(Keys.NICKNAME)
            // 缓存的 userState 也要清 —— 否则登出后离线启动会显示成"已登录"
            it.remove(Keys.CACHED_USER_STATE)
        }
    }

    /** 手动切换离线模式。**用户显式选择优先于网络恢复。** */
    suspend fun setOfflineManual(offline: Boolean) {
        context.dataStore.edit { it[Keys.OFFLINE_MANUAL] = offline }
    }

    suspend fun setCurrentTerm(termId: String) {
        context.dataStore.edit { it[Keys.CURRENT_TERM] = termId }
    }

    // ------------------------------------------------------------------
    // 学习通
    // ------------------------------------------------------------------

    /**
     * 拿当前的 cookie 串。**不要把它写进任何日志或错误信息。**
     */
    suspend fun chaoxingCookie(): String? = chaoxingCookieFlow.first()

    val chaoxingCookieFlow: Flow<String?> =
        context.dataStore.data.map { it[Keys.CHAOXING_COOKIE] }

    val chaoxingPhoneFlow: Flow<String?> =
        context.dataStore.data.map { it[Keys.CHAOXING_PHONE] }

    suspend fun saveChaoxingSession(cookie: String, phone: String?) {
        context.dataStore.edit {
            it[Keys.CHAOXING_COOKIE] = cookie
            if (phone != null) it[Keys.CHAOXING_PHONE] = phone
        }
    }

    /** 登出学习通。只清 cookie，不动课表 —— 课表是本机数据，与学习通账号无关 */
    suspend fun clearChaoxingSession() {
        context.dataStore.edit {
            it.remove(Keys.CHAOXING_COOKIE)
            it.remove(Keys.CHAOXING_PHONE)
        }
    }

    suspend fun startDatePrompted(): Boolean = startDatePromptedFlow.first()

    val startDatePromptedFlow: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.START_DATE_PROMPTED] ?: false }

    val periodScheduleId: Flow<String?> =
        context.dataStore.data.map { it[Keys.PERIOD_SCHEDULE] }

    suspend fun setPeriodScheduleId(id: String?) {
        context.dataStore.edit {
            if (id.isNullOrBlank()) it.remove(Keys.PERIOD_SCHEDULE)
            else it[Keys.PERIOD_SCHEDULE] = id
        }
    }

    /**
     * 上课提醒开关。**默认关闭**。
     *
     * 不默认打开的理由：提醒要占用系统闹钟、要通知权限，
     * 而且"该不该被 App 打扰"这件事应该由用户自己决定。
     * 打开开关时界面会同时请求通知权限，用户在那一步就知道自己要付出什么。
     */
    val reminderEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.REMINDER_ENABLED] ?: false }

    val reminderMinutes: Flow<Int> =
        context.dataStore.data.map { it[Keys.REMINDER_MINUTES] ?: DEFAULT_REMINDER_MINUTES }

    suspend fun currentReminderEnabled(): Boolean = reminderEnabled.first()

    suspend fun currentReminderMinutes(): Int = reminderMinutes.first()

    /** 上课前自动静音。默认关：改系统音量是有副作用的操作，得用户自己开 */
    val muteOnClass: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.MUTE_ON_CLASS] ?: false }

    suspend fun currentMuteOnClass(): Boolean = muteOnClass.first()

    suspend fun setMuteOnClass(enabled: Boolean) {
        context.dataStore.edit { it[Keys.MUTE_ON_CLASS] = enabled }
    }

    suspend fun setReminderEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.REMINDER_ENABLED] = enabled }
    }

    suspend fun setReminderMinutes(minutes: Int) {
        context.dataStore.edit { it[Keys.REMINDER_MINUTES] = minutes }
    }

    val notifyPermissionAsked: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.NOTIFY_PERMISSION_ASKED] ?: false }

    suspend fun markNotifyPermissionAsked() {
        context.dataStore.edit { it[Keys.NOTIFY_PERMISSION_ASKED] = true }
    }

    suspend fun markStartDatePrompted() {
        context.dataStore.edit { it[Keys.START_DATE_PROMPTED] = true }
    }

    suspend fun markDisclosureSeen() {
        context.dataStore.edit { it[Keys.DISCLOSURE_SEEN] = true }
    }

    suspend fun currentDeviceId(): String? = deviceId.first()
    suspend fun currentAccessToken(): String? = accessToken.first()

    /** 刷新令牌。access token 过期时用它换新会话 */
    suspend fun currentRefreshToken(): String? = refreshToken.first()

    /** 当前登录用户 ID（Supabase 的 auth.users.id，用于 RLS 的 user_id 列） */
    suspend fun currentUserId(): String? = context.dataStore.data
        .map { it[Keys.USER_ID] }
        .first()

    /**
     * 刷题数据的账号所有者：
     * 登录后为 Supabase user id；未登录为 [QuizBank.LOCAL_OWNER]。
     *
     * 同一设备切换账号时，题库/错题/记录按这个值隔离，互不可见。
     */
    val quizOwnerFlow: Flow<String> = context.dataStore.data
        .map { prefs ->
            prefs[Keys.USER_ID]?.takeIf { it.isNotBlank() && prefs[Keys.ACCESS_TOKEN] != null }
                ?: cn.campuslink.app.data.local.QuizBank.LOCAL_OWNER
        }

    private fun practiceKey(owner: String, bankId: String, mode: String): String = "$owner::$bankId::$mode"

    suspend fun quizPractice(): String? = context.dataStore.data.map { it[Keys.QUIZ_PRACTICE] }.first()

    suspend fun quizPracticeMap(): Map<String, String> = context.dataStore.data
        .map { prefs ->
            val raw = prefs[Keys.QUIZ_PRACTICES].orEmpty()
            if (raw.isBlank()) {
                emptyMap()
            } else {
                runCatching {
                    val obj = JSONObject(raw)
                    obj.keys().asSequence().associateWith { key -> obj.optString(key) }
                }.getOrDefault(emptyMap())
            }
        }
        .first()

    suspend fun quizPracticeFor(owner: String, bankId: String, mode: String): String? =
        quizPracticeMap()[practiceKey(owner, bankId, mode)]

    suspend fun saveQuizPracticeFor(owner: String, bankId: String, mode: String, json: String) {
        context.dataStore.edit { prefs ->
            val raw = prefs[Keys.QUIZ_PRACTICES].orEmpty()
            val obj = if (raw.isBlank()) JSONObject() else runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
            obj.put(practiceKey(owner, bankId, mode), json)
            prefs[Keys.QUIZ_PRACTICES] = obj.toString()
        }
    }

    suspend fun clearQuizPracticeFor(owner: String, bankId: String, mode: String) {
        context.dataStore.edit { prefs ->
            val raw = prefs[Keys.QUIZ_PRACTICES].orEmpty()
            val obj = if (raw.isBlank()) JSONObject() else runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
            obj.remove(practiceKey(owner, bankId, mode))
            if (obj.length() == 0) prefs.remove(Keys.QUIZ_PRACTICES)
            else prefs[Keys.QUIZ_PRACTICES] = obj.toString()
        }
    }

    suspend fun clearQuizPracticeBank(owner: String, bankId: String) {
        val prefix = "$owner::$bankId::"
        context.dataStore.edit { prefs ->
            val raw = prefs[Keys.QUIZ_PRACTICES].orEmpty()
            val obj = if (raw.isBlank()) JSONObject() else runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
            obj.keys().asSequence().filter { it.startsWith(prefix) }.toList().forEach { obj.remove(it) }
            if (obj.length() == 0) prefs.remove(Keys.QUIZ_PRACTICES)
            else prefs[Keys.QUIZ_PRACTICES] = obj.toString()
        }
    }

    suspend fun clearQuizPracticeLegacy() {
        context.dataStore.edit { it.remove(Keys.QUIZ_PRACTICE) }
    }

    suspend fun clearQuizPractice() {
        context.dataStore.edit {
            it.remove(Keys.QUIZ_PRACTICE)
            it.remove(Keys.QUIZ_PRACTICES)
        }
    }

}
