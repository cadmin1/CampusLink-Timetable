package cn.campuslink.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 本地课程表实体。
 *
 * 与服务端模型的关系（docs/03）：
 *  - 客户端**不持有** Course / CourseOffering 的完整表，只存"我自己要显示的东西"，
 *    减少本地复杂度；课程与教学班的归一在服务端完成。
 *  - entryId 由客户端生成 UUIDv4 —— 这是离线可用的前提（未登录时没有服务端）。
 *  - syncState 承载同步队列语义：LOCAL_ONLY / PENDING_UPLOAD / SYNCED / CONFLICT ...
 */
@Entity(
    tableName = "local_entry",
    indices = [
        Index(value = ["termId"]),
        Index(value = ["syncState"]),
        Index(value = ["entryId"], unique = true),
    ],
)
data class LocalEntry(
    @PrimaryKey val entryId: String,
    val termId: String,
    val courseCode: String,
    val courseName: String,
    val teachingClassCode: String?,
    val teacherName: String?,
    val dayOfWeek: Int,          // 1=周一 ... 7=周日
    val periodStart: Int,
    val periodEnd: Int,
    val startTime: String?,
    val endTime: String?,
    val weekPattern: String,     // ALL / ODD / EVEN / CUSTOM
    val weekNumbers: String?,    // 逗号分隔，CUSTOM 时使用
    val classroomRaw: String?,
    /** 个人备注：仅本机与本人可见，**绝不上传到任何公开接口** */
    val note: String?,
    val color: String?,
    val source: String,          // MANUAL / IMPORT_EXCEL / IMPORT_CSV
    /** 服务端版本号；LOCAL_ONLY 时为 0 */
    val serverVersion: Int,
    val syncState: String,
    val updatedAt: Long,
    val deletedAt: Long?,
)

/**
 * 同步墓碑（本地副本）。
 * 服务端删除的条目会通过墓碑下发，本地据此删除，
 * 避免"离线期间的删除被本地旧数据复活"。
 */
@Entity(tableName = "local_tombstone", primaryKeys = ["entityId"])
data class LocalTombstone(
    val entityId: String,
    val entityType: String,
    val entityVersion: Int,
    val updatedAt: Long,
)

/**
 * 学期。
 *
 * `startDate` 是**可选**的：不填也能用（课表照样按周次渲染），
 * 但填了之后才能把"第 N 周"换算成具体日期，从而支持
 * 「自动定位当前周」「今日视图」「按日期的调课/停课」。
 *
 * 不强制填是因为新生往往不知道开学日，逼着填会让人直接放弃这个功能。
 */
@Entity(tableName = "local_term")
data class LocalTerm(
    @PrimaryKey val termId: String,
    val name: String,
    /** 开学日（ISO `yyyy-MM-dd`）；第 1 周 = 包含该日的自然周 */
    val startDate: String?,
    /** 当前正在查看的学期 */
    val isCurrent: Boolean,
    /** 排序用（开学越晚越靠前） */
    val sortKey: Long,
    val createdAt: Long,
    /**
     * 同步状态。与 [cn.campuslink.app.data.TimetableRepository.SyncState] 同值：
     * LOCAL_ONLY / PENDING_UPLOAD / SYNCED / CONFLICT / FAILED_RETRY。
     *
     * 加这一列是为了**冲突判定**：拉云端时如果本地这一行还是
     * PENDING_UPLOAD，就说明用户在本机改过还没上传 —— 这时**不能**用
     * 云端覆盖，否则离线编辑会凭空消失。
     */
    val syncState: String = "LOCAL_ONLY",
)

/**
 * 单次课次的调整（调课 / 停课）。
 *
 * 作用域是**某一天的那一次课**，而不是整门课 —— 这正是"调课"与
 * "改课程"的区别。改整门课请编辑 [LocalEntry]。
 *
 * 独立成表而不是给 [LocalEntry] 加字段，是因为一次调课只影响一周，
 * 而一门课在学期里可能被调很多次。
 */
@Entity(
    tableName = "local_override",
    indices = [Index(value = ["entryId"]), Index(value = ["date"])],
)
data class LocalOverride(
    @PrimaryKey val overrideId: String,
    val entryId: String,
    /** 被调整的那一次课次的原始日期（ISO `yyyy-MM-dd`） */
    val date: String,
    /** true = 停课 */
    val cancelled: Boolean,
    /** 调课后的星期；停课时为 null */
    val dayOfWeek: Int?,
    val periodStart: Int?,
    val periodEnd: Int?,
    val classroomRaw: String?,
    val note: String?,
    val createdAt: Long,
    /** 同步状态，见 [LocalTerm.syncState] */
    val syncState: String = "LOCAL_ONLY",
)

