package cn.campuslink.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.data.local.LocalTodo
import cn.campuslink.app.data.local.StudyCountdown
import cn.campuslink.app.ui.AppViewModel
import cn.campuslink.app.ui.LearnUiState
import cn.campuslink.app.ui.LearnViewModel
import cn.campuslink.app.ui.UiState
import cn.campuslink.app.ui.toEntity
import cn.campuslink.app.ui.theme.AppText
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.time.LocalDateTime
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import cn.campuslink.app.ui.theme.AppTextField
import cn.campuslink.app.ui.theme.AppDialog
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.School
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material.icons.rounded.DeleteOutline
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppButton
import cn.campuslink.app.ui.theme.AppButtonKind
import cn.campuslink.app.ui.theme.AppCard
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.pressableClick
import cn.campuslink.app.ui.theme.AppCollapsingHeader

/**
 * 待办事项。
 *
 * 课表回答"我什么时候有课"，但学生真正怕忘的往往是**课以外的事**：
 * 周三交实验报告、周五前交选课确认、下周一还书。这些目前只能记在脑子里，
 * 或者记在另一个 App 里 —— 而它们和课表是同一件事的两面。
 *
 * 所以这一页不做成"另一个清单 App"，而是**按日期组织**、和课表同源：
 * 分组就是今天 / 明天 / 本周，和课表的周次是同一套时间观。
 *
 * ## 学习通的作业也在这里
 *
 * 原来学习通作业/考试占着底部一个「学习」Tab，和「待办」各说各的：
 * 用户自己记的"周三交报告"在待办里，学习通抓到的"周三交报告"在另一个 Tab，
 * 同一件事看两遍，还得分清哪个是哪个。
 *
 * 现在合成一页：**学习通作业在上（横向时间轴，一屏三格），自己记的待办在下
 * （按今天/明天/本周分组）**。上下两层都是"要交的东西"，只是来源不同 ——
 * 上层是学习通替你抓的，下层是你自己写的。
 *
 * 两边的数据仍然是两张表、互不相通：学习通作业是它的投影，下次刷新就覆盖，
 * 混进你自己的待办反而会让"刷新后作业不见了"变成"我记的东西丢了"。
 */
