package cn.campuslink.app.data

import androidx.room.withTransaction
import cn.campuslink.app.data.local.LocalEntry
import cn.campuslink.app.data.local.LocalTombstone
import cn.campuslink.app.data.local.CampusLinkDatabase
import cn.campuslink.app.data.local.LocalOverride
import cn.campuslink.app.data.local.LocalSchedule
import cn.campuslink.app.data.local.LocalTodo
import cn.campuslink.app.data.local.LocalTerm
import cn.campuslink.app.data.timetable.ConflictHit
import cn.campuslink.app.data.timetable.CourseConflict
import cn.campuslink.app.data.timetable.PeriodSchedule
import cn.campuslink.app.data.timetable.PeriodSchedules
import cn.campuslink.app.data.timetable.PeriodTime
import cn.campuslink.app.data.timetable.ScheduleCodec
import cn.campuslink.app.data.remote.ApiClient
import cn.campuslink.app.data.remote.AuthUser
import cn.campuslink.app.data.remote.ApiException
import cn.campuslink.app.data.remote.RegisterRequest
import cn.campuslink.app.data.remote.EntryUpsertRequest
import cn.campuslink.app.data.remote.EntryUpsertResponse
import cn.campuslink.app.data.remote.LoginRequest
import cn.campuslink.app.data.remote.MeResponse
import cn.campuslink.app.data.remote.RemoteOverride
import cn.campuslink.app.data.remote.RemoteSchedule
import cn.campuslink.app.data.remote.RemoteTerm
import cn.campuslink.app.data.remote.RemoteTodo
import cn.campuslink.app.data.remote.RemoteEntry
import cn.campuslink.app.data.remote.SyncException
import cn.campuslink.app.data.remote.SupabaseSyncClient
import cn.campuslink.app.data.remote.RegisterResponse
import cn.campuslink.app.data.remote.friendlyNetworkMessage
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 同步状态常量，与服务端 docs/00 §3.5 对齐 */
object SyncState {
    const val LOCAL_ONLY = "LOCAL_ONLY"
    const val PENDING_UPLOAD = "PENDING_UPLOAD"
    const val SYNCED = "SYNCED"
    const val CONFLICT = "CONFLICT"
    const val FAILED_RETRY = "FAILED_RETRY"
    const val SOFT_DELETED = "SOFT_DELETED"
}

/**
 * 课程表仓储 —— **本地优先**。
 *
 * 关键设计（docs/01 §G）：
 * 1. 所有读都直接来自 Room，不等网络 —— 未登录时本地就是唯一数据源；
 * 2. 所有写先落本地（syncState = PENDING_UPLOAD），再由同步队列上传；
 * 3. 网络恢复后**不自动覆盖**用户的离线编辑：冲突条目置 CONFLICT 并提示用户；
 * 4. 删除走软删除 + 墓碑，避免跨设备"复活"。
 */