/**
 * 用户自建的作息时间表。
 *
 * 内置方案（[cn.campuslink.app.data.timetable.PeriodSchedules]）覆盖不了所有学校 ——
 * 校区不同、作息都会差十几分钟，所以允许用户自己建一份。
 *
 * ## 为什么带这些"用不上"的字段
 *
 * [authorName] / [remoteId] / [source] 现在都用不到，但**分享作息表**这件事
 * 已经在计划里：同校的人建一份、其他人直接用，比每个人自己敲 13 个时间段靠谱得多。
 * 提前把结构留出来，接同步时就不用再改表、再做一次迁移。
 * 迁移写错是要清用户数据的，能少一次就少一次。
 */
@Entity(
    tableName = "local_schedule",
    indices = [Index(value = ["remoteId"])],
)
data class LocalSchedule(
    @PrimaryKey val scheduleId: String,
    val name: String,
    /**
     * 节次时间，序列化为 `1|8:25|9:05;2|9:10|9:50;…`
     *
     * 不用 JSON：这里只有三个字段的定长结构，用 JSON 还得引 TypeConverter，
     * 而且出错时一眼看不出问题在哪。这个格式人眼可读、可直接改。
     */
    val periodsRaw: String,
    /** 创建者昵称（自己建的为空；从别人那同步来的填对方昵称） */
    val authorName: String?,
    /** 服务端 id。为空 = 仅存在于本机 */
    val remoteId: String?,
    /** LOCAL = 本机创建，SHARED = 从服务端同步 */
    val source: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** 同步状态，见 [LocalTerm.syncState] */
    val syncState: String = "LOCAL_ONLY",
) {
    companion object {
        const val SOURCE_LOCAL = "LOCAL"
        const val SOURCE_SHARED = "SHARED"
    }
}

/**
 * 待办事项。
 *
 * 课表回答"我什么时候有课"，但学生真正要记住的往往是**课以外的事**：
 * 周三交实验报告、周五前交选课确认、下周一还书。这些目前只能记在脑子里，
 * 或者记在另一个 App 里 —— 而它们和课表是同一件事的两面（都是"我这周要做什么"）。
 *
 * ## 为什么这些字段
 *
 * - [dueDate] / [dueTime] 分开存：很多待办只有日期没有具体时刻
 *   （"周五前交"），硬塞一个 23:59 会让用户以为真有个截止时刻。
 * - [priority] 用 Int 而不是枚举：Room 存枚举要 TypeConverter，
 *   而这里只有三档，多一个转换器不值得。
 * - [courseName] 存**课程名**而不是 entryId：课可以被删掉、可以被重新导入，
 *   entryId 会失效；课程名至少还能读懂。关联只是提示，不是强约束。
 * - [remindMinutes] 为 null = 不提醒。提醒能力复用上课提醒那套通知。
 */
@Entity(
    tableName = "local_todo",
    indices = [Index(value = ["dueDate"]), Index(value = ["done"])],
)
data class LocalTodo(
    @PrimaryKey val todoId: String,
    val title: String,
    val detail: String?,
    /** 截止日期（ISO `yyyy-MM-dd`）；null = 不限期 */
    val dueDate: String?,
    /** 截止时刻（`HH:mm`）；null = 全天，不显示具体时间 */
    val dueTime: String?,
    /** 0 普通 / 1 重要 / 2 紧急 */
    val priority: Int,
    val done: Boolean,
    val doneAt: Long?,
    /** 关联的课程名（可选）。存名字不存 id，见类注释 */
    val courseName: String?,
    /** 提前多少分钟提醒；null = 不提醒 */
    val remindMinutes: Int?,
    val termId: String?,
    val createdAt: Long,
    val updatedAt: Long,
    /** 同步状态，见 [LocalTerm.syncState] */
    val syncState: String = "LOCAL_ONLY",
) {
    companion object {
        const val PRIORITY_NORMAL = 0
        const val PRIORITY_IMPORTANT = 1
        const val PRIORITY_URGENT = 2
    }
}

// ======================================================================
// 学习通（作业/考试）
//
// 这两张表**只在本机**，不参与 Supabase 同步：
// 作业是学习通的投影（下次刷新会覆盖，同步它没有意义），
// 而且不同设备的学习通账号进度各不相同，同步反而会互相打架。
// 所以它们都不带 syncState 列。
//
// 用户自己的待办在另一张表 [LocalTodo] 里 —— 两张表互不相通，
// 待办页把它们并到一起显示（见 TodoScreen）。
// ======================================================================