@Composable
fun TodoScreen(
    vm: AppViewModel,
    state: UiState,
    learnVm: LearnViewModel,
    modifier: Modifier = Modifier,
    /** 整屏模式下的关闭回调；作为 Tab 内嵌时为 null，不显示关闭按钮 */
    onClose: (() -> Unit)? = null,
    /** 作业/考试详情里的「生成题库」：交给上层跳到刷题生成页 */
    onGenerateBank: (ChaoxingTask) -> Unit = {},
) {
    val learnState by learnVm.state.collectAsStateWithLifecycle()

    var editing by remember { mutableStateOf<LocalTodo?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var showDone by remember { mutableStateOf(false) }
    var showLogin by remember { mutableStateOf(false) }
    var detailTask by remember { mutableStateOf<ChaoxingTask?>(null) }
    // 打开某门课的「综合成绩」页
    var gradeCourse by remember { mutableStateOf<cn.campuslink.app.data.local.ChaoxingCourse?>(null) }
    // 已完成的学习通任务单独折叠：它是"回看"用的，不是"接下来要做什么"
    var showChaoxingDone by remember { mutableStateOf(false) }

    // 自定义倒计时的编辑。倒计时从"预置的考研/国考"改成"用户自己加"之后，
    // 这里就得有一个增删改的入口 —— 否则用户根本加不了自己的。
    var editingCountdown by remember { mutableStateOf<StudyCountdown?>(null) }
    var countdownEditorOpen by remember { mutableStateOf(false) }

    // 会话过期时自动进登录页，省掉用户再找一次入口
    LaunchedEffect(learnState.needLogin) {
        if (learnState.needLogin) showLogin = true
    }

    val today = LocalDate.now()
    val open = state.todos.filter { !it.done }
    val done = state.todos.filter { it.done }

    // 分组：按"这件事跟我还有多少关系"排，不是按日期大小排。
    // 用户打开待办第一眼要看到的是"今天还剩什么"。
    val groups = groupTodos(open, today)

    val listState = rememberLazyListState()

    // 滚动 → 折叠比例。用 derivedStateOf 而不是直接读偏移量：
    // 偏移量每帧都变，但真正需要重组的时机只有"跨过阈值"那一下。
    val headerCollapse by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) {
                1f
            } else {
                (listState.firstVisibleItemScrollOffset / 140f).coerceIn(0f, 1f)
            }
        }
    }

    // 待办总数：自己写的 + 学习通抓的。副标题报的是"还剩多少件事要交"，
    // 两边都算 —— 用户点进来是问"我还有什么没交"，不是"我手写了几条"
    // learnState.tasks 里已经只有未完成的了（DAO 的 observePending 就是按 pending 过滤的）
    val openTotal = open.size + learnState.tasks.size

    Box(modifier.fillMaxSize().background(AppColor.page())) {
    Column(Modifier.fillMaxSize().background(AppColor.page())) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(Tok.Space.sm),
        ) {
            // 顶栏放进列表第一项：随内容一起滚走，避免遮挡下方内容
            item(key = "todos-header") {
                AppCollapsingHeader(
                    title = "待办",
                    subtitle = when {
                        // 「都清完了」只在**确实做完过事**时才成立。
                        // 一条待办都没有时说「都清完了」与空态的「还没有待办」自相矛盾 ——
                        // 用户会以为数据丢了。
                        openTotal > 0 -> "还有 $openTotal 件没做"
                        state.todos.isNotEmpty() || learnState.doneTasks.isNotEmpty() -> "都清完了"
                        else -> "还没有待办"
                    },
                    // derivedStateOf：折叠比例只在**结果变化时**才触发重组。
                    // 直接在 composition 里读 firstVisibleItemScrollOffset，每滚动一像素
                    // 都会重算一次标题 —— 而它只影响一个 0~1 的比例值。
                    collapseFraction = headerCollapse,
                    actions = {
                        onClose?.let {
                            IconButton(onClick = it) {
                                Icon(Icons.Rounded.Close, contentDescription = "关闭待办")
                            }
                        }
                    },
                )
            }
            // 空态：学习通未登录（或没有数据）且个人待办为空 → 单张居中引导卡，避免多段小标题+空卡片堆砌
            val chaoxingEmpty = !learnState.loggedIn || (learnState.tasks.isEmpty() && learnState.doneTasks.isEmpty())
            if (state.todos.isEmpty() && chaoxingEmpty && !learnState.refreshing) {
                item(key = "empty-all") {
                    EmptyTodosAll(
                        loggedIn = learnState.loggedIn,
                        onAdd = { editing = null; editorOpen = true },
                        onLogin = { showLogin = true },
                    )
                }
            } else {
            // ---------------- 学习通作业 / 考试 ----------------
            item(key = "chaoxing-section") {
                ChaoxingSection(
                    onOpenCourseGrade = { name ->
                        gradeCourse = learnState.courses.firstOrNull { it.title == name }
                    },
                    state = learnState,
                    onLogin = { showLogin = true },
                    onRefresh = { learnVm.refresh(silent = false) },
                    onLogout = learnVm::logout,
                    onOpen = { task -> detailTask = task },
                    onAddCountdown = { editingCountdown = null; countdownEditorOpen = true },
                    onEditCountdown = { c -> editingCountdown = c; countdownEditorOpen = true },
                    onOpenTask = { task -> detailTask = task },
                )
            }

            // ---------------- 自己记的待办 ----------------
            if (state.todos.isEmpty()) {
                item(key = "empty-todos") {
                    EmptyTodos(onAdd = { editing = null; editorOpen = true })
                }
            } else {
                item(key = "my-todos-section") {
                    Row(
                        Modifier.fillMaxWidth().padding(start = Tok.Space.xs, end = Tok.Space.xs, top = Tok.Space.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("我的待办", style = Tok.TypeScale.callout.copy(fontWeight = FontWeight.SemiBold), color = AppText.primary(), modifier = Modifier.weight(1f))
                        Text(
                            "${open.size} 件待办",
                            style = Tok.TypeScale.caption,
                            color = AppText.tertiary(),
                        )
                    }
                }
                groups.forEach { (label, list) ->
                    item(key = "header-$label") { GroupHeader(label, list.size) }
                    item(key = "group-$label") {
                        TodoGroupCard(
                            todos = list,
                            onToggle = { vm.toggleTodo(it.todoId, !it.done) },
                            onClick = { editing = it; editorOpen = true },
                            onDelete = { vm.deleteTodo(it.todoId) },
                        )
                    }
                }
            }

            if (done.isNotEmpty()) {
                item(key = "done-header") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { showDone = !showDone }
                            .padding(vertical = Tok.Space.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            (if (showDone) "▾ " else "▸ ") + "已完成 ${done.size} 件",
                            style = Tok.TypeScale.micro,
                            color = AppText.secondary(),
                        )
                    }
                }
                if (showDone) {
                    item(key = "done-group") {
                        TodoGroupCard(
                            todos = done,
                            onToggle = { vm.toggleTodo(it.todoId, !it.done) },
                            onClick = { editing = it; editorOpen = true },
                            onDelete = { vm.deleteTodo(it.todoId) },
                        )
                    }
                }
            }

            // ---------------- 学习通的已完成 ----------------
            if (learnState.doneTasks.isNotEmpty()) {
                item(key = "chaoxing-done-header") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { showChaoxingDone = !showChaoxingDone }
                            .padding(vertical = Tok.Space.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            (if (showChaoxingDone) "▾ " else "▸ ") +
                                "学习通已完成 ${learnState.doneTasks.size} 件",
                            style = Tok.TypeScale.micro,
                            color = AppText.secondary(),
                        )
                    }
                }
                if (showChaoxingDone) {
                    items(
                        learnState.doneTasks.map { it.toEntity() },
                        key = { it.taskId },
                    ) { task ->
                        LearnDoneRow(task = task, onClick = { detailTask = task })
                    }
                }
            }
            } // else (非空态)
        }
    }

    // 新建按钮固定在右下角，和课表页的 FAB 位置一致。
    // 必须和上面的 Column 同级放在同一个 Box 里 ——
    // 之前写成两个并列的 fillMaxSize 兄弟节点，Box 被排到了 Column 下方，
    // 按钮就落到了屏幕中间
    // 空状态里已经有一个"新建待办"引导按钮了，右下角再来一个就是同一件事说两遍。
    // 有内容时才显示 FAB —— 那时列表是主角，需要一个随时可点的入口。
    if (state.todos.isNotEmpty() && !(learnState.tasks.isEmpty() && learnState.doneTasks.isEmpty() && !learnState.loggedIn)) {
    FloatingActionButton(
        onClick = { editing = null; editorOpen = true },
        modifier = Modifier
            .align(Alignment.BottomEnd)
            // 悬浮胶囊导航占位：FAB 抬高到胶囊上方，避免叠在导航上
            .padding(end = Tok.Space.lg, bottom = 104.dp),
        shape = androidx.compose.foundation.shape.CircleShape,
        containerColor = AppColor.accent(),
        contentColor = AppColor.onAccent(),
    ) {
        Icon(Icons.Rounded.Add, contentDescription = "新建待办", modifier = Modifier.size(26.dp))
    }
    }

    // 学习通登录页：整屏盖在待办之上
    if (showLogin) {
        ChaoxingLoginScreen(
            onLoggedIn = { cookie ->
                showLogin = false
                learnVm.onLoginSucceeded(cookie, null)
            },
            onBack = {
                showLogin = false
                learnVm.dismissLoginPrompt()
            },
        )
    }

    // 课程综合成绩：整屏盖在待办之上
    gradeCourse?.let { course ->
        BackHandler { gradeCourse = null }
        ChaoxingGradeScreen(
            courseId = course.courseId,
            classId = course.classId,
            cpi = course.cpi,
            courseName = course.title,
            onBack = { gradeCourse = null },
        )
    }

    // 作业 / 考试详情：整屏盖在待办之上
    detailTask?.let { task ->
        BackHandler { detailTask = null }
        ChaoxingTaskDetailScreen(
            task = task,
            onBack = { detailTask = null },
            onGenerateBank = {
                detailTask = null
                onGenerateBank(task)
            },
        )
    }
    }

    // 自定义倒计时的增删改
    if (countdownEditorOpen) {
        CountdownEditorDialog(
            initial = editingCountdown,
            onDismiss = { countdownEditorOpen = false },
            onSave = { c ->
                learnVm.saveCountdown(c)
                countdownEditorOpen = false
            },
            onDelete = editingCountdown?.let { t ->
                {
                    learnVm.deleteCountdown(t.id)
                    countdownEditorOpen = false
                }
            },
        )
    }

    if (editorOpen) {
        TodoEditorDialog(
            initial = editing,
            courses = state.entries.map { it.courseName }.distinct().sorted(),
            onDismiss = { editorOpen = false },
            onSave = { title, detail, due, time, priority, course, remind ->
                vm.saveTodo(
                    todoId = editing?.todoId,
                    title = title,
                    detail = detail,
                    dueDate = due,
                    dueTime = time,
                    priority = priority,
                    courseName = course,
                    remindMinutes = remind,
                )
                editorOpen = false
            },
            onDelete = editing?.let { t -> { vm.deleteTodo(t.todoId); editorOpen = false } },
        )
    }
}