class TimetableRepository(
    private val db: CampusLinkDatabase,
    private val api: ApiClient,
    /** 云同步（Supabase）。未配置地址时同步功能整体停用 */
    val supabase: SupabaseSyncClient = SupabaseSyncClient(),
) {
    /** 是否配了 Supabase。配了就走新链路，否则回落到旧后端 */
    val cloudConfigured: Boolean get() = supabase.configured
    private val entryDao = db.timetableDao()
    private val tombstoneDao = db.tombstoneDao()
    private val termDao = db.termDao()
    private val overrideDao = db.overrideDao()
    private val scheduleDao = db.scheduleDao()
    private val todoDao = db.todoDao()

    fun observeTerm(termId: String): Flow<List<LocalEntry>> = entryDao.observeByTerm(termId)

    /** 全部学期（登录拉取后立即刷新 uiState 用） */
    suspend fun allTerms(): List<LocalTerm> = termDao.all()

    /** 查一个作息表（同步回填"选中的作息表"时用来确认本地有没有） */
    suspend fun findSchedule(id: String): LocalSchedule? = scheduleDao.findById(id)

    /**
     * 同步鉴权信息到 HTTP 客户端。
     *
     * 为什么要有这个方法：ApiClient 的令牌是可变字段，任何"登录后忘了赋值"
     * 的路径都会让请求静默变成匿名请求 —— 表现为莫名其妙的 401 或空数据，
     * 而不是明确的错误。统一由会话流驱动赋值，从根上消除这类漏赋值。
     */
    fun setAuth(accessToken: String?, deviceId: String?) {
        api.accessToken = accessToken
        api.deviceId = deviceId
    }

    /**
     * 本地模式：打开后所有网络请求短路。
     * 用户选"离线模式"时必须调用它 —— 只改一个 UI 标志位是不够的。
     */
    fun setLocalOnly(localOnly: Boolean) {
        api.localOnly = localOnly
        // Supabase 走自己的客户端，必须一起关掉 —— 否则用户选了"本地模式"，
        // App 回到前台时仍会把课表 POST 上去。
        supabase.localOnly = localOnly
    }

    /** 网络可达性上报（由 HTTP 层驱动，见 ApiClient.onNetworkReachable） */
    var onNetworkReachable: ((Boolean) -> Unit)?
        get() = api.onNetworkReachable
        set(value) { api.onNetworkReachable = value }

    suspend fun countInTerm(termId: String): Int = entryDao.countByTerm(termId)

    /** 新增/更新课程条目。不依赖网络，未登录同样可用。 */
    suspend fun saveEntry(entry: LocalEntry) {
        entryDao.upsert(entry)
    }

    /** 生成新条目。entryId 由客户端生成，保证离线可用。 */
    fun newEntryId(): String = "TTE-${UUID.randomUUID()}"

    /**
     * 软删除课程 + 连带删除调课 + 写墓碑。
     *
     * ## 为什么必须在一个事务里
     *
     * 这三步是同一件事的三个面：课程没了、它的调课也没了、云端也要知道。
     * 拆开执行时，进程在中间被杀（低内存、来电、用户划掉 App）就会留下
     * 半成品 —— 最坏的一种是"课程删了但墓碑没写"，云端永远不知道，
     * 换设备后这门课连同调课一起复活，而用户以为已经删干净了。
     *
     * ## 为什么调课也要写墓碑
     *
     * 调课表没有 deletedAt 列，只能硬删。硬删会丢掉"这条被删了"的事实，
     * 下次同步云端又把它推回来 —— 用户会看到一门已删的课还带着调课记录。
     */
    suspend fun deleteEntry(entryId: String) = db.withTransaction {
        val now = Instant.now().toEpochMilli()
        // 调课的墓碑必须先写：先删行再写墓碑的话，中间崩了就没人知道它存在过。
        overrideDao.listByEntry(entryId).forEach { overrideDao_tombstone(it.overrideId, now) }
        overrideDao.deleteForEntry(entryId)
        entryDao.softDelete(entryId, now)
        // 课程本身靠软删行（deletedAt + PENDING_UPLOAD）同步，不再额外写墓碑 ——
        // pendingDeletions() 会把这些行带上云端，墓碑是冗余且会无限增长的。
        val existing = entryDao.findById(entryId)
        if (existing == null) {
            // 行本来就不存在（重复删除）：写一条墓碑兜底，保证云端也会删。
            tombstoneDao.upsert(
                LocalTombstone(
                    entityId = entryId,
                    entityType = "TIMETABLE_ENTRY",
                    entityVersion = 1,
                    updatedAt = now,
                ),
            )
        }
    }

    /** 给一条调课记录写墓碑（调课没有软删列，只能靠墓碑同步删除） */
    private suspend fun overrideDao_tombstone(overrideId: String, now: Long) {
        tombstoneDao.upsert(
            LocalTombstone(
                entityId = overrideId,
                entityType = "OVERRIDE",
                entityVersion = 0,
                updatedAt = now,
            ),
        )
    }

    // ------------------------------------------------------------------
    // 学期
    // ------------------------------------------------------------------

    fun observeTerms(): Flow<List<LocalTerm>> = termDao.observeAll()

    suspend fun currentTerm(): LocalTerm? =
        termDao.current() ?: termDao.all().firstOrNull()

    suspend fun setCurrentTerm(termId: String) {
        termDao.clearCurrent()
        termDao.markCurrent(termId)
    }

    suspend fun upsertTerm(term: LocalTerm) {
        // 标成待上传：改了开学日、换了当前学期，都得同步到别的设备
        termDao.upsert(term.copy(syncState = SyncState.PENDING_UPLOAD))
        if (term.isCurrent) {
            termDao.clearCurrent()
            termDao.markCurrent(term.termId)
        }
    }

    /** 删除学期。**不删课程** —— 学期只是分组，课程属于用户自己的数据。 */
    suspend fun deleteTerm(termId: String) {
        // 写墓碑：不然云端不知道这个学期被删了，换设备后它会复活
        writeTombstone(termId, "TERM")
        termDao.delete(termId)
        if (termDao.current() == null) {
            termDao.all().firstOrNull()?.let { termDao.markCurrent(it.termId) }
        }
    }

    /**
     * 保证至少有一个学期，并返回当前学期 id。
     *
     * 首次启动（或从 v1 升级上来）时播种：
     *  - 把已有课程用到的 termId 补建成学期记录（否则课表里的课不属于任何学期）；
     *  - 再按当前日期建一个默认学期并设为当前。
     */
    suspend fun ensureDefaultTerm(today: LocalDate = LocalDate.now()): String {
        val existing = termDao.all()
        if (existing.isEmpty()) {
            val legacy = termDao.distinctEntryTerms()
            for (id in legacy) {
                termDao.upsert(
                    LocalTerm(
                        termId = id,
                        name = id,
                        startDate = null,
                        isCurrent = false,
                        sortKey = 0,
                        createdAt = Instant.now().toEpochMilli(),
                        syncState = SyncState.PENDING_UPLOAD,
                    ),
                )
            }
            val fallback = defaultTermFor(today)
            termDao.upsert(fallback.copy(syncState = SyncState.PENDING_UPLOAD))
            termDao.clearCurrent()
            termDao.markCurrent(fallback.termId)
            return fallback.termId
        }

        // 有学期但没有"当前"（例如刚删掉）：把最新的设为当前
        val current = termDao.current()
        if (current == null) {
            val newest = existing.first()
            termDao.markCurrent(newest.termId)
            return newest.termId
        }
        return current.termId
    }

    /** 按当前日期推断默认学期：9~1 月为秋季，2~8 月为春季 */
    fun defaultTermFor(today: LocalDate): LocalTerm {
        val month = today.monthValue
        val (year, season, name) = when (month) {
            1 -> Triple(today.year - 1, "F", "${today.year - 1} 秋季学期")
            in 2..7 -> Triple(today.year, "S", "${today.year} 春季学期")
            else -> Triple(today.year, "F", "${today.year} 秋季学期")
        }
        return LocalTerm(
            termId = "TRM-$year$season",
            name = name,
            startDate = null,
            isCurrent = true,
            sortKey = year * 10L + if (season == "F") 2 else 1,
            createdAt = Instant.now().toEpochMilli(),
        )
    }

    // ------------------------------------------------------------------
    // 调课 / 停课（单次课次覆盖）
    // ------------------------------------------------------------------

    fun observeOverrides(): Flow<List<LocalOverride>> = overrideDao.observeAll()

    suspend fun overridesFor(entryId: String): List<LocalOverride> =
        overrideDao.forEntry(entryId)

    /**
     * 新增/覆盖一条调课记录。
     *
     * 同一次课次（entryId + date）只保留一条，重复设置视为覆盖。
     * 被覆盖掉的旧记录必须写墓碑 —— 调课表没有软删列，不写墓碑的话
     * 下次同步云端会把旧记录推回来，用户会看到同一天有两条调课。
     */
    suspend fun saveOverride(override: LocalOverride) = db.withTransaction {
        val now = Instant.now().toEpochMilli()
        overrideDao.find(override.entryId, override.date)?.let { old ->
            if (old.overrideId != override.overrideId) {
                overrideDao_tombstone(old.overrideId, now)
                overrideDao.delete(old.overrideId)
            }
        }
        overrideDao.upsert(override.copy(syncState = SyncState.PENDING_UPLOAD))
    }

    suspend fun deleteOverride(overrideId: String) = db.withTransaction {
        writeTombstone(overrideId, "OVERRIDE")
        overrideDao.delete(overrideId)
    }

    // ------------------------------------------------------------------
    // 冲突检查
    // ------------------------------------------------------------------

    /**
     * 与同学期其他课程的冲突。
     * 规则与导入完全共用（[CourseConflict]），不会出现两条路径结论不一致。
     */
    suspend fun conflictsFor(entry: LocalEntry): List<ConflictHit> =
        CourseConflict.find(entry, entryDao.byTerm(entry.termId))

    // ------------------------------------------------------------------
    // 云同步（需要登录）
    // ------------------------------------------------------------------

    /**
     * 上传待同步条目。
     * 冲突条目**不自动合并**，置 CONFLICT 交由用户决定 —— 这是红线要求
     * （不得未经用户允许自动覆盖其离线编辑）。
     */
    suspend fun pushPending(): PushResult {
        val pending = entryDao.pendingUpload()
        if (pending.isEmpty()) return PushResult(0, 0, 0)

        var ok = 0
        var conflict = 0
        var failed = 0

        for (e in pending) {
            val body = EntryUpsertRequest(
                entryId = e.entryId,
                termId = e.termId,
                courseCode = e.courseCode,
                courseName = e.courseName,
                teachingClassCode = e.teachingClassCode,
                teacherName = e.teacherName,
                dayOfWeek = e.dayOfWeek,
                periodStart = e.periodStart,
                periodEnd = e.periodEnd,
                startTime = e.startTime,
                endTime = e.endTime,
                weekPattern = e.weekPattern,
                weekNumbers = e.weekNumbers
                    ?.split(',')
                    ?.mapNotNull { it.trim().toIntOrNull() },
                classroomRaw = e.classroomRaw,
                note = e.note,
                color = e.color,
                source = e.source,
                baseVersion = if (e.serverVersion > 0) e.serverVersion else null,
            )
            try {
                val resp = api.post(
                    "/courses/entries",
                    EntryUpsertRequest.serializer(),
                    body,
                    EntryUpsertResponse.serializer(),
                )
                entryDao.markSynced(e.entryId, SyncState.SYNCED, resp.version)
                ok++
            } catch (ex: ApiException) {
                when (ex.code) {
                    "SYNC_VERSION_CONFLICT" -> {
                        entryDao.markConflict(e.entryId)
                        conflict++
                    }
                    else -> {
                        entryDao.markSynced(e.entryId, SyncState.FAILED_RETRY, e.serverVersion)
                        failed++
                    }
                }
            }
        }
        return PushResult(ok, conflict, failed)
    }

    data class PushResult(val synced: Int, val conflict: Int, val failed: Int)

    // ==================================================================
    // 云同步（Supabase / PostgREST）
    //
    // 与旧后端那套 pushPending 并行。配了 SUPABASE_URL 走这里，
    // 没配回落旧路径（旧路径连不上时同步按钮本来也点不动，无损失）。
    // ==================================================================

    /**
     * 下拉云端条目并合并进本地。
     *
     * 合并规则（绝不无声覆盖本地未同步的编辑）：
     *  - 本地没有          -> 插入
     *  - 本地干净(SYNCED)  -> 用云端覆盖
     *  - 本地有未上传改动  -> **跳过**，保留本地
     *  - 云端是墓碑        -> 本地软删除
     *
     * 第三条是红线：用户在设备 A 离线改了一门课，又用设备 B 拉了云端，
     * 直接覆盖会让他以为改动被吃了。宁可两边不一致，也不能悄悄丢。
     */
    suspend fun pullFromSupabase(token: String, userId: String): PullReport {
        val remote = supabase.fetchEntries(token).getOrElse {
            return PullReport(0, 0, 0, it.message ?: "拉取失败")
        }
        var inserted = 0
        var updated = 0
        var deleted = 0

        for (r in remote) {
            val local = entryDao.findById(r.entryId)
            // 云端是墓碑：本地有就软删，没有就当没见过
            if (r.deletedAt != null) {
                if (local != null && local.deletedAt == null) {
                    entryDao.softDelete(r.entryId, System.currentTimeMillis())
                    deleted++
                }
                continue
            }
            // 本地有未上传的改动：保留本地，等用户自己解决
            if (local != null && local.syncState != SyncState.SYNCED &&
                local.syncState != SyncState.LOCAL_ONLY
            ) {
                continue
            }
            entryDao.upsert(r.toLocal())
            if (local == null) inserted++ else updated++
        }
        return PullReport(inserted, updated, deleted, null)
    }

    /** 上传本地待同步条目 */
    suspend fun pushToSupabase(token: String, userId: String): PushResult {
        val pending = entryDao.pendingUpload()
        var ok = 0
        var failed = 0
        for (e in pending) {
            val result = supabase.upsertEntry(token, e.toRemote(userId))
            if (result.isSuccess) {
                entryDao.markSynced(
                    e.entryId,
                    SyncState.SYNCED,
                    result.getOrThrow().serverVersion.toInt(),
                )
                ok++
            } else {
                entryDao.markSynced(e.entryId, SyncState.FAILED_RETRY, e.serverVersion)
                failed++
            }
        }
        return PushResult(ok, 0, failed)
    }

    data class PullReport(
        val inserted: Int,
        val updated: Int,
        val deleted: Int,
        val error: String?,
    )

    /**
     * 一次性拉取全部云端数据并合并进本地。
     *
     * 拉哪些：课表条目、学期（含开学日）、自建作息、调课/停课、待办、昵称。
     * 不拉：提醒开关/静音/提前量 —— 通知权限是**设备级**的，换设备本来
     * 就要重新授权，把开关同步过来只会造成"看起来开着却不响"的错觉。
     *
     * 合并规则对所有表统一：**本地有未上传的改动就不覆盖**。
     */
    suspend fun pullAll(token: String, userId: String): SyncReport {
        var pulled = 0
        var deleted = 0
        var failed = 0
        var lastError: String? = null

        var authFailed = false

        fun fail(e: Throwable) {
            failed++
            // 401 = 令牌被服务端拒绝（账号被删 / 令牌被作废），不是网络问题，
            // 不能当成"稍后重试"，必须让用户重新登录
            if ((e as? SyncException)?.httpCode == 401) authFailed = true
            lastError = friendlyNetworkMessage(e) ?: e.message
        }

        // ---- 课表条目 ----
        supabase.fetchTable(token, "timetable_entries", RemoteEntry.serializer())
            .onSuccess { rows ->
                for (r in rows) {
                    val local = entryDao.findById(r.entryId)
                    if (r.deletedAt != null) {
                        if (local != null && local.deletedAt == null) {
                            entryDao.softDelete(r.entryId, System.currentTimeMillis())
                            deleted++
                        }
                        continue
                    }
                    if (local != null && isDirty(local.syncState)) continue
                    entryDao.upsert(r.toLocal())
                    pulled++
                }
            }
            .onFailure { fail(it) }

        // ---- 学期（含开学日）----
        supabase.fetchTable(token, "terms", RemoteTerm.serializer())
            .onSuccess { rows ->
                for (r in rows) {
                    val local = termDao.findById(r.termId)
                    if (r.deletedAt != null) {
                        if (local != null) {
                            termDao.delete(r.termId)
                            deleted++
                        }
                        continue
                    }
                    // 本地这学期是"开机自动建的默认学期"（termId 确定性、没有开学日）
                    // 时，即使它还是 PENDING_UPLOAD 也不算脏 —— 用户从没改过它，
                    // 采纳云端的开学日不会丢任何东西。
                    // 不特判就会永远 continue，换设备后一直显示"未设开学日"（实测踩过）。
                    val localIsBareDefault = local != null &&
                        local.startDate.isNullOrBlank() &&
                        local.syncState == SyncState.PENDING_UPLOAD
                    if (local != null && isDirty(local.syncState) && !localIsBareDefault) continue
                    termDao.upsert(r.toLocal())
                    if (local == null || local.startDate.isNullOrBlank()) pulled++
                }
                // 当前学期以云端为准后要重新落一次标记
                val current = rows.firstOrNull { it.isCurrent && it.deletedAt == null }
                if (current != null && termDao.findById(current.termId)?.isCurrent != true) {
                    termDao.clearCurrent()
                    termDao.markCurrent(current.termId)
                }
            }
            .onFailure { fail(it) }

        // ---- 自建作息 ----
        supabase.fetchTable(token, "period_schedules", RemoteSchedule.serializer())
            .onSuccess { rows ->
                for (r in rows) {
                    val local = scheduleDao.findById(r.scheduleId)
                    if (r.deletedAt != null) {
                        if (local != null) {
                            scheduleDao.delete(r.scheduleId)
                            deleted++
                        }
                        continue
                    }
                    if (local != null && isDirty(local.syncState)) continue
                    scheduleDao.upsert(r.toLocal())
                    pulled++
                }
            }
            .onFailure { fail(it) }

        // ---- 调课 / 停课 ----
        supabase.fetchTable(token, "timetable_overrides", RemoteOverride.serializer())
            .onSuccess { rows ->
                for (r in rows) {
                    val local = overrideDao.find(r.entryId, r.date)
                    if (r.deletedAt != null) {
                        if (local != null) {
                            overrideDao.delete(r.overrideId)
                            deleted++
                        }
                        continue
                    }
                    if (local != null && isDirty(local.syncState)) continue
                    overrideDao.upsert(r.toLocal())
                    pulled++
                }
            }
            .onFailure { fail(it) }

        // ---- 待办 ----
        supabase.fetchTable(token, "todos", RemoteTodo.serializer())
            .onSuccess { rows ->
                for (r in rows) {
                    val local = todoDao.findById(r.todoId)
                    if (r.deletedAt != null) {
                        if (local != null) {
                            todoDao.delete(r.todoId)
                            deleted++
                        }
                        continue
                    }
                    if (local != null && isDirty(local.syncState)) continue
                    todoDao.upsert(r.toLocal())
                    pulled++
                }
            }
            .onFailure { fail(it) }

        // ---- 资料（昵称 + 选中的作息表）----
        var remoteScheduleId: String? = null
        supabase.fetchProfile(token)
            .onSuccess { prof -> remoteScheduleId = prof?.periodScheduleId }

        return SyncReport(
            pulled = pulled,
            pushed = 0,
            deleted = deleted,
            failed = failed,
            error = lastError,
            periodScheduleId = remoteScheduleId,
            authFailed = authFailed,
        )
    }

    /**
     * 一次性上传本地所有待同步数据。
     *
     * 包含墓碑：本地删掉的行会以 `deleted_at` 的形式推到云端，
     * 否则云端永远留着它，换设备后复活。
     *
     * @param displayName 账号展示名（用户名，不带邮箱域名）。
     *        只用来写云端 user_profiles，保证换设备登录后资料一致。
     */
    suspend fun pushAll(
        token: String,
        userId: String,
        displayName: String? = null,
        periodScheduleId: String? = null,
    ): SyncReport {
        var pushed = 0
        var failed = 0
        var lastError: String? = null

        // 一次批量上传 + 逐行标记结果。
        //
        // 失败时不逐行标记成功的行 —— 批量请求没有"部分成功"这回事，
        // 失败的批次里每行 syncState 都保持 PENDING_UPLOAD，下次同步重试。
        suspend fun batchUpload(
            table: String,
            conflict: String,
            payloads: List<kotlinx.serialization.json.JsonObject>,
            // suspend 函数类型：回调里要调 DAO 的 suspend 方法
            onDone: suspend (String) -> Unit,
        ) {
            val result = supabase.upsertRows(
                token, table, conflict, payloads, kotlinx.serialization.json.JsonObject.serializer(),
            )
            if (result.isSuccess) {
                val rows = result.getOrThrow()
                for (r in rows) {
                    val id = r["entry_id"]?.let { it.toString().trim('"') }
                        ?: r["term_id"]?.let { it.toString().trim('"') }
                        ?: r["schedule_id"]?.let { it.toString().trim('"') }
                        ?: r["override_id"]?.let { it.toString().trim('"') }
                        ?: r["todo_id"]?.let { it.toString().trim('"') }
                    if (id != null) {
                        onDone(id)
                        pushed++
                    }
                }
            } else {
                // 失败时**不标记任何行** —— 它们的 syncState 还是 PENDING_UPLOAD，
                // 下次同步自然会被 pendingUpload 再查到并重试。
                // 逐行标记成功的行反而危险：批量请求没有部分成功这回事。
                failed += payloads.size
                val err = result.exceptionOrNull()
                lastError = err?.let { friendlyNetworkMessage(it) ?: it.message }
            }
        }

        // ---- 课表条目（含软删行）：一次请求批量上传 ----
        val entries = entryDao.pendingUpload() + entryDao.pendingDeletions()
        if (entries.isNotEmpty()) {
            val payloads = entries.map {
                kotlinx.serialization.json.buildJsonObject {
                    put("entry_id", it.entryId)
                    put("user_id", userId)
                    putIfNotNull("term_id", it.termId)
                    putIfNotNull("course_code", it.courseCode)
                    put("course_name", it.courseName)
                    putIfNotNull("teaching_class_code", it.teachingClassCode)
                    putIfNotNull("teacher_name", it.teacherName)
                    put("day_of_week", it.dayOfWeek)
                    put("period_start", it.periodStart)
                    put("period_end", it.periodEnd)
                    putIfNotNull("start_time", it.startTime)
                    putIfNotNull("end_time", it.endTime)
                    put("week_pattern", it.weekPattern)
                    putIfNotNull("week_numbers", it.weekNumbers)
                    putIfNotNull("classroom_raw", it.classroomRaw)
                    putIfNotNull("note", it.note)
                    putIfNotNull("color", it.color)
                    put("source", it.source)
                    put("server_version", it.serverVersion.toLong())
                    put("updated_at",
                        java.time.Instant.ofEpochMilli(it.updatedAt).toString())
                    it.deletedAt?.let { d ->
                        put("deleted_at", java.time.Instant.ofEpochMilli(d).toString())
                    }
                }
            }
            batchUpload(
                table = "timetable_entries",
                conflict = "entry_id",
                payloads = payloads,
                onDone = { id ->
                    entryDao.markSynced(id, SyncState.SYNCED, 0)
                },
            )
        }

        // ---- 学期 ----
        val terms = termDao.pendingUpload()
        if (terms.isNotEmpty()) {
            val payloads = terms.map {
                kotlinx.serialization.json.buildJsonObject {
                    put("user_id", userId)
                    putIfNotNull("term_id", it.termId)
                    put("name", it.name)
                    putIfNotNull("start_date", it.startDate)
                    put("is_current", it.isCurrent)
                    put("sort_key", it.sortKey)
                }
            }
            batchUpload(
                table = "terms",
                conflict = "user_id,term_id",
                payloads = payloads,
                onDone = { id -> termDao.markSynced(id, SyncState.SYNCED) },
            )
        }

        // ---- 自建作息 ----
        val schedules = scheduleDao.pendingUpload()
        if (schedules.isNotEmpty()) {
            val payloads = schedules.map {
                kotlinx.serialization.json.buildJsonObject {
                    put("user_id", userId)
                    put("schedule_id", it.scheduleId)
                    put("name", it.name)
                    put("periods_raw", it.periodsRaw)
                    putIfNotNull("author_name", it.authorName)
                    put("source", it.source)
                }
            }
            batchUpload(
                table = "period_schedules",
                conflict = "user_id,schedule_id",
                payloads = payloads,
                onDone = { id -> scheduleDao.markSynced(id, SyncState.SYNCED) },
            )
        }

        // ---- 调课 / 停课 ----
        val overrides = overrideDao.pendingUpload()
        if (overrides.isNotEmpty()) {
            val payloads = overrides.map {
                kotlinx.serialization.json.buildJsonObject {
                    put("user_id", userId)
                    put("override_id", it.overrideId)
                    put("entry_id", it.entryId)
                    put("date", it.date)
                    put("cancelled", it.cancelled)
                    put("day_of_week", it.dayOfWeek)
                    put("period_start", it.periodStart)
                    put("period_end", it.periodEnd)
                    putIfNotNull("classroom_raw", it.classroomRaw)
                    putIfNotNull("note", it.note)
                }
            }
            batchUpload(
                table = "timetable_overrides",
                conflict = "user_id,override_id",
                payloads = payloads,
                onDone = { id -> overrideDao.markSynced(id, SyncState.SYNCED) },
            )
        }

        // ---- 待办 ----
        val todos = todoDao.pendingUpload()
        if (todos.isNotEmpty()) {
            val payloads = todos.map {
                kotlinx.serialization.json.buildJsonObject {
                    put("user_id", userId)
                    put("todo_id", it.todoId)
                    put("title", it.title)
                    putIfNotNull("detail", it.detail)
                    putIfNotNull("due_date", it.dueDate)
                    putIfNotNull("due_time", it.dueTime)
                    put("priority", it.priority)
                    put("done", it.done)
                    putIfNotNull("done_at", it.doneAt)
                    putIfNotNull("course_name", it.courseName)
                    putIfNotNull("remind_minutes", it.remindMinutes)
                    putIfNotNull("term_id", it.termId)
                }
            }
            batchUpload(
                table = "todos",
                conflict = "user_id,todo_id",
                payloads = payloads,
                onDone = { id -> todoDao.markSynced(id, SyncState.SYNCED) },
            )
        }

        // ---- 墓碑：本地删掉的行要以 deleted_at 推到云端 ----
        pushed += pushTombstones(token, userId, "TERM", "terms", "term_id")
        pushed += pushTombstones(token, userId, "OVERRIDE", "timetable_overrides", "override_id")
        pushed += pushTombstones(token, userId, "SCHEDULE", "period_schedules", "schedule_id")
        pushed += pushTombstones(token, userId, "TODO", "todos", "todo_id")

        // ---- 展示名（账号 @ 前的部分）----
        // 资料（昵称 + 选中的作息表）单独推一次：
        // 作息表是"选了哪个"的偏好，不在任何一张待上传表里，
        // 不单独推的话换设备后课表对不上时间。
        supabase.upsertProfile(token, userId, displayName, periodScheduleId)
            .onSuccess { pushed++ }

        return SyncReport(pulled = 0, pushed = pushed, deleted = 0,
            failed = failed, error = lastError)
    }

    /**
     * 把墓碑推成云端的软删行。
     *
     * 墓碑只说"这条被删了"，不带内容 —— 所以先用一个只有 id 的最小行
     * upsert 上去并置 deleted_at，云端就知道这条该消失。
     */
    private suspend fun pushTombstones(
        token: String,
        userId: String,
        entityType: String,
        table: String,
        idColumn: String,
    ): Int {
        var count = 0
        for (tomb in tombstoneDao.byType(entityType)) {
            val payload = kotlinx.serialization.json.buildJsonObject {
                put("user_id", userId)
                put(idColumn, tomb.entityId)
                put("deleted_at", java.time.Instant.now().toString())
                // 必填列给个占位值，反正这行马上就是墓碑
                if (table == "terms") {
                    put("name", "")
                }
                if (table == "period_schedules") {
                    put("name", "")
                    put("periods_raw", "")
                }
                if (table == "timetable_overrides") {
                    put("entry_id", "")
                    put("date", "")
                }
                if (table == "todos") {
                    put("title", "")
                }
            }
            val ok = when (table) {
                "terms" -> supabase.upsertRow(
                    token, table, "user_id,$idColumn", payload, RemoteTerm.serializer(),
                ).isSuccess
                "period_schedules" -> supabase.upsertRow(
                    token, table, "user_id,$idColumn", payload, RemoteSchedule.serializer(),
                ).isSuccess
                "timetable_overrides" -> supabase.upsertRow(
                    token, table, "user_id,$idColumn", payload, RemoteOverride.serializer(),
                ).isSuccess
                else -> supabase.upsertRow(
                    token, table, "user_id,$idColumn", payload, RemoteTodo.serializer(),
                ).isSuccess
            }
            if (ok) {
                tombstoneDao.remove(tomb.entityId)
                count++
            }
        }
        return count
    }

    /** 本地这行是不是"用户改过还没上传" */
    private fun isDirty(state: String): Boolean =
        state == SyncState.PENDING_UPLOAD ||
            state == SyncState.FAILED_RETRY ||
            state == SyncState.CONFLICT

    data class SyncReport(
        val pulled: Int,
        val pushed: Int,
        val deleted: Int,
        val failed: Int,
        val error: String?,
        /** 云端记录里"当前选中的作息表"，供换设备后回填 */
        val periodScheduleId: String? = null,
        /**
         * 服务端明确拒绝了这个令牌（401）。
         *
         * 最常见的原因是**账号已经在别处被删除**。这时必须把本地登录态清掉，
         * 否则界面一直显示"已登录"，点同步还"成功"（实际一条都没同步），
         * 用户完全看不出问题（实测踩过）。
         */
        val authFailed: Boolean = false,
    )

    // ------------------------------------------------------------------
    // 账号与授权
    // ------------------------------------------------------------------

    suspend fun login(username: String, password: String, deviceId: String?): RegisterResponse =
        api.post(
            "/auth/login",
            LoginRequest.serializer(),
            LoginRequest(username = username, password = password, deviceId = deviceId),
            RegisterResponse.serializer(),
        )

    /** 注册。注册即可登录并同步课表。 */
    suspend fun register(
        username: String,
        password: String,
        nickname: String,
    ): RegisterResponse = api.post(
        "/auth/register",
        RegisterRequest.serializer(),
        RegisterRequest(username = username, password = password, nickname = nickname),
        RegisterResponse.serializer(),
    )

    suspend fun me(): MeResponse = api.get("/auth/me", MeResponse.serializer())

    /**
     * 云上当前登录用户。
     *
     * **返回值是三态的，调用方必须区分**：
     * - `Result.success(user!=null)`：令牌有效，user 是当前账号
     * - `Result.success(null)`：服务端明确 401，令牌已失效
     * - `Result.failure`：网络失败（超时/被阻断），**令牌状态未知**
     *
     * 未配置 Supabase 时返回 `Result.success(null)`（调用方先看
     * cloudConfigured 分流，一般走不到这里）。
     */
    suspend fun currentCloudUser(token: String): Result<AuthUser?> {
        if (!cloudConfigured) return Result.success(null)
        return supabase.currentUser(token)
    }

    // ------------------------------------------------------------------
    // 待办事项
    // ------------------------------------------------------------------

    /** 当前学期的有效课程。上课提醒排期用（一次性快照，不是订阅） */
    /**
     * 清空某学期的课程（替换导入用）。
     *
     * ## 为什么不能硬删
     *
     * 硬 DELETE 会绕过软删机制：云端那一份还在，下次同步时
     * 「本地查不到 → 当成云端新增」把它全部拉回来，用户刚替换的课表
     * 里会冒出旧课程。必须逐条走软删，让删除通过同步队列推到云端。
     */
    suspend fun clearTerm(termId: String) = db.withTransaction {
        val now = Instant.now().toEpochMilli()
        val entries = entryDao.listByTerm(termId)
        entries.forEach { entry ->
            overrideDao.listByEntry(entry.entryId).forEach {
                overrideDao_tombstone(it.overrideId, now)
            }
            overrideDao.deleteForEntry(entry.entryId)
            entryDao.softDelete(entry.entryId, now)
        }
    }

    suspend fun entriesForReminder(): List<LocalEntry> {
        val term = currentTerm() ?: return emptyList()
        return entryDao.listByTerm(term.termId)
    }

    fun observeTodos(): Flow<List<LocalTodo>> = todoDao.observeAll()

    /** 未完成数量。课表页的入口徽标用它，不必把所有待办都拉出来 */

    /** 某天的未完成待办，用于在课表上就地展示 */
    suspend fun todosForDate(date: LocalDate): List<LocalTodo> =
        todoDao.forDate(date.toString())

    /**
     * 新建或修改待办。
     *
     * [todoId] 为空表示新建。返回最终 id。
     */
    suspend fun saveTodo(
        todoId: String?,
        title: String,
        detail: String?,
        dueDate: String?,
        dueTime: String?,
        priority: Int,
        courseName: String?,
        remindMinutes: Int?,
    ): String {
        val now = Instant.now().toEpochMilli()
        val id = todoId?.takeIf { it.isNotBlank() } ?: "TDO-${UUID.randomUUID()}"
        val existing = todoDao.findById(id)
        todoDao.upsert(
            LocalTodo(
                todoId = id,
                title = title.trim(),
                detail = detail?.trim()?.takeIf { it.isNotEmpty() },
                dueDate = dueDate?.takeIf { it.isNotBlank() },
                dueTime = dueTime?.takeIf { it.isNotBlank() },
                priority = priority,
                done = existing?.done ?: false,
                doneAt = existing?.doneAt,
                courseName = courseName?.takeIf { it.isNotBlank() },
                remindMinutes = remindMinutes,
                termId = existing?.termId,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
                syncState = SyncState.PENDING_UPLOAD,
            ),
        )
        return id
    }

    suspend fun deleteTodo(id: String) {
        writeTombstone(id, "TODO")
        todoDao.delete(id)
    }

    /** 勾选 / 取消勾选。记下完成时刻，便于以后做"本周完成了几件" */
    suspend fun setTodoDone(id: String, done: Boolean) {
        val now = Instant.now().toEpochMilli()
        todoDao.setDone(id, done, if (done) now else null, now)
    }

    // ------------------------------------------------------------------
    // 自建作息表
    // ------------------------------------------------------------------

    /**
     * 自建作息表 + 内置方案，合成一份可选列表。
     *
     * 内置的排在前面：大多数用户需要的就在里面，自己建一份是例外情况。
     */
    fun observeSchedules(): Flow<List<PeriodSchedule>> =
        scheduleDao.observeAll().map { list ->
            PeriodSchedules.ALL + list.map { it.toModel() }
        }

    /** 当前选中的作息表；找不到（比如被删了）返回 null */
    suspend fun scheduleById(id: String?): PeriodSchedule? {
        if (id.isNullOrBlank()) return null
        PeriodSchedules.byId(id)?.let { return it }
        return scheduleDao.findById(id)?.toModel()
    }

    /**
     * 保存自建作息表。
     *
     * `scheduleId` 为空表示新建；非空表示改已有的那一份。
     * 返回最终使用的 id。
     */
    suspend fun saveSchedule(
        scheduleId: String?,
        name: String,
        periods: List<PeriodTime>,
    ): String {
        val now = Instant.now().toEpochMilli()
        val id = scheduleId?.takeIf { it.isNotBlank() }
            ?: "USR-${UUID.randomUUID()}"
        val existing = scheduleDao.findById(id)
        scheduleDao.upsert(
            LocalSchedule(
                scheduleId = id,
                name = name.trim(),
                periodsRaw = ScheduleCodec.encode(periods),
                authorName = existing?.authorName,
                remoteId = existing?.remoteId,
                source = existing?.source ?: LocalSchedule.SOURCE_LOCAL,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
                syncState = SyncState.PENDING_UPLOAD,
            ),
        )
        return id
    }

    /** 删除自建作息表。**内置方案删不掉**，调用方需自行判断。 */
    suspend fun deleteSchedule(id: String) {
        if (PeriodSchedules.byId(id) != null) return
        writeTombstone(id, "SCHEDULE")
        scheduleDao.delete(id)
    }

    /**
     * 写一条墓碑。
     *
     * 墓碑是"这条被删了"的事实记录 —— 它必须活得比实体本身久，
     * 因为同步时需要用它把删除推到云端。实体删了，墓碑还在。
     */
    private suspend fun writeTombstone(entityId: String, entityType: String) {
        tombstoneDao.upsert(
            LocalTombstone(
                entityId = entityId,
                entityType = entityType,
                entityVersion = 0,
                updatedAt = Instant.now().toEpochMilli(),
            ),
        )
    }

    private fun LocalSchedule.toModel(): PeriodSchedule = PeriodSchedule(
        id = scheduleId,
        name = name,
        periods = ScheduleCodec.decode(periodsRaw),
        note = authorName?.let { "来自 $it" },
        builtIn = false,
        authorName = authorName,
    )

}

