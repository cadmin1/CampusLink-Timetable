package cn.campuslink.app.data.import

/** 可导入的字段 */
enum class ImportField(val label: String, val required: Boolean) {
    COURSE_NAME("课程名", true),
    DAY_OF_WEEK("星期", true),
    PERIOD_START("起始节次", true),
    PERIOD_END("结束节次", false),
    WEEKS("周次", false),
    CLASSROOM("教室", false),
    TEACHER("教师", false),
    COURSE_CODE("课程代码", false),
    NOTE("备注", false),
    START_TIME("开始时间", false),
    END_TIME("结束时间", false),

    /**
     * 教务系统常见的"一整列什么都有"：
     * `星期一第1-2节{1-16周}` / `周三5-6节` / `1-16周 周一 3-4节`
     *
     * 单独作为一个可映射字段而不是靠猜：猜错的代价是整门课的时间全错，
     * 而让用户指一下哪列是"时间"几乎没有成本。
     */
    COMPOSITE("时间（合并列）", false),
}

enum class IssueLevel { ERROR, WARNING }

/**
 * 导入行与本地已有课程时间冲突时怎么办。
 *
 * 冲突往往意味着**上一次导入就是错的**（导错文件、导错学期），
 * 所以"替换"必须是一等选项，而不是让用户先手动删课再重导。
 */
enum class ConflictPolicy(val label: String, val hint: String) {
    SKIP("跳过冲突行", "保留已有课程，冲突的行不导入"),
    REPLACE("替换旧课程", "删掉时间冲突的旧课，导入文件里的新课"),
    KEEP_BOTH("两者都保留", "旧课不动，冲突行照导 —— 课表上会叠在一起"),
}

data class ImportIssue(
    /** -1 表示整表级问题（如缺必需列） */
    val rowIndex: Int,
    val level: IssueLevel,
    val code: String,
    val message: String,
)

/** 解析出的原始表格（还没做字段映射） */
data class RawSheet(
    val headers: List<String>,
    val rows: List<List<String>>,
    /** 探测到的编码。CSV 中文乱码时这是第一条排查线索。 */
    val encoding: String,
    /** CSV / XLSX */
    val fileType: String,
)

/** 一行导入结果 */
data class ImportRowResult(
    val rowIndex: Int,
    val raw: List<String>,
    val courseName: String,
    val courseCode: String,
    val dayOfWeek: Int?,
    val periodStart: Int?,
    val periodEnd: Int?,
    val weekPattern: String,
    val weekNumbers: List<Int>?,
    val classroom: String?,
    val teacher: String?,
    val note: String?,
    val issues: List<ImportIssue>,
    /** 与文件内更早的一行重复，值为那一行的 rowIndex */
    val duplicateOf: Int?,
    /** 与本地已有课程时间冲突，值为该条目的 entryId */
    val conflictWith: String?,
    /** 与本地已有课程时间冲突的全部条目 entryId（替换模式要删的就是这些） */
    val conflictsWith: List<String> = emptyList(),
) {
    val hasError: Boolean get() = issues.any { it.level == IssueLevel.ERROR }
    val hasWarning: Boolean get() = issues.any { it.level == IssueLevel.WARNING }
}

/** 一次导入的完整方案：用户看的、以及据此写入的都是这个对象 */
data class ImportPlan(
    val sheet: RawSheet,
    val mapping: Map<ImportField, Int>,
    val rows: List<ImportRowResult>,
    val tableIssues: List<ImportIssue>,
) {
    val errorCount: Int get() = rows.count { it.hasError }
    val duplicateCount: Int get() = rows.count { it.duplicateOf != null }
    val conflictCount: Int get() = rows.count { it.conflictWith != null }

    /**
     * 默认导入哪些行。
     *
     * ERROR 一律跳过（宁可少导，不写脏数据）；
     * 重复与冲突默认也跳过，但用户可以在预览页显式保留。
     */
    val defaultImportable: List<ImportRowResult>
        get() = rows.filter { !it.hasError && it.duplicateOf == null && it.conflictWith == null }
}

/** 导入过程中的可预期失败（格式不支持 / 文件损坏等） */
class ImportException(
    val code: String,
    override val message: String,
) : Exception(message)