/**
 * 把待办按"这件事跟我还有多少关系"分组。
 *
 * 抽成顶层函数是为了能单独测：分组规则里有"本周以周日收尾"这种
 * 容易写错的边界，写错了界面上不报错，只是待办跑到别的组里去 ——
 * 用户以为它不见了，其实是在下面。
 *
 * 返回空组会被去掉 —— 组标题出现一个"0"比不出现更让人以为漏了东西。
 */
internal fun groupTodos(
    open: List<LocalTodo>,
    today: LocalDate,
): List<Pair<String, List<LocalTodo>>> {
    // dueDate 可能带时间（"2026-11-06T00:00"），只按纯日期解析会失配，
    // 于是那条待办六个组都匹配不上 —— 用户看到的就是"我记的东西不见了"。
    fun dateOf(t: LocalTodo): LocalDate? {
        val raw = t.dueDate ?: return null
        runCatching { return LocalDate.parse(raw) }
        runCatching { return LocalDateTime.parse(raw).toLocalDate() }
        return null
    }

    val sunday = today.with(java.time.DayOfWeek.SUNDAY)
    return listOf(
        // 今天/明天也走 dateOf，别直接比字符串：
        // dueDate 存成 "2026-11-06T00:00" 这种带时间的 ISO 时，
        // 字符串相等会失配，那条待办就掉进下面的兜底组了。
        "今天" to open.filter { dateOf(it) == today },
        "明天" to open.filter { dateOf(it) == today.plusDays(1) },
        "本周" to open.filter { t ->
            val d = dateOf(t)
            d != null && d.isAfter(today.plusDays(1)) && d <= sunday
        },
        "以后" to open.filter { t ->
            val d = dateOf(t)
            d != null && d > sunday
        },
        // 过期单独一组：混在"今天"里会让人以为还来得及
        "已过期" to open.filter { t ->
            val d = dateOf(t)
            d != null && d.isBefore(today)
        },
        // 兜底：没有日期，或者日期根本认不出来（脏数据，比如"下周三"）。
        // 认不出来的绝不能让它从列表里消失 —— 归到"不限期"，至少用户还看得见它。
        "不限期" to open.filter { dateOf(it) == null },
    ).filter { it.second.isNotEmpty() }
}

/**
 * 学习通那一段。
 *
 * ## 三种状态，三种样子
 *
 * - 没登录：一条登录入口。**不占用整屏** —— 用户自己的待办照样能看，
 *   学习通只是多一个来源，不登录不该让这一页变成另一页。
 * - 登录了但没作业：一句说明 + 刷新。
 * - 有作业：横向时间轴（一屏三格）+ 倒计时。
 *
 * ## 为什么作业在上、自己记的在下
 *
 * 学习通的作业是硬截止 —— 不交就是挂科。自己记的待办多半是"想起来再做"。
 * 急的在前，符合用户扫一眼的顺序。
 */