// ======================================================================
// LocalEntry <-> RemoteEntry
//
// 时间格式必须仔细：本地是 epoch 毫秒(Long)，云端 PostgREST 是 ISO-8601
// 字符串。直接 toLong() 会 NumberFormatException，必须 Instant.parse。
// ======================================================================

/**
 * 只在值非 null 时写入字段。
 *
 * ## 为什么 null 不能下发
 *
 * PostgREST 的 `resolution=merge-duplicates` 会把显式的 JSON null
 * 真的写成 NULL。也就是说：设备 A 从没设过学期开始日期，它上传时
 * 带上 `start_date: null`，就会把设备 B 刚设好的日期**抹掉**。
 *
 * 代价是"用户主动清空某个字段"同步不过去（表现为云端保留旧值）。
 * 这是刻意的取舍：宁可少同步一次清空，也不要静默毁掉另一台设备的输入。
 * 需要支持清空时，应改成显式的哨兵值而不是 null。
 */
private fun kotlinx.serialization.json.JsonObjectBuilder.putIfNotNull(
    key: String,
    value: String?,
) {
    if (value != null) put(key, value)
}

/** 同 [putIfNotNull]，用于可空的数值 */
private fun kotlinx.serialization.json.JsonObjectBuilder.putIfNotNull(
    key: String,
    value: Int?,
) {
    if (value != null) put(key, value)
}

