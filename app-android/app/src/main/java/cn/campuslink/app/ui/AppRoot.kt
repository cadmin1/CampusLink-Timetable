package cn.campuslink.app.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.draw.shadow
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import cn.campuslink.app.CampusLinkApp
import cn.campuslink.app.ui.navigation.AppBottomBar
import cn.campuslink.app.ui.navigation.Routes
import cn.campuslink.app.ui.screens.AuthScreen
import cn.campuslink.app.ui.screens.AccountScreen
import cn.campuslink.app.ui.screens.ImportScreen
import cn.campuslink.app.ui.screens.MineScreen
import cn.campuslink.app.ui.screens.ReminderScreen
import cn.campuslink.app.ui.screens.TimetableScreen
import cn.campuslink.app.ui.screens.TodoScreen
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.AppTransitions
import cn.campuslink.app.ui.theme.ProvideMotionPreferences

/**
 * 应用根。
 *
 * ## 结构
 *
 * ```
 * NavHost
 * ├── timetable / todos / mine                       ← 一级 Tab（带底部导航）
 * └── import / auth / course-editor / reminder        ← 二级整屏流程（无底部导航）
 * ```
 *
 * 一级页各自套一层 [TabScaffold]，二级页直接铺满 ——
 * 这样二级页不会被底部导航的内边距挤到，也不需要在这里判断"要不要显示底栏"。
 *
 * ## 状态与路由的分工
 *
 * 业务状态（导入进度、登录模式）仍由 [AppViewModel] 持有，
 * 路由只负责"显示哪一屏"。两者用 [SyncRouteWithState] 单向同步：
 * 状态变了就导航，状态被清空就回退。系统返回键由各二级页的 [BackHandler]
 * 先接管（清状态），避免"路由退了但状态还在"导致又被推回去。
 */