@Composable
private fun ChaoxingSection(
    state: LearnUiState,
    onLogin: () -> Unit,
    onRefresh: () -> Unit,
    onLogout: () -> Unit,
    onOpen: (ChaoxingTask) -> Unit,
    /** 新增一个自定义倒计时 */
    onAddCountdown: () -> Unit,
    /** 编辑一个已有的自定义倒计时 */
    onEditCountdown: (StudyCountdown) -> Unit,
    /** 点开作业倒计时指向的那条作业详情 */
    onOpenTask: (ChaoxingTask) -> Unit,
    /** 点开某门课的官方综合成绩 */
    onOpenCourseGrade: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
        // 来源标题行：登录后右侧只放两个 36dp 紧凑圆形按钮（刷新 / 更多），
        // 不再用通栏文字按钮，「退出登录」收进更多菜单里
        var moreOpen by remember { mutableStateOf(false) }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = Tok.Space.xs, end = Tok.Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "学习通作业与考试",
                    style = Tok.TypeScale.callout.copy(fontWeight = FontWeight.SemiBold),
                    color = AppText.primary(),
                )
                if (state.loggedIn) {
                    Text(
                        if (state.tasks.isEmpty()) "已连接学习通 · 暂无待交" else "已连接学习通 · ${state.tasks.size} 项待交",
                        style = Tok.TypeScale.micro,
                        color = AppText.tertiary(),
                    )
                }
            }
            if (state.refreshing) {
                CircularProgressIndicator(
                    Modifier.size(Tok.Space.lg),
                    strokeWidth = Tok.Space.xxs,
                    color = AppColor.accent(),
                )
            } else if (state.loggedIn) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(AppColor.accentSubtle())
                        .pressableClick(onClick = onRefresh, pressedScale = 0.92f),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = "刷新学习通",
                        tint = AppColor.accent(),
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(Tok.Space.xs))
                Box {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .pressableClick(onClick = { moreOpen = true }, pressedScale = 0.92f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.MoreHoriz,
                            contentDescription = "学习通更多操作",
                            tint = AppText.secondary(),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("刷新学习通", style = Tok.TypeScale.body) },
                            leadingIcon = { Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(20.dp)) },
                            onClick = { moreOpen = false; onRefresh() },
                        )
                        DropdownMenuItem(
                            text = { Text("退出学习通登录", style = Tok.TypeScale.body, color = AppColor.danger()) },
                            leadingIcon = { Icon(Icons.Rounded.Logout, null, modifier = Modifier.size(20.dp), tint = AppColor.danger()) },
                            onClick = { moreOpen = false; onLogout() },
                        )
                    }
                }
            }
        }

        state.error?.let { msg ->
            LearnErrorBar(message = msg, onRetry = onRefresh)
            Spacer(Modifier.height(Tok.Space.xs))
        }

        // 倒计时：默认那块是**从待交作业派生的**（"最急的那份作业还剩多久"），
        // 旁边是用户自己加的倒计时。
        //
        // 放在登录判断**之前** —— 作业倒计时来自本地缓存的作业表，
        // 用户没登录学习通时也能看到上次抓到的作业还剩多久。
        val homeworkCountdown = remember(state.tasks) {
            nextHomeworkCountdown(state.tasks, LocalDateTime.now())
        }
        if (homeworkCountdown != null || state.countdowns.isNotEmpty()) {
            CountdownSection(
                homework = homeworkCountdown,
                customs = state.countdowns,
                onAdd = onAddCountdown,
                onEdit = onEditCountdown,
                onOpenHomework = { taskId ->
                    state.tasks.firstOrNull { it.taskId == taskId }
                        ?.let { onOpenTask(it.toEntity()) }
                },
            )
            Spacer(Modifier.height(Tok.Space.sm))
        }

        if (!state.loggedIn) {
            // 未登录学习通：竖向引导卡（图标 → 文案 → 通栏主按钮），不再是挤在一起的横条
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = Tok.Radii.lgShape,
                color = AppColor.surface(),
                border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.6f)),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = Tok.Space.lg, vertical = Tok.Space.lg),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(AppColor.accentSubtle()),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.School,
                            contentDescription = null,
                            tint = AppColor.accent(),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Spacer(Modifier.height(Tok.Space.md))
                    Text(
                        "同步学习通作业",
                        style = Tok.TypeScale.headline,
                        color = AppText.primary(),
                    )
                    Spacer(Modifier.height(Tok.Space.xs))
                    Text(
                        "登录后自动汇总作业、考试截止时间与课程分数",
                        style = Tok.TypeScale.callout,
                        color = AppText.secondary(),
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(Tok.Space.lg))
                    AppButton(
                        text = "登录学习通",
                        onClick = onLogin,
                        kind = AppButtonKind.Primary,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(Tok.Space.xs))
                    Text(
                        "只读取作业与成绩，不会修改学习通数据",
                        style = Tok.TypeScale.micro,
                        color = AppText.tertiary(),
                    )
                }
            }
            return@Column
        }

        // 空列表必须带上失败原因：门门课都抓失败时界面长得和"真的没作业"一模一样，
        // 用户会以为学习通里就是空的，永远不会去查登录态或接口。
        if (state.tasks.isEmpty() && !state.refreshing) {
            if (state.failedCourses.isNotEmpty()) {
                LearnErrorBar(
                    message = "${state.failedCourses.size} 门课没读出来：${
                        state.failedCourses.joinToString("、")
                    }",
                    onRetry = onRefresh,
                )
                Spacer(Modifier.height(Tok.Space.xs))
            }
            if (state.notOpenCourses.isNotEmpty()) {
                Text(
                    "${state.notOpenCourses.size} 门课还没开课，暂时没有作业",
                    style = Tok.TypeScale.caption,
                    color = AppText.tertiary(),
                )
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = Tok.Radii.lgShape,
                color = AppColor.surface(),
                border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.35f)),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(Tok.Space.lg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(AppColor.success().copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.TaskAlt, contentDescription = null, tint = AppColor.success(), modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(Tok.Space.md))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (state.doneTasks.isEmpty()) "学习通暂无待交作业" else "学习通的作业都交完了",
                            style = Tok.TypeScale.body.copy(fontWeight = FontWeight.SemiBold),
                            color = AppText.primary(),
                        )
                        Text(
                            if (state.refreshing) "正在同步中…" else "点右上角「刷新」重新读取学习通",
                            style = Tok.TypeScale.caption,
                            color = AppText.secondary(),
                        )
                    }
                }
            }
            return@Column
        }

        // 学习通作业 / 考试：保持原来的横向时间轴（用户明确要求不变）
        LearnTimelineStrip(
            tasks = state.tasks.map { it.toEntity() },
            onOpen = onOpen,
            horizontalPadding = 0.dp,
        )

        // 章节任务点：作业有截止时间能排在轴上，任务点没有 ——
        // 它回答的是另一个问题"这门课我还有多少没看"。
        if (state.chapters.isNotEmpty()) {
            Spacer(Modifier.height(Tok.Space.md))
            ChapterProgressSection(chapters = state.chapters)
        }

        // 课程成绩：按已批改的作业汇总，学习通 web 不提供官方总评
        if (state.doneTasks.any { it.score != null }) {
            Spacer(Modifier.height(Tok.Space.sm))
            CourseGradeSection(
                tasks = state.doneTasks,
                onOpenCourse = onOpenCourseGrade,
            )
        }

        if (state.failedCourses.isNotEmpty()) {
            Text(
                "${state.failedCourses.size} 门课获取失败：${state.failedCourses.joinToString("、")}",
                style = Tok.TypeScale.micro,
                color = AppColor.warning(),
                modifier = Modifier.padding(top = Tok.Space.xs),
            )
        }
        if (state.notOpenCourses.isNotEmpty()) {
            // 未开课不是错误：这些课本来就没有作业可抓，
            // 用 Warning 色只会让用户以为哪里坏了
            Text(
                "${state.notOpenCourses.size} 门课还没开课：${state.notOpenCourses.joinToString("、")}",
                style = Tok.TypeScale.micro,
                color = AppText.tertiary(),
                modifier = Modifier.padding(top = Tok.Space.xs),
            )
        }
        if (state.endedCourses.isNotEmpty()) {
            // 收起旧课要说一声：悄无声息地少几门课，用户会当成又抓漏了
            Text(
                "已结课的 ${state.endedCourses.size} 门课已收起：${state.endedCourses.joinToString("、")}",
                style = Tok.TypeScale.micro,
                color = AppText.tertiary(),
                modifier = Modifier.padding(top = Tok.Space.xs),
            )
        }
    }
}