/** 同 [putIfNotNull]，用于可空的时间戳 */
private fun kotlinx.serialization.json.JsonObjectBuilder.putIfNotNull(
    key: String,
    value: Long?,
) {
    if (value != null) put(key, value)
}

private fun LocalEntry.toRemote(userId: String): RemoteEntry = RemoteEntry(
    entryId = entryId,
    userId = userId,
    termId = termId,
    courseCode = courseCode,
    courseName = courseName,
    teachingClassCode = teachingClassCode,
    teacherName = teacherName,
    dayOfWeek = dayOfWeek,
    periodStart = periodStart,
    periodEnd = periodEnd,
    startTime = startTime,
    endTime = endTime,
    weekPattern = weekPattern,
    weekNumbers = weekNumbers,
    classroomRaw = classroomRaw,
    note = note,
    color = color,
    source = source,
    serverVersion = if (serverVersion > 0) serverVersion.toLong() else 1L,
    updatedAt = java.time.Instant.ofEpochMilli(updatedAt).toString(),
    deletedAt = deletedAt?.let { java.time.Instant.ofEpochMilli(it).toString() },
)

private fun LocalTerm.toRemote(userId: String): RemoteTerm = RemoteTerm(
    userId = userId,
    termId = termId,
    name = name,
    startDate = startDate,
    isCurrent = isCurrent,
    sortKey = sortKey,
)