/**
 * 学习通课程。
 *
 * 刷新作业/考试必须先有课程列表——学习通没有"跨课程全部作业"的接口，
 * 只有"每门课的作业列表"。这张表存的就是那层中间数据（courseId/classId/enc
 * 是后续请求的必需参数，enc 有时效性，所以整行会随刷新一起替换）。
 */
@Entity(tableName = "chaoxing_course")
data class ChaoxingCourse(
    @PrimaryKey val courseId: String,
    val classId: String,
    val cpi: String?,
    /** 一次性请求凭据，会过期；每次刷新重新取 */
    val enc: String?,
    val title: String,
    val teacher: String?,
    val courseUrl: String?,
    val fetchedAt: Long,
)

/** 作业或考试 */
@Entity(
    tableName = "chaoxing_task",
    indices = [
        Index(value = ["pending", "deadline"]),
        Index(value = ["courseId"]),
    ],
)
data class ChaoxingTask(
    /** 稳定 id：courseId + kind + 标题哈希。刷新时靠它 upsert，不会重复插入 */
    @PrimaryKey val taskId: String,
    val courseId: String,
    val courseName: String,
    /** [KIND_HOMEWORK] / [KIND_EXAM] */
    val kind: String,
    val title: String,
    /** 原始状态文案：未交 / 已完成 / 待批阅 / 未开始 / 待做 / 已过期 */
    val statusRaw: String,
    /**
     * 是否待完成。解析时就算好并存成列 ——
     * 列表查询要按它排序过滤，存在列上才能走索引；
     * 每次查询再拿 statusRaw 去比字符串会让索引失效。
     */
    val pending: Boolean,
    /** 截止时间 ISO8601；null = 学习通没给（考试常见） */
    val deadline: String?,
    /** 截止的原始文案，如"剩余 3 天"。deadline 为空时它是唯一线索 */
    val deadlineRaw: String?,
    val detailUrl: String?,
    val fetchedAt: Long,
    /**
     * 得分。学习通只在「我的作业」表格视图里给出这个数，
     * 而且只对已批阅的作业有值 —— 待做的当然是 null。
     */
    val score: Int? = null,
) {
    companion object {
        const val KIND_HOMEWORK = "HOMEWORK"
        const val KIND_EXAM = "EXAM"
    }
}

/**
 * 学习通课程的章节任务点进度。
 *
 * ## 为什么存"章"而不是"每个任务点"
 *
 * 一章下面可能有几十个任务点（视频、文档、测验），逐个存既要多抓几倍的
 * 页面，也只会让界面变成一长串打勾清单 —— 用户真正要看的是
 * "还有哪些章没看完"。
 *
 * 所以粒度定在章：`doneCount / totalCount` 两张数字就能表达进度，
 * 学习成绩通的任务点统计也是按章汇总的。
 */
@Entity(
    tableName = "chaoxing_chapter",
    indices = [
        Index(value = ["courseId"]),
        Index(value = ["remaining"]),
    ],
)
data class ChaoxingChapter(
    /** courseId + 章节序号 + 标题的哈希：刷新时靠它 upsert，不会重复插入 */
    @PrimaryKey val chapterId: String,
    val courseId: String,
    val courseName: String,
    /** 章节名，如"第一章 绪论" */
    val title: String,
    /** 在课程里的顺序，从 1 开始 */
    val order: Int,
    /** 已完成的任务点数 */
    val doneCount: Int,
    /** 任务点总数 */
    val totalCount: Int,
    /**
     * 还剩几个任务点没做 = totalCount - doneCount。
     *
     * 单独存一列是为了能按它建索引、直接查"还有没做完的章"，
     * 不用在查询里算减法（那样索引就用不上了）。
     */
    val remaining: Int,
    val fetchedAt: Long,
)

/**
 * 考试倒计时（考研/考公/自定义）。
 *
 * 和 AI 学习规划无关 —— 就算不做计划，"离考研还有多少天"这件事
 * 用户也要看，所以这张表留着，界面在待办页顶部显示。
 */
@Entity(tableName = "study_countdown")
data class StudyCountdown(
    @PrimaryKey val id: String,
    val label: String,
    /** 开考时刻 ISO8601 本地时间 */
    val examAt: String,
    val note: String?,
    val sortOrder: Int,
    /**
     * 用户改过日期就置 true，界面上标"自定义"而不是"预计"。
     *
     * 这里**不能**随手加 `@ColumnInfo(defaultValue = "0")`：那会改变
     * Room 的 schema identity hash，而库版本号没跟着升，启动时就是
     * "Room cannot verify the data integrity" 直接崩掉（已实测复现）。
     */
    val custom: Boolean = false,
)