@Composable
fun AppRoot(app: CampusLinkApp) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    val vm: AppViewModel = viewModel(factory = AppViewModel.factory(app))
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    // 刷题模块状态容器：**Activity 作用域**，所有刷题页面共享同一个实例。
    // 如果每个 NavHost destination 各自 viewModel()，会得到不同实例 ——
    // 首页 startPractice 写进 A，练习页读 B 的 practice 永远为 null。
    val quizVm: QuizViewModel = viewModel(factory = QuizViewModel.factory(app))

    // ---------------- 全局提示（toast） ----------------
    //
    // 用顶部悬浮胶囊，不用 Material 的底部 Snackbar。
    // 原因：Snackbar 固定在屏幕底部，正好压住底部导航和"保存/导入"这类
    // 主按钮 —— 用户刚点完保存，提示条就盖住下一个要点的位置（实测反馈）。
    // 顶部胶囊不拦点击、2 秒自动消失，看完就没了。
    var toastText by remember { mutableStateOf<String?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }
    LaunchedEffect(uiState.toast) {
        val msg = uiState.toast ?: return@LaunchedEffect
        toastText = msg
        toastSeq++
        vm.consumeToast()
    }
    // 自动收起：同一条消息 2.2 秒后消失，新消息会把计时重新拉满
    LaunchedEffect(toastSeq) {
        if (toastText == null) return@LaunchedEffect
        delay(2200)
        toastText = null
    }

    val nav = rememberNavController()
    val backStackEntry by nav.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    ProvideMotionPreferences {
        Column(Modifier.fillMaxSize()) {
            // 上次崩溃的日志。只在真的有崩溃时出现，用户关掉就不再显示 ——
            // 这条横幅的作用是"把堆栈交到能提供它的人手里"。
            var crashLog by remember {
                mutableStateOf(runCatching { cn.campuslink.app.CrashLog.last() }.getOrNull())
            }
            crashLog?.let { log ->
                CrashBanner(
                    log = log,
                    onDismiss = {
                        cn.campuslink.app.CrashLog.clear()
                        crashLog = null
                    },
                )
            }

            Box(Modifier.weight(1f)) {
                AppNavGraph(nav = nav, vm = vm, uiState = uiState, currentRoute = currentRoute, app = app, quizVm = quizVm)

                // 刷题提示：同一条中央浮层，避免两个提示同时叠在一起
                val quizState by quizVm.state.collectAsStateWithLifecycle()
                LaunchedEffect(quizState.toast) {
                    val msg = quizState.toast ?: return@LaunchedEffect
                    toastText = msg
                    toastSeq++
                    quizVm.consumeToast()
                }

                // 全局提示条。
                //
                // ViewModel 里 20 多处 `toast = "..."` 之前**从来没有被消费过** ——
                // 字段写着 Snackbar，UI 层却没有对应的展示，"已保存""已同步 N 项"
                // "登录后才能同步"全部静默，用户做完一个操作得不到任何反馈。
                //
                // LaunchedEffect 的 key 是 toast 字符串本身：
                // 同一条消息不会重复弹，新消息（哪怕内容相同）也会触发。
                // 弹出式提示：屏幕中央的浮动卡片。
                //
                // 原来是底部 Snackbar，正好压住底部导航和"保存/确认"这类
                // 主按钮 —— 用户刚点完保存，下一条要点的地方就被挡住。
                // 移到中央后：不挡底部操作区，2.2 秒自动消失，且不拦截触摸
                // （提示只是告知，不该抢走点击）。
                FloatingToast(
                    text = toastText,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 44.dp),
                )
            }
        }
    }

    // ---------------- 首次启动索要通知权限 ----------------
    //
    // 用户装这个 App 就是为了收到上课提醒，而"给了权限"和"提醒能用"之间
    // 还隔着开关、排期好几步 —— 让用户自己去发现太费劲。
    // **只问一次**：每次启动都弹，用户会烦而且多半点拒绝。
    //
    // 等 ON_RESUME 才弹：冷启动时 LaunchedEffect 跑得比 Activity 生命周期还早，
    // 这时弹系统权限对话框，部分 ROM 会抛 Window 异常导致进程崩溃（闪回桌面）。
    // 回到前台补一次同步：另一台设备上的改动，切回来就能看到
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) vm.onAppForeground()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        vm.setReminderEnabled(granted)
        vm.markNotifyAsked()
    }
    val permissionRequested = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    DisposableEffect(uiState.entries.size, uiState.notifyPermissionAsked) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event != androidx.lifecycle.Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            if (permissionRequested.getAndSet(true)) return@LifecycleEventObserver
            if (uiState.notifyPermissionAsked) return@LifecycleEventObserver
            if (uiState.entries.isEmpty()) return@LifecycleEventObserver
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@LifecycleEventObserver

            val already = ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (already) {
                vm.setReminderEnabled(true)
                vm.markNotifyAsked()
            } else {
                notifyLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

@Composable
private fun AppNavGraph(
    nav: NavHostController,
    vm: AppViewModel,
    uiState: UiState,
    currentRoute: String?,
    app: CampusLinkApp,
    quizVm: QuizViewModel,
) {
    // 课表页里的"全部"/"记个待办"要能跳到待办 Tab
    LaunchedEffect(uiState.todoScreenOpen) {
        if (uiState.todoScreenOpen) {
            vm.closeTodos()
            nav.navigateToTab(Routes.TODOS)
        }
    }

    // 业务状态 → 路由
    SyncRouteWithState(nav = nav, uiState = uiState, currentRoute = currentRoute)

    // 转场 lambda 不是 Composable 上下文，标志在这里读好再传进去
    val reduceMotion = cn.campuslink.app.ui.theme.LocalReduceMotion.current
    // Tab 之间是"同层切换"，没有方向 —— 用 fade-through；
    // 进二级页是"叠了一层"，有方向 —— 用水平位移。
    // 用一个 lambda 同时判断两端，避免给每个路由重复写转场。
    // 待办 Tab 的小圆点：只要还有未完成的个人待办就亮
    val hasTodoDot = uiState.todos.any { !it.done }
    fun bothTabs(a: androidx.navigation.NavBackStackEntry?, b: androidx.navigation.NavBackStackEntry?): Boolean =
        Routes.isTab(a?.destination?.route) && Routes.isTab(b?.destination?.route)

    // 二级 composable 的 lambda 不捕获外层形参，先在这里留一份引用
    val appCapture: CampusLinkApp = app
    NavHost(
        navController = nav,
        startDestination = Routes.TIMETABLE,
        enterTransition = {
            if (bothTabs(initialState, targetState)) {
                AppTransitions.tabEnter(reduceMotion)
            } else {
                AppTransitions.pushEnter(reduceMotion)
            }
        },
        exitTransition = {
            if (bothTabs(initialState, targetState)) {
                AppTransitions.tabExit(reduceMotion)
            } else {
                AppTransitions.pushExit(reduceMotion)
            }
        },
        popEnterTransition = { AppTransitions.popEnter(reduceMotion) },
        popExitTransition = { AppTransitions.popExit(reduceMotion) },
    ) {
        composable(Routes.TIMETABLE) {
            TabScaffold(currentRoute, nav, hasTodoDot) { padding ->
                TimetableScreen(vm, uiState, Modifier.padding(padding).tabContentInsets())
            }
        }
        composable(Routes.TODOS) {
            TabScaffold(currentRoute, nav, hasTodoDot) { padding ->
                // 学习通的作业/考试和用户自己记的待办在同一页：
                // 上层是学习通抓的（横向时间轴），下层是自己写的（按日期分组）。
                val learnVm: LearnViewModel = viewModel(factory = LearnViewModel.factory(appCapture))
                TodoScreen(
                    vm = vm,
                    state = uiState,
                    learnVm = learnVm,
                    modifier = Modifier.padding(padding).tabContentInsets(),
                    onClose = null,
                    onGenerateBank = { task ->
                        quizVm.requestGenerateFor(task)
                        nav.navigate(Routes.QUIZ_CHAOXING_GENERATE) { launchSingleTop = true }
                    },
                )
            }
        }
        composable(Routes.MINE) {
            TabScaffold(currentRoute, nav, hasTodoDot) { padding ->
                MineScreen(
                    vm = vm,
                    state = uiState,
                    modifier = Modifier.padding(padding).tabContentInsets(),
                    onOpenReminder = { nav.navigate(Routes.REMINDER) { launchSingleTop = true } },
                    onOpenAccount = { nav.navigate(Routes.ACCOUNT) { launchSingleTop = true } },
                )
            }
        }
        composable(Routes.QUIZ) {
            TabScaffold(currentRoute, nav, hasTodoDot) { padding ->
                // 登录态变化时把云端刷题数据拉下来（换设备登录后的恢复）
                LaunchedEffect(uiState.role, uiState.account) {
                    if (uiState.role == UserRole.LOGGED_IN) quizVm.onLoginPull()
                }
                cn.campuslink.app.ui.screens.QuizHomeScreen(
                    vm = quizVm,
                    modifier = Modifier.padding(padding),
                    onOpenBank = { bankId ->
                        nav.navigate("${Routes.QUIZ_BANK}/$bankId") { launchSingleTop = true }
                    },
                    onOpenImport = { bankId ->
                        nav.navigate("${Routes.QUIZ_IMPORT}/$bankId") { launchSingleTop = true }
                    },
                    onOpenWrongBook = { nav.navigate(Routes.QUIZ_WRONG) { launchSingleTop = true } },
                    onOpenPublicBanks = { nav.navigate(Routes.QUIZ_PUBLIC) { launchSingleTop = true } },
                    onOpenStudy = { bankId ->
                        quizVm.startStudy(bankId)
                        nav.navigate(Routes.QUIZ_STUDY) { launchSingleTop = true }
                    },
                    onResumePractice = {
                        quizVm.resumePractice { ok ->
                            if (ok) nav.navigate(Routes.QUIZ_PRACTICE) { launchSingleTop = true }
                        }
                    },
                    onStartPractice = { bankId, mode ->
                        quizVm.startPractice(bankId, mode) { ok ->
                            if (ok) {
                                nav.navigate(Routes.QUIZ_PRACTICE) { launchSingleTop = true }
                            }
                        }
                    },
                    onOpenChaoxingGenerate = {
                        quizVm.resetGenerateState()
                        nav.navigate(Routes.QUIZ_CHAOXING_GENERATE) { launchSingleTop = true }
                    },
                )
            }
        }

        // ---------------- 二级整屏流程 ----------------
        composable(Routes.IMPORT) {
            val state = uiState.importState
            if (state == null) {
                // 状态已清空：**什么都不做**，等 SyncRouteWithState 统一回退。
                // 这里再 pop 一次会变成"双 pop"，把课表也弹掉 ——
                // 表现就是按一下返回直接退回桌面。
                Unit
            } else {
                BackHandler { vm.dismissImport() }
                ImportScreen(vm = vm, state = state, onClose = vm::dismissImport)
            }
        }
        composable(Routes.AUTH) {
            val mode = uiState.authScreen
            if (mode == null) {
                Unit
            } else {
                BackHandler { vm.closeAuth() }
                AuthScreen(vm = vm, state = uiState, mode = mode, onClose = vm::closeAuth)
            }
        }
        composable(Routes.COURSE_EDITOR) {
            val req = uiState.courseEditor
            if (req == null) {
                Unit
            } else {
                BackHandler { vm.closeCourseEditor() }
                cn.campuslink.app.ui.screens.CourseEditorScreen(
                    initial = req.entry,
                    termId = uiState.termId,
                    onClose = vm::closeCourseEditor,
                    onSave = { entry ->
                        vm.saveCourse(entry)
                        vm.closeCourseEditor()
                    },
                )
            }
        }
        composable(Routes.REMINDER) {
            ReminderScreen(
                vm = vm,
                state = uiState,
                onBack = { nav.popBackStack() },
            )
        }
        composable(Routes.ACCOUNT) {
            AccountScreen(
                vm = vm,
                state = uiState,
                onBack = { nav.popBackStack() },
            )
        }

        // ---------------- 刷题二级页 ----------------
        composable(
            route = "${Routes.QUIZ_BANK}/{bankId}",
            arguments = listOf(androidx.navigation.navArgument("bankId") { type = androidx.navigation.NavType.StringType }),
        ) { entry ->
            val bankId = entry.arguments?.getString("bankId").orEmpty()
            cn.campuslink.app.ui.screens.QuizBankDetailScreen(
                vm = quizVm,
                bankId = bankId,
                onBack = { nav.popBackStack() },
                onOpenImport = { nav.navigate("${Routes.QUIZ_IMPORT}/$bankId") { launchSingleTop = true } },
                onStartPractice = { mode ->
                    quizVm.startPractice(bankId, mode) { ok ->
                        if (ok) nav.navigate(Routes.QUIZ_PRACTICE) { launchSingleTop = true }
                    }
                },
                onStartStudy = {
                    quizVm.startStudy(bankId)
                    nav.navigate(Routes.QUIZ_STUDY) { launchSingleTop = true }
                },
                onEditQuestion = { qid ->
                    nav.navigate("${Routes.QUIZ_EDITOR}/$bankId/${qid.ifBlank { "new" }}") { launchSingleTop = true }
                },
            )
        }
        composable(Routes.QUIZ_PRACTICE) {
            BackHandler {
                quizVm.closePractice()
                nav.popBackStack()
            }
            cn.campuslink.app.ui.screens.QuizPracticeScreen(
                vm = quizVm,
                onBack = {
                    quizVm.closePractice()
                    nav.popBackStack()
                },
                onDone = {
                    quizVm.closePractice()
                    nav.popBackStack()
                },
            )
        }
        composable(Routes.QUIZ_STUDY) {
            cn.campuslink.app.ui.screens.QuizStudyScreen(
                vm = quizVm,
                onBack = { nav.popBackStack() },
            )
        }
        composable(Routes.QUIZ_WRONG) {
            cn.campuslink.app.ui.screens.QuizWrongBookScreen(
                vm = quizVm,
                onBack = { nav.popBackStack() },
                onStartPractice = {
                    quizVm.startWrongPractice { ok ->
                        if (ok) nav.navigate(Routes.QUIZ_PRACTICE) { launchSingleTop = true }
                    }
                },
            )
        }
        composable(Routes.QUIZ_PUBLIC) {
            cn.campuslink.app.ui.screens.QuizPublicBanksScreen(
                vm = quizVm,
                onBack = { nav.popBackStack() },
                onImported = { bankId ->
                    nav.navigate("${Routes.QUIZ_BANK}/$bankId") { launchSingleTop = true }
                },
            )
        }
        composable(Routes.QUIZ_CHAOXING_GENERATE) {
            cn.campuslink.app.ui.screens.ChaoxingGenerateScreen(
                vm = quizVm,
                onBack = {
                    // 正在生成时离开页面要真正取消后台任务；没在生成时直接返回
                    if (quizVm.state.value.generate.running) quizVm.cancelGenerate()
                    nav.popBackStack()
                },
                onOpenBank = { bankId ->
                    nav.navigate("${Routes.QUIZ_BANK}/$bankId") { launchSingleTop = true }
                },
                onNeedLogin = {
                    nav.popBackStack()
                    nav.navigateToTab(Routes.TODOS)
                },
            )
        }
        composable(
            route = "${Routes.QUIZ_IMPORT}/{bankId}",
            arguments = listOf(androidx.navigation.navArgument("bankId") { type = androidx.navigation.NavType.StringType }),
        ) { entry ->
            val bankId = entry.arguments?.getString("bankId").orEmpty()
            // 系统返回/手势也要清导入状态，否则下次进入还是上次的预览/完成态
            BackHandler {
                quizVm.resetImport()
                nav.popBackStack()
            }
            cn.campuslink.app.ui.screens.QuizImportScreen(
                vm = quizVm,
                bankId = bankId,
                onBack = {
                    quizVm.resetImport()
                    nav.popBackStack()
                },
            )
        }
        composable(
            route = "${Routes.QUIZ_EDITOR}/{bankId}/{questionId}",
            arguments = listOf(
                androidx.navigation.navArgument("bankId") { type = androidx.navigation.NavType.StringType },
                androidx.navigation.navArgument("questionId") { type = androidx.navigation.NavType.StringType },
            ),
        ) { entry ->
            val bankId = entry.arguments?.getString("bankId").orEmpty()
            val questionId = entry.arguments?.getString("questionId").orEmpty()
            cn.campuslink.app.ui.screens.QuizEditorScreen(
                vm = quizVm,
                bankId = bankId,
                questionId = questionId.takeUnless { it == "new" || it.isBlank() },
                onBack = { nav.popBackStack() },
            )
        }
    }
}

/**
 * 业务状态变化 → 导航。
 *
 * 单向：状态是真相源。状态打开就 push，状态关闭就 pop。
 * 反向（返回键）由各页的 BackHandler 清状态，再由这里 pop ——
 * 这样不会出现"路由退了状态还在、又被推回去"的循环。
 */
/** 由 ViewModel 状态驱动的整屏流程（状态清空时要自动回退） */
private val STATE_DRIVEN_FLOWS = listOf(
    Routes.IMPORT,
    Routes.AUTH,
    Routes.COURSE_EDITOR,
)

@Composable
private fun SyncRouteWithState(
    nav: NavHostController,
    uiState: UiState,
    currentRoute: String?,
) {
    LaunchedEffect(
        uiState.importState,
        uiState.authScreen,
        uiState.courseEditor,
    ) {
        val target = when {
            uiState.importState != null -> Routes.IMPORT
            uiState.authScreen != null -> Routes.AUTH
            uiState.courseEditor != null -> Routes.COURSE_EDITOR
            else -> null
        }
        // 以**返回栈此刻的栈顶**为准，而不是上一帧传进来的 currentRoute。
        //
        // 返回手势（PredictiveBackHandler）和这个 effect 可能在同一帧里
        // 动返回栈：拿旧值去 navigate/popUpTo，NavController 会撞上
        // "Cannot transition entry that is not in the back stack" 直接崩
        // （真机实测崩过一次）。
        val liveRoute = runCatching {
            nav.currentBackStackEntry?.destination?.route
        }.getOrNull() ?: currentRoute ?: return@LaunchedEffect

        when {
            target != null && liveRoute != target -> {
                // popUpTo(start) 保证同一类流程页不会在返回栈里堆多份。
                //
                // 之前只用 launchSingleTop：它只防"栈顶重复"，但如果当前停在
                // 别的页面，navigate 照样 push 一个新实例。登录流程
                // （AUTH → TIMETABLE）走的就是这条路，结果返回栈里出现两个
                // TIMETABLE，旧的那份（空数据）盖在上面 —— 表现是
                // "数据拉到了但课表停在引导页，切一下 tab 才好"（实测踩过）。
                nav.navigate(target) {
                    launchSingleTop = true
                    popUpTo(Routes.TIMETABLE) { inclusive = target == Routes.TIMETABLE }
                }
            }
            // 只回退"由状态驱动"的四个流程；提醒页是纯路由页面，
            // 它的返回由自己的 AppTopBar 处理，不该被这里弹掉。
            target == null && liveRoute in STATE_DRIVEN_FLOWS -> {
                nav.popBackStack()
            }
        }
    }
}

/**
 * 一级页外壳：底部导航 + 系统栏内边距。
 *
 * `contentWindowInsets = WindowInsets(0, 0, 0, 0)`：默认 Scaffold 会把状态栏和
 * 导航栏内边距一起塞进 padding —— 状态栏高度在底部没问题，但**顶部**状态栏
 * 同样被加进 padding，导致内容整体下移、顶部标题与系统时间重叠（实测）。
 * 这里把窗口内边距全部置零，只保留我们自己的底栏（底栏内部自带 navigationBarsPadding），
 * 顶部状态栏由 ChromeInsets 统一交给一级页面处理。
 */
@Composable
private fun TabScaffold(
    currentRoute: String?,
    nav: NavHostController,
    hasTodoDot: Boolean = false,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AppBottomBar(
                currentRoute = currentRoute,
                onSelect = { route -> nav.navigateToTab(route) },
                hasTodoDot = hasTodoDot,
            )
        },
    ) { padding ->
        content(padding)
    }
}