private fun RemoteTerm.toLocal(): LocalTerm = LocalTerm(
    termId = termId,
    name = name,
    startDate = startDate,
    isCurrent = isCurrent,
    sortKey = sortKey,
    createdAt = System.currentTimeMillis(),
    syncState = SyncState.SYNCED,
)

private fun LocalSchedule.toRemote(userId: String): RemoteSchedule = RemoteSchedule(
    userId = userId,
    scheduleId = scheduleId,
    name = name,
    periodsRaw = periodsRaw,
    authorName = authorName,
    source = source,
)

private fun RemoteSchedule.toLocal(): LocalSchedule = LocalSchedule(
    scheduleId = scheduleId,
    name = name,
    periodsRaw = periodsRaw,
    authorName = authorName,
    remoteId = null,
    source = source,
    createdAt = System.currentTimeMillis(),
    updatedAt = System.currentTimeMillis(),
    syncState = SyncState.SYNCED,
)

private fun LocalOverride.toRemote(userId: String): RemoteOverride = RemoteOverride(
    userId = userId,
    overrideId = overrideId,
    entryId = entryId,
    date = date,
    cancelled = cancelled,
    dayOfWeek = dayOfWeek,
    periodStart = periodStart,
    periodEnd = periodEnd,
    classroomRaw = classroomRaw,
    note = note,
)