/**
 * 左滑删除。
 *
 * 待办是"会不断被清掉"的列表，删除必须比"点进详情再点删除"更快 ——
 * 左滑一下就够了。右滑不做（完成用复选框，避免两个方向各对应一个动作，
 * 用户记不住哪边是哪个）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToDelete(
    modifier: Modifier = Modifier,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                onDelete()
                true
            } else {
                false
            }
        },
        positionalThreshold = { total -> total * 0.35f },
    )

    SwipeToDismissBox(
        state = state,
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(AppColor.danger().copy(alpha = 0.12f))
                    .padding(horizontal = Tok.Space.xl),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = "删除",
                    tint = AppColor.danger(),
                    modifier = Modifier.size(22.dp),
                )
            }
        },
    ) {
        content()
    }
}

@Composable
private fun GroupHeader(label: String, count: Int) {
    val accent = when (label) {
        "已过期" -> AppColor.danger()
        "今天" -> AppColor.accent()
        else -> AppText.tertiary()
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = Tok.Space.xs, end = Tok.Space.xs, top = Tok.Space.md, bottom = Tok.Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(12.dp)
                .background(accent, RoundedCornerShape(999.dp)),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold),
            color = if (label == "已过期") AppColor.danger() else if (label == "今天") AppColor.accent() else AppText.secondary(),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "$count",
            style = Tok.TypeScale.micro,
            color = AppText.tertiary(),
        )
    }
}

/**
 * 一组待办：一张干净的白色圆角卡片，里面用细分隔线逐行排列。
 *
 * 相比「每条一张带描边的小卡片」，整组共用一张卡片后列表不再满是边框，
 * 看起来像一本清单而不是一堆碎片。
 */
@Composable
private fun TodoGroupCard(
    todos: List<LocalTodo>,
    onToggle: (LocalTodo) -> Unit,
    onClick: (LocalTodo) -> Unit,
    onDelete: (LocalTodo) -> Unit,
) {
    Surface(
        shape = Tok.Radii.lgShape,
        color = AppColor.surface(),
        border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            todos.forEachIndexed { index, todo ->
                // key：按 todoId 跟踪行身份。滑动删除一行后，后面行的 SwipeToDismissBox 状态
                // 不会因为位置前移被错配到已滑走的状态上
                androidx.compose.runtime.key(todo.todoId) {
                    SwipeToDelete(onDelete = { onDelete(todo) }) {
                        TodoRow(
                            todo = todo,
                            onToggle = { onToggle(todo) },
                            onClick = { onClick(todo) },
                        )
                    }
                }
                if (index != todos.lastIndex) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 56.dp, end = Tok.Space.md)
                            .height(0.75.dp)
                            .background(AppColor.separator().copy(alpha = 0.6f)),
                    )
                }
            }
        }
    }
}

/**
 * 一条待办（v3 · 清单行）。
 *
 * 放在 [TodoGroupCard] 里使用：行本身不再套卡片，靠分隔线分行。
 * 左侧圆角方形勾选框（44dp 热区），中间标题 + 课程/时间一行，
 * 紧急/重要只靠勾选框颜色与标题前的小圆点提示，右侧一个轻箭头表示可点开编辑。
 */
