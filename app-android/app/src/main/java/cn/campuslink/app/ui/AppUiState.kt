package cn.campuslink.app.ui

import cn.campuslink.app.data.SessionStore
import cn.campuslink.app.data.import.ConflictPolicy
import cn.campuslink.app.data.import.ImportField
import cn.campuslink.app.data.import.ImportPlan
import cn.campuslink.app.data.local.LocalEntry
import cn.campuslink.app.data.local.LocalOverride
import cn.campuslink.app.data.local.LocalTerm
import cn.campuslink.app.data.local.LocalTodo
import cn.campuslink.app.data.timetable.ConflictHit
import cn.campuslink.app.data.timetable.PeriodSchedule
import cn.campuslink.app.data.timetable.PeriodSchedules

/**
 * 界面状态的数据形状。
 *
 * ## 为什么单独一个文件
 *
 * 这些类型被十几个 Composable 引用，而它们本身没有任何行为 ——
 * 和 ViewModel 的动作逻辑放在一起时，读界面代码的人要翻过上千行
 * 才能确认"UiState 到底有哪些字段"。单独放一份，状态形状一眼可见，
 * 改字段时也不必碰 ViewModel。
 */
/** 用户角色视图 —— 与服务端 userState 一一对应，客户端不自行推导 */
/**
 * 用户身份。只有两档 —— 本项目的能力边界就是"能不能云同步"。
 *
 * - [GUEST]：未登录，数据只在本机
 * - [LOGGED_IN]：已登录，课表同步到云端
 */
enum class UserRole { GUEST, LOGGED_IN }

/** 打开课程编辑器的请求。[entry] 为 null 表示新增。 */
data class CourseEditorRequest(val entry: LocalEntry?)

/**
 * 界面上的账号展示名：只取 `@` 前的部分。
 *
 * 用户名注册时被补成 `xxx@users.campuslink.app`（Supabase 只认邮箱），
 * 但这个后缀是实现细节 —— 用户注册时填的是 `xxx`，界面上就该显示
 * `xxx`。真实邮箱注册的（`a@gmail.com`）显示 `a`，也就是登录名。
 */
internal fun accountDisplayName(account: String?): String? =
    account?.substringBefore('@')?.takeIf { it.isNotBlank() }

data class UiState(
    val role: UserRole = UserRole.GUEST,
    /**
     * 登录账号（Supabase 侧是邮箱；用户名注册时自动补 `@users.campuslink.app`）。
     *
     * **界面上只显示 `@` 前的部分**（注册时用的用户名），补全的邮箱域名
     * 对用户没有意义，展示出来只会让人困惑。早先这里还有一个可修改的
     * `nickname`，已按要求去掉 —— 显示名就是账号本身。
     */
    val account: String? = null,
    val termId: String = "TRM-2026F",
    val entries: List<LocalEntry> = emptyList(),
    /** 用户显式离线 —— 优先于网络状态 */
    val offlineManual: Boolean = false,
    val busy: Boolean = false,
    /**
     * 数据版本号。拉取落库后 +1，用于强制界面重组。
     *
     * Room 的 Flow 会在数据变化时 emit，但登录瞬间 UI 可能已经用
     * "本地默认学期（无开学日）"渲染过，不强制刷新就会停在引导页。
     */
    val dataVersion: Int = 0,
    /** 一次性提示消息（Snackbar） */
    val toast: String? = null,
    /** 导入流程状态；null 表示未在导入 */
    val importState: ImportUiState? = null,
    /** 登录/注册整屏流程；null 表示未打开 */
    val authScreen: AuthScreenMode? = null,
    /**
     * 课程编辑器；null = 未打开，entry = null 表示新增。
     *
     * 原来它是 TimetableScreen 里的局部状态，用弹窗呈现 ——
     * 弹窗装不下 7 个星期选项，而且窗口铺不到状态栏，
     * 顶部会留一条灰边。改成状态驱动的整屏路由后两个问题都消失。
     */
    val courseEditor: CourseEditorRequest? = null,

    /** 学期列表（本地） */
    val terms: List<LocalTerm> = emptyList(),
    /** 当前查看的周次 */
    val week: Int = 1,
    /** 单次课次的调课/停课记录（本地） */
    val overrides: List<LocalOverride> = emptyList(),
    /** 保存前的非阻断冲突提示；非 null 时界面弹提示，用户可选择仍然保存 */
    val pendingConflict: PendingConflict? = null,
    /** 调课/停课前的冲突提示。与 [pendingConflict] 分开：要落库的东西不同 */
    val pendingOverrideConflict: PendingOverrideConflict? = null,
    /** 提示用户补设开学日（没有它算不出"现在是第几周"） */
    val showStartDatePrompt: Boolean = false,

    /** 是否已经索要过通知权限（只问一次，见 [markNotifyAsked]） */
    val notifyPermissionAsked: Boolean = false,
    /**
     * 当前选用的作息时间表。null = 不显示上课时间。
     *
     * 课表里只有"第 3-4 节"，但学生真正要知道的是"我几点去上课"。
     */
    val schedule: PeriodSchedule? = null,
    /** 可选的全部作息表：内置 + 用户自建 */
    val allSchedules: List<PeriodSchedule> = PeriodSchedules.ALL,
    /** 全部待办（含已完成），排序由 DAO 保证 */
    val todos: List<LocalTodo> = emptyList(),
    /** 未完成待办数，用于课表页入口徽标 */

    /** 上课前是否把手机调成振动。默认关：改系统铃声有副作用，得用户自己开 */
    val muteOnClass: Boolean = false,
    /** 待办页是否打开（整屏流程，和导入向导一样不套在 Tab 里） */
    val todoScreenOpen: Boolean = false,
    /** 上课提醒开关 */
    /**
     * 上课提醒开关。
     *
     * 默认值必须与 [SessionStore] 的默认一致（false）。
     * 曾经这里写死 true 而存储层默认 false —— 界面显示"已开启"，
     * 实际存储是关的，于是**开关看着是开的但一个提醒都不会响**。
     * 这种不一致最难查：UI 没有任何异常，用户以为自己设好了。
     */
    val reminderEnabled: Boolean = false,
    /** 提前多少分钟提醒 */
    val reminderMinutes: Int = SessionStore.DEFAULT_REMINDER_MINUTES,
)