private fun RemoteOverride.toLocal(): LocalOverride = LocalOverride(
    overrideId = overrideId,
    entryId = entryId,
    date = date,
    cancelled = cancelled,
    dayOfWeek = dayOfWeek,
    periodStart = periodStart,
    periodEnd = periodEnd,
    classroomRaw = classroomRaw,
    note = note,
    createdAt = System.currentTimeMillis(),
    syncState = SyncState.SYNCED,
)

private fun LocalTodo.toRemote(userId: String): RemoteTodo = RemoteTodo(
    userId = userId,
    todoId = todoId,
    title = title,
    detail = detail,
    dueDate = dueDate,
    dueTime = dueTime,
    priority = priority,
    done = done,
    doneAt = doneAt,
    courseName = courseName,
    remindMinutes = remindMinutes,
    termId = termId,
)

private fun RemoteTodo.toLocal(): LocalTodo = LocalTodo(
    todoId = todoId,
    title = title,
    detail = detail,
    dueDate = dueDate,
    dueTime = dueTime,
    priority = priority,
    done = done,
    doneAt = doneAt,
    courseName = courseName,
    remindMinutes = remindMinutes,
    termId = termId,
    createdAt = System.currentTimeMillis(),
    updatedAt = System.currentTimeMillis(),
    syncState = SyncState.SYNCED,
)

private fun RemoteEntry.toLocal(): LocalEntry = LocalEntry(
    entryId = entryId,
    termId = termId,
    courseCode = courseCode.orEmpty(),
    courseName = courseName,
    teachingClassCode = teachingClassCode,
    teacherName = teacherName,
    dayOfWeek = dayOfWeek,
    periodStart = periodStart,
    periodEnd = periodEnd,
    startTime = startTime,
    endTime = endTime,
    weekPattern = weekPattern,
    weekNumbers = weekNumbers,
    classroomRaw = classroomRaw,
    note = note,
    color = color,
    source = source,
    serverVersion = serverVersion.toInt(),
    syncState = SyncState.SYNCED,
    updatedAt = updatedAt?.let {
        runCatching { java.time.Instant.parse(it).toEpochMilli() }
            .getOrDefault(System.currentTimeMillis())
    } ?: System.currentTimeMillis(),
    deletedAt = deletedAt?.let {
        runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull()
    },
)