/** 一级页面的系统栏安全区：顶部状态栏 + 底部导航栏 */
private fun Modifier.tabContentInsets(): Modifier =
    this.statusBarsPadding()

/**
 * 切 Tab。
 *
 * `saveState` + `restoreState` 让每个 Tab 记住自己的滚动位置 ——
 * 第一版 `when (selected)` 切走就重建，回来滚到顶部，
 * 看课表时切去待办再切回来要重新找位置。
 */
private fun NavHostController.navigateToTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/**
 * 崩溃日志横幅。
 *
 * 它的作用只有一个：把上次崩溃的堆栈交到能提供它的人手里。
 * 所以实现刻意简单 —— 早先用 `Surface` + `LocalClipboardManager` 的版本
 * 在部分环境下渲染不出来（节点被跳过，且没有报错），换成最基础的组合。
 */
@Composable
private fun CrashBanner(log: String, onDismiss: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "上次崩溃了（点开看堆栈）",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) {
                Text("关闭", style = MaterialTheme.typography.labelSmall)
            }
        }
        Text(
            log.take(1200),
            style = MaterialTheme.typography.labelSmall,
            fontSize = 9.sp,
            color = AppText.secondary(),
            maxLines = 20,
        )
    }
}


/**
 * 顶部悬浮提示。
 *
 * 为什么不用 Material 的 Snackbar：它固定在屏幕底部，会盖住底部导航栏
 * 和"保存 / 确认导入"这类主按钮 —— 用户刚保存完，下一条要点的地方
 * 就被提示条挡住了（实测反馈："黑色的通知不要放在下边影响设置完后的
 * 立马点击"）。
 *
 * 这里改成顶部胶囊：
 * - 不拦截触摸（提示只是告知，不该抢走点击）
 * - 淡入 + 轻微下滑，2.2 秒自动消失
 * - 深色底 + 浅色字，保证在任何背景上都读得清
 */
@Composable
private fun FloatingToast(text: String?, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn(tween(140)) + scaleIn(tween(180), initialScale = 0.92f),
        exit = fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.96f),
        modifier = modifier,
    ) {
        // 用 remember 记住最后一次内容，避免退出动画期间文字变成空
        val shown = remember(text) { text ?: "" }
        Box(
            Modifier
                .shadow(12.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xF21F1F24))
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Text(
                shown,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                maxLines = 2,
            )
        }
    }
}