/**
 * 保存课程前的冲突提示。
 *
 * 冲突**只提示不阻断**（docs/02 FR-108）：排课本就有大量"看起来冲突但实际
 * 没问题"的情况（临时借用、教师轮换），工具没有资格替用户下结论。
 */
data class PendingConflict(
    val entry: LocalEntry,
    val conflicts: List<ConflictHit>,
)

/**
 * 调课/停课前的冲突提示。
 *
 * 与 [PendingConflict] 分开是因为落库的对象不同（这里是 [LocalOverride]），
 * 但提示语与"仍然保存"的语义完全一致 —— 同样**只提示、不阻断**（docs/02 FR-108）。
 */
data class PendingOverrideConflict(
    val override: LocalOverride,
    val conflicts: List<ConflictHit>,
)

/** 登录 / 注册 */
enum class AuthScreenMode { LOGIN, REGISTER }

/** 导入流程阶段 */
enum class ImportStage { SELECT, PARSING, PREVIEW, COMMITTING, DONE }

/**
 * 导入向导状态。
 *
 * `plan` 是**在本地算出来的**（见 `data/import/TimetableImport`）：
 * 课表本来就存在本机，导入是本地写操作，不该要求联网或登录。
 */
data class ImportUiState(
    val stage: ImportStage,
    val filename: String = "",
    val plan: ImportPlan? = null,
    /** 用户正在编辑的列映射（字段 → 列下标；缺失表示不导入） */
    val mapping: Map<ImportField, Int> = emptyMap(),
    /** 是否保留文件内重复行 */
    val keepDuplicates: Boolean = false,
    /** 与本地课表时间冲突的行怎么处理（跳过 / 替换旧课 / 两者都留） */
    val conflictPolicy: ConflictPolicy = ConflictPolicy.SKIP,

    /**
     * 导入前先清空当前学期的课表（"替换"而不是"追加"）。
     *
     * 不加这一项的话，重复导入同一份课表会让每一行都撞上"与已有课表冲突"
     * 而被跳过，结果一门也导不进去 —— 而用户重新导入的意图几乎总是
     * "用新的覆盖旧的"，不是"再叠加一份"。
     *
     * 默认**关**：清空课表是破坏性的，得由用户明确打开。
     */
    val replaceExisting: Boolean = false,

    /** 当前学期已有几门课。0 时不显示"替换"开关（没什么可替换的） */
    val entriesInTerm: Int = 0,

    /** 上课前是否把手机调成振动 */
    val result: ImportResult? = null,
    val error: String? = null,
)

/** 导入结果 */
data class ImportResult(
    val imported: Int,
    val skipped: Int,
    val duplicates: Int,
    val conflicts: Int,
    /** 替换模式下删掉的旧课数 */
    val replaced: Int = 0,
)
