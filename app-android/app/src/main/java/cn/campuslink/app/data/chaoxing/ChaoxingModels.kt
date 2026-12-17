package cn.campuslink.app.data.chaoxing

/** 学习通里的一门课。enc/cpi 是后续请求的凭据，会过期 */
data class CourseRef(
    val courseId: String,
    val classId: String,
    val cpi: String?,
    val enc: String?,
    val openc: String?,
    val title: String,
    val teacher: String?,
    /**
     * 课程卡上带 `not-open-tip`（"本课程未开课"）。
     *
     * 这类课点进去没有任何作业/考试可抓，早先被记成"获取失败"，
     * 用户看到的是"4 门课获取失败"，其实是它们还没开课 —— 两件事
     * 该分开说，否则用户会一直在找是不是登录/网络坏了。
     */
    val notOpen: Boolean = false,
    /** 课程结束日期（yyyy-MM-dd）。老课程页会给"课程时间"，用来跳过已结课的 */
    val endsAt: String? = null,
)

/** 解析出的一条作业或考试 */
data class ParsedTask(
    val courseId: String,
    val courseName: String,
    val kind: String,          // ChaoxingTask.KIND_HOMEWORK / KIND_EXAM —— 用字符串常量 "HOMEWORK"/"EXAM"
    val title: String,
    val statusRaw: String,     // 原始状态文案
    val pending: Boolean,
    val deadlineIso: String?,  // ISO8601 本地时间 yyyy-MM-ddTHH:mm；解析不出就是 null
    val deadlineRaw: String?,  // 原始剩余时间文案，如 "剩余 3 天"
    val detailUrl: String?,
    /** 得分：只有"我的作业"表格视图里才带，待做的作业为 null */
    val score: Int? = null,
)

/**
 * 解析出的一章及其任务点进度。
 *
 * 粒度是"章"而不是"每个任务点"：一章下面常有三四十个视频/文档/测验，
 * 逐个列出来只会变成一长串勾选清单。用户在意的始终是
 * "哪几章还没看完"。
 */
data class ParsedChapter(
    val courseId: String,
    val courseName: String,
    /** 章名，如"模块一 职业规划基础认知" */
    val title: String,
    /** 在第几章（从 1 开始，用于排序） */
    val order: Int,
    /**
     * 这一章还剩几个任务点没完成。
     *
     * 学习通的章节页只显示**未完成数**（`em.orange` 角标 / 隐藏的
     * `knowledgeJobCount`），不显示总数 —— 所以这里也只有一个剩余量，
     * 不做"已完成 X/Y"的推算，推出来的数一定是错的。
     */
    val remaining: Int,
)