@Composable
private fun TodoRow(
    todo: LocalTodo,
    onToggle: () -> Unit,
    onClick: () -> Unit,
) {
    val accent = when (todo.priority) {
        LocalTodo.PRIORITY_URGENT -> AppColor.danger()
        LocalTodo.PRIORITY_IMPORTANT -> AppColor.warning()
        else -> null
    }
    val checkShape = RoundedCornerShape(7.dp)

    Row(
        Modifier
            .fillMaxWidth()
            // 行本身要有实底：SwipeToDelete 的红色删除图层垫在后面，透明行会把红色透出来
            .background(AppColor.surface())
            .pressableClick(onClick = onClick, pressedScale = 0.995f)
            .padding(end = Tok.Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 勾选：44dp 热区
        Box(
            Modifier
                .size(Tok.Size.touch)
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(checkShape)
                    .border(
                        width = if (todo.done) 0.dp else 1.5.dp,
                        color = accent ?: AppText.tertiary().copy(alpha = 0.75f),
                        shape = checkShape,
                    )
                    .background(
                        if (todo.done) AppColor.accent() else Color.Transparent,
                        checkShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (todo.done) {
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = "已完成",
                        tint = AppColor.onAccent(),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        Column(
            Modifier
                .weight(1f)
                .padding(vertical = Tok.Space.sm + 2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (accent != null && !todo.done) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .background(accent, CircleShape),
                    )
                    Spacer(Modifier.width(Tok.Space.xs))
                }
                Text(
                    todo.title,
                    style = Tok.TypeScale.callout,
                    fontWeight = if (todo.priority > 0 && !todo.done) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (todo.done) AppText.tertiary() else AppText.primary(),
                    textDecoration = if (todo.done) TextDecoration.LineThrough else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val meta = buildList {
                todo.courseName?.takeIf { it.isNotBlank() }?.let { add(it) }
                todo.dueDate?.let { d ->
                    val date = runCatching { LocalDate.parse(d) }.getOrNull()
                    val today = LocalDate.now()
                    if (date != null && date != today && date != today.plusDays(1)) {
                        add(date.format(DateTimeFormatter.ofPattern("M月d日")))
                    }
                }
                todo.dueTime?.let { add(it) }
            }
            if (meta.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    meta.joinToString(" · "),
                    style = Tok.TypeScale.caption,
                    color = AppText.tertiary(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = "编辑待办",
            tint = AppText.tertiary().copy(alpha = 0.7f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun EmptyTodosAll(
    loggedIn: Boolean,
    onAdd: () -> Unit,
    onLogin: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = Tok.Space.xxl, bottom = Tok.Space.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = Tok.Radii.xlShape,
            color = AppColor.surface(),
            border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = Tok.Space.xl, vertical = Tok.Space.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(AppColor.accentSubtle()),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.TaskAlt,
                        contentDescription = null,
                        tint = AppColor.accent(),
                        modifier = Modifier.size(34.dp),
                    )
                }
                Spacer(Modifier.height(Tok.Space.lg))
                Text("暂无待办事项", style = Tok.TypeScale.title.copy(fontSize = 19.sp), color = AppText.primary())
                Spacer(Modifier.height(Tok.Space.sm))
                Text(
                    if (loggedIn) "学习通里暂时没有要交的作业，也可以自己记一条" else "记下作业、报告或生活琐事，或登录学习通自动同步作业",
                    style = Tok.TypeScale.callout,
                    color = AppText.secondary(),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(Tok.Space.xl))
                AppButton(
                    text = "＋ 新建一条待办",
                    onClick = onAdd,
                    modifier = Modifier.fillMaxWidth(),
                    kind = AppButtonKind.Primary,
                )
                if (!loggedIn) {
                    Spacer(Modifier.height(Tok.Space.sm))
                    AppButton(
                        text = "登录学习通同步作业",
                        onClick = onLogin,
                        modifier = Modifier.fillMaxWidth(),
                        kind = AppButtonKind.Secondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyTodos(onAdd: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = Tok.Space.md, bottom = Tok.Space.md),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Tok.Space.xs, vertical = Tok.Space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("我的待办", style = Tok.TypeScale.callout.copy(fontWeight = FontWeight.SemiBold), color = AppText.primary())
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = Tok.Radii.lgShape,
            color = AppColor.surface(),
            border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.35f)),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Tok.Space.xl, vertical = Tok.Space.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(68.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(AppColor.success().copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.TaskAlt,
                        contentDescription = null,
                        tint = AppColor.success(),
                        modifier = Modifier.size(34.dp),
                    )
                }
                Spacer(Modifier.height(Tok.Space.lg))
                Text("今天还没有待办事项", style = Tok.TypeScale.title.copy(fontSize = 18.sp), color = AppText.primary())
                Spacer(Modifier.height(Tok.Space.sm))
                Text(
                    "记下作业、报告或生活琐事，支持提醒并显示在课表上",
                    style = Tok.TypeScale.callout,
                    color = AppText.secondary(),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(Tok.Space.xl))
                AppButton(
                    text = "＋ 新建一条待办",
                    onClick = onAdd,
                    modifier = Modifier.fillMaxWidth(),
                    kind = AppButtonKind.Primary,
                )
            }
        }
    }
}

/**
 * 待办编辑器。
 *
 * 日期给了"今天 / 明天 / 本周末"三个快捷入口 ——
 * 待办的截止日期绝大多数就落在这三档，每次翻日历是浪费。
 */
/**
 * 日期 + 时刻选择器（自定义滚轮）。
 *
 * ## 为什么不用 Material3 原生的 DatePicker / TimePicker
 *
 * 它们对"选个截止时间"这件事来说都太重了：日历要理解月份、翻页，
 * 在 30 个格子里找一天；时钟表盘要拖指针，还得在"小时/分钟"之间切换。
 * 用户的原话是"看着有点复杂"。
 *
 * 三列滚轮是手机用户最熟的形式（选闹钟就是这样），一屏搞定：
 * 左列选哪天、中间选几点、右边选几分，上下滑就完了。
 *
 * ## 为什么左列不写"周几"就够
 *
 * 写成「今天 16」「明天 17」「周六 18」，用户不用自己算 10月17日是周几 ——
 * 也不需要额外给"今天/明天"的快捷按钮。
 */
@Composable
internal fun DateTimeWheelsDialog(
    initial: LocalDateTime?,
    onDismiss: () -> Unit,
    onConfirm: (LocalDateTime) -> Unit,
) {
    val today = LocalDate.now()
    // 没选过时默认"一小时后"：比"现在"多一点余地，
    // 也比"明天 0 点"更接近真实使用场景
    val base = initial ?: LocalDateTime.now().plusHours(1).withSecond(0).withNano(0)

    val dates = remember(today) { (0 until 60).map { today.plusDays(it.toLong()) } }
    var dateIndex by remember { mutableIntStateOf(dates.indexOf(base.toLocalDate()).coerceAtLeast(0)) }
    var hour by remember { mutableIntStateOf(base.hour) }
    var minute by remember { mutableIntStateOf(base.minute) }

    val picked = dates[dateIndex.coerceIn(dates.indices)]
    val weekdayNames = listOf("一", "二", "三", "四", "五", "六", "日")

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = AppColor.surface(),
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(Tok.Space.lg)) {
                Text(
                    "选择时间",
                    style = Tok.TypeScale.headline,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(Tok.Space.md))

                // 汇总放在最上面：用户滑的时候一眼能确认选到哪儿了
                Text(
                    buildString {
                        append(picked.format(DateTimeFormatter.ofPattern("M月d日")))
                        append(" 周").append(weekdayNames[picked.dayOfWeek.value - 1])
                        append("  ")
                        append("%02d:%02d".format(hour, minute))
                    },
                    style = Tok.TypeScale.title,
                    fontWeight = FontWeight.SemiBold,
                    color = AppColor.accent(),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Tok.Space.md))

                // 三列滚轮
                Box(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth()) {
                        Wheel(
                            items = dates.map { d ->
                                val diff = ChronoUnit.DAYS.between(today, d).toInt()
                                val day = d.dayOfMonth
                                when (diff) {
                                    0 -> "今天 $day"
                                    1 -> "明天 $day"
                                    2 -> "后天 $day"
                                    else -> "周${weekdayNames[d.dayOfWeek.value - 1]} $day"
                                }
                            },
                            selected = dateIndex,
                            onSelect = { dateIndex = it },
                            modifier = Modifier.weight(1.5f),
                        )
                        Wheel(
                            items = (0..23).map { "%02d".format(it) },
                            selected = hour,
                            onSelect = { hour = it },
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            ":",
                            style = Tok.TypeScale.headline,
                            fontWeight = FontWeight.SemiBold,
                            color = AppText.secondary(),
                            modifier = Modifier
                                .align(Alignment.CenterVertically)
                                .padding(bottom = Tok.Space.xxs),
                        )
                        Wheel(
                            items = (0..59).map { "%02d".format(it) },
                            selected = minute,
                            onSelect = { minute = it },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    // 中间那条高亮带：告诉用户"对齐到这儿就是选中的"
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth()
                            .height(WHEEL_ITEM_HEIGHT)
                            .background(
                                AppColor.accent().copy(alpha = 0.08f),
                                RoundedCornerShape(10.dp),
                            ),
                    )
                }

                Spacer(Modifier.height(Tok.Space.md))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    AppButton(text = "取消", onClick = onDismiss, kind = AppButtonKind.Text)
                    Spacer(Modifier.width(Tok.Space.xs))
                    AppButton(
                        text = "确定",
                        onClick = {
                            onConfirm(LocalDateTime.of(picked, LocalTime.of(hour, minute)))
                        },
                        kind = AppButtonKind.Text,
                    )
                }
            }
        }
    }
}

private val WHEEL_ITEM_HEIGHT = 40.dp

/**
 * 单列滚轮。
 *
 * 用 LazyColumn + 上下留白把中间一项顶到正中间；
 * 滚动停下后吸附到最近的一项 —— 不吸附的话用户可能停在第 2 和第 3 项之间，
 * 看上去选了哪个都不对。
 */
@Composable
private fun Wheel(
    items: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeSelected = selected.coerceIn(0, items.lastIndex.coerceAtLeast(0))
    val state = rememberLazyListState(initialFirstVisibleItemIndex = safeSelected)
    val itemHeightPx = with(LocalDensity.current) { WHEEL_ITEM_HEIGHT.toPx() }

    // 外部值变化（比如点选）时把列表滚过去
    LaunchedEffect(safeSelected) {
        if (state.firstVisibleItemIndex != safeSelected) {
            state.animateScrollToItem(safeSelected)
        }
    }

    // 停止滚动后吸附
    LaunchedEffect(state.isScrollInProgress) {
        if (state.isScrollInProgress) return@LaunchedEffect
        val target = if (state.firstVisibleItemScrollOffset > itemHeightPx / 2) {
            state.firstVisibleItemIndex + 1
        } else {
            state.firstVisibleItemIndex
        }.coerceIn(0, items.lastIndex)
        if (target != selected) onSelect(target)
        state.animateScrollToItem(target)
    }

    LazyColumn(
        state = state,
        modifier = modifier.height(WHEEL_ITEM_HEIGHT * 5),
        horizontalAlignment = Alignment.CenterHorizontally,
        // 上下各留两格，中间那格正好在正中间
        contentPadding = PaddingValues(vertical = WHEEL_ITEM_HEIGHT * 2),
    ) {
        itemsIndexed(items) { i, label ->
            val isSelected = i == safeSelected
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(WHEEL_ITEM_HEIGHT)
                    .clickable { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = if (isSelected) {
                        Tok.TypeScale.headline
                    } else {
                        Tok.TypeScale.callout
                    },
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) {
                        AppColor.accent()
                    } else {
                        AppText.tertiary()
                    },
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TodoEditorDialog(
    initial: LocalTodo?,
    courses: List<String>,
    onDismiss: () -> Unit,
    onSave: (
        title: String, detail: String?, due: String?, time: String?,
        priority: Int, course: String?, remind: Int?,
    ) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var title by remember { mutableStateOf(initial?.title.orEmpty()) }
    var detail by remember { mutableStateOf(initial?.detail.orEmpty()) }
    var due by remember { mutableStateOf(initial?.dueDate) }
    var time by remember { mutableStateOf(initial?.dueTime.orEmpty()) }
    var priority by remember { mutableIntStateOf(initial?.priority ?: 0) }
    var course by remember { mutableStateOf(initial?.courseName) }
    var remind by remember { mutableStateOf(initial?.remindMinutes) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showDateTimePicker by remember { mutableStateOf(false) }

    val fmt = DateTimeFormatter.ofPattern("M月d日")
    val weekdayNames = listOf("一", "二", "三", "四", "五", "六", "日")

    // 已选时间的一句话描述（含星期，用户不用自己算 10月17日是周几）
    val dueText = due?.let { d ->
        val date = runCatching { LocalDate.parse(d) }.getOrNull()
        buildString {
            append(date?.format(fmt) ?: d)
            date?.let { append(" 周").append(weekdayNames[it.dayOfWeek.value - 1]) }
            if (time.isNotBlank()) append(" ").append(time)
        }
    }

    // 日期 + 时刻一个对话框选完。
    //
    // 之前是两个入口（"选日期…"/"选时刻…"）+ 两排快捷选项，看着灵活，
    // 实际是让用户在两处各做一次决定 —— 而它们本来就是同一件事。
    if (showDateTimePicker) {
        // 编辑已有待办时带上原值；新建时交给对话框用"一小时后"作默认
        val initialDt = due?.let { d ->
            runCatching { LocalDate.parse(d) }.getOrNull()
        }?.let { date ->
            val t = TimeFormat.parse(time)?.let { LocalTime.of(it.first, it.second) }
                ?: LocalTime.of(18, 0)
            LocalDateTime.of(date, t)
        }
        DateTimeWheelsDialog(
            initial = initialDt,
            onDismiss = { showDateTimePicker = false },
            onConfirm = { dt ->
                due = dt.toLocalDate().toString()
                time = "%02d:%02d".format(dt.hour, dt.minute)
                showDateTimePicker = false
            },
        )
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建待办" else "编辑待办") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AppTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("要做什么") },
                    placeholder = { Text("如：交数据结构实验报告") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Tok.Space.md))

                // 就一个入口：点一下，选日期和时间，完了。
                //
                // 之前铺了"今天/明天/本周末/不限期"+"早上/中午/晚上/睡前"
                // 两排选项，反而让人要多看两眼才知道点哪个 ——
                // 而"10月17日 周六 22:11"本身就说明了是明天，不需要用户去选"明天"。
                Text("什么时候", style = Tok.TypeScale.micro, color = AppText.secondary())
                Spacer(Modifier.height(Tok.Space.xs))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(Tok.Radii.mdShape)
                        .background(AppColor.surface().copy(alpha = 0.45f))
                        .clickable { showDateTimePicker = true }
                        .padding(horizontal = Tok.Space.md, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        dueText ?: "选择日期和时间",
                        style = Tok.TypeScale.callout,
                        color = if (dueText != null) {
                            AppText.primary()
                        } else {
                            AppText.tertiary()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (dueText != null) {
                        Text(
                            "清除",
                            style = Tok.TypeScale.micro,
                            color = AppColor.accent(),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { due = null; time = "" }
                                .padding(horizontal = Tok.Space.sm, vertical = Tok.Space.xs),
                        )
                    }
                }

                // 「要紧程度」已去掉：三个档位看着不多，但学生记待办时
                // 很少真的去想"这算重要还是紧急"，多半随手选"普通" ——
                // 一个大家都用默认值的字段，只是多占一行。
                // 数据库字段保留，编辑旧数据时原值照常传回，不丢信息。

                if (courses.isNotEmpty()) {
                    Spacer(Modifier.height(Tok.Space.md))
                    Text("关联课程（可选）", style = Tok.TypeScale.micro, color = AppText.secondary())
                    Spacer(Modifier.height(Tok.Space.xs))
                    ChipRow(
                        options = listOf<Pair<String?, String>>(null to "不关联") +
                            courses.map { it as String? to it },
                        selected = course,
                        onSelect = { course = it },
                    )
                }

                Spacer(Modifier.height(Tok.Space.md))
                Text("提醒", style = Tok.TypeScale.micro, color = AppText.secondary())
                Spacer(Modifier.height(Tok.Space.xs))
                ChipRow(
                    options = listOf<Pair<Int?, String>>(
                        null to "不提醒",
                        10 to "提前 10 分钟",
                        30 to "提前 30 分钟",
                        60 to "提前 1 小时",
                        1440 to "提前一天",
                    ),
                    selected = remind,
                    onSelect = { remind = it },
                )

                Spacer(Modifier.height(Tok.Space.md))
                AppTextField(
                    value = detail,
                    onValueChange = { detail = it },
                    label = { Text("备注（可选）") },
                    // 用明确高度而不是 minLines：实测 TextField 的 minLines
                    // 在当前 Material3 版本里没把空输入框撑开，
                    // 结果备注框只有一行高，写不了几行
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 108.dp),
                )

                if (onDelete != null) {
                    Spacer(Modifier.height(Tok.Space.sm))
                    AppButton(
                        text = "删除这条待办",
                        kind = AppButtonKind.Danger,
                        onClick = { confirmDelete = true },
                    )
                }
            }
        },
        confirmButton = {
            AppButton(
            text = "保存",
            onClick = {
                    onSave(
                        title.trim(),
                        detail.ifBlank { null },
                        due,
                        time.ifBlank { null },
                        priority,
                        course,
                        remind,
                    )
                },
                enabled = title.isNotBlank() &&
                    // 时刻现在只能从选择器来，格式一定合法；
                    // 保留这个判断是为了兼容编辑历史数据
                    (time.isBlank() || TimeFormat.parse(time) != null),
            kind = AppButtonKind.Text,
        )
        },
        dismissButton = { AppButton(text = "取消", onClick = onDismiss, kind = AppButtonKind.Text) },
    )

    if (confirmDelete) {
        AppDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除这条待办？") },
            text = { Text("删除后无法恢复。") },
            confirmButton = {
                AppButton(
                    text = "删除",
                    kind = AppButtonKind.Danger,
                    onClick = {
                        confirmDelete = false
                        onDelete?.invoke()
                    },
                )
            },
            dismissButton = {
                AppButton(text = "取消", onClick = { confirmDelete = false }, kind = AppButtonKind.Text)
            },
        )
    }
}
