# UI 设计系统规范（v2 · 待确认）

> 目标：用一套可执行的 token 和组件，替换掉目前「每个页面各写各的」状态。
> 现有 `ui/theme/Design.kt` 已有 `Spacing/Radius/AppText/AppType/AppSemantics/Contrast`，
> 本文件在它基础上**扩充并修订**，不另起一套 —— 保留对比度校验能力。

---

## 1 设计语言定位

**一句话**：安静的纸感底色 + 单一强调色 + 排版建立层级，容器只用极细分隔线和极浅填充，不用阴影堆叠。

四条硬规则：

| 规则 | 含义 | 反面（现状） |
|---|---|---|
| 层级靠排版和留白，不靠容器 | 能用「字号+字重+颜色」区分就不用加卡片 | 首屏 4 个胶囊、2 张灰卡 |
| 一屏一个视觉焦点 | 每页只有一处最强对比 | 课表页 6 个同权元素 |
| 强调色只给「可操作」 | 主色 = 可以点的东西 | 装饰性色块也用主色 |
| 动效只服务于「变化」 | 静止界面不动 | 目前 0 动效，切换硬切 |

---

## 2 色彩

### 2.1 语义色板

保留现有 `CampusBlue #2C6BED` 作为唯一强调色，但**限制使用范围**（只用于：主按钮、选中态、可点文字、进度）。

| Token | 浅色 | 深色 | 用途 |
|---|---|---|---|
| `primary` | `#2C6BED` | `#9DBDFF` | 主按钮、选中、链接 |
| `primaryPressed` | `#1F55C4` | `#7FA6F5` | 按压态 |
| `primarySubtle` | `#EDF2FE` | `#1A2640` | 选中背景、浅填充（替代现在的 `#DCE6FF`） |
| `background` | `#FFFFFF` | `#0E0F12` | 页面底色（**改白**：现在 `#F7F8FA` 让卡片和白底打架） |
| `surface` | `#F7F8FA` | `#181A1E` | 卡片/分组底（**与 background 反转**，形成「白底上的浅灰块」） |
| `surfaceRaised` | `#FFFFFF` | `#22252A` | 浮起元素（弹层、悬浮栏） |
| `textPrimary` | `#14161A` | `#EDEEF1` | 标题、正文 |
| `textSecondary` | `#5A6068` | `#A8ADB6` | 说明、元信息（对比度 ≥ 5.1:1） |
| `textTertiary` | `#8A9099` | `#767C86` | 仅非关键刻度（对比度 ≥ 4.5:1） |
| `separator` | `#00000014`（8%） | `#FFFFFF1A`（10%） | 分隔线、卡片描边（**替代阴影**） |
| `danger` | `#D93A2B` | `#FF7A6B` | 删除、错误 |
| `warning` | `#B26A00` | `#FFB95C` | 需注意（冲突、停课） |
| `success` | `#12805C` | `#4FD1A5` | 已完成、正常 |

### 2.2 课程色（8 色相）

课表块需要区分课程，但**不能高饱和**（8 个高饱和色块并排就是视觉噪音）。规则：

- **浅色模式**：底色 = 该色相 6% 透明度叠在白上；左侧 3dp 竖条 = 该色相 70%；文字 = 该色相压暗到 ≥4.5:1（复用现有 `Contrast.readableOn()`）。
- **深色模式**：底色 = 该色相 14% 叠在 `#181A1E` 上；竖条同色相 80%；文字 = 该色相提亮到 ≥4.5:1。
- **不用整块高饱和填充**（现状深色模式课程卡整块 `#1E3A6E`，过重）。

| 序号 | 色相 | 浅色主值 | 深色主值 |
|---|---|---|---|
| 1 | 靛蓝 | `#3D6FE0` | `#8FB0FF` |
| 2 | 青碧 | `#0E8C7F` | `#5FD3C4` |
| 3 | 蜜橙 | `#C2700C` | `#F5B45C` |
| 4 | 玫紫 | `#9B4BC4` | `#D0A0EE` |
| 5 | 苔绿 | `#4C8A3A` | `#9ED08A` |
| 6 | 砖红 | `#C0503F` | `#F09B8C` |
| 7 | 深青 | `#2C7BA8` | `#7FC0E0` |
| 8 | 砂褐 | `#8A6A3C` | `#D3B183` |

> 分配规则：按 `courseName.hashCode()` 取模，保证同名课程永远同色（现有 `colorOf()` 逻辑保留）。

### 2.3 明确废弃

| 废弃项 | 原因 |
|---|---|
| 暖米色 chip 底（`#F5EFE6` 系） | 与冷蓝主色冲突，像两套系统 |
| `background = #F7F8FA` + 卡片纯白 | 底色和卡片互相抢，没有层级 |
| 整块高饱和课程卡 | 深色模式下过重 |
| `tonalElevation` 阴影 | 改用 8% 描边 + 浅填充 |

---

## 3 排版

### 3.1 字号阶梯（sp，跟随系统字体缩放）

| Token | 字号/行高 | 字重 | 用途 |
|---|---|---|---|
| `display` | 28 / 34 | 700 | 页面大标题（滚动后折叠） |
| `title` | 22 / 28 | 600 | 弹层标题、区块主标题 |
| `headline` | 17 / 24 | 600 | 卡片标题、列表主行 |
| `body` | 15 / 22 | 400 | 正文 |
| `callout` | 14 / 20 | 400 | 次要正文 |
| `caption` | 12 / 16 | 400 | 元信息（教室、周次） |
| `micro` | 11 / 14 | 500 | 标签、徽标 |

> 现状问题：`blockTitle 11sp` / `blockMeta 9.5sp` 是为 45dp 窄列妥协的结果。
> 新方案**改变布局**（周视图减少信息层级），让正文回到 12–13sp，而不是继续压字号。

### 3.2 排版规则

- **数字用等宽变体**：倒计时、时间、周次用 `FontFeatureSetting("tnum")`，避免跳动。
- **正文最大行宽**：手机不受限；平板/横屏限制 640dp。
- **中文与数字间不加空格**，与英文单词间加 4dp 视觉空隙（用 `Text` 组合，不靠空格字符）。
- **禁止用 alpha 降级文字**（现状 `copy(alpha=0.85f)` 等写法）——一律用 `textSecondary/textTertiary` 语义色。

---

## 4 间距与栅格

| Token | 值 | 用途 |
|---|---|---|
| `space2` | 2dp | 行内极近元素 |
| `space4` | 4dp | 图标与文字 |
| `space8` | 8dp | 同组元素 |
| `space12` | 12dp | 卡片内边距（紧凑） |
| `space16` | 16dp | **页面左右边距**、卡片内边距（标准） |
| `space24` | 24dp | 区块之间 |
| `space32` | 32dp | 大区块、空态上下留白 |
| `space48` | 48dp | 空态与页面标题之间 |

**页面结构固定三段**：

```
[ 状态栏安全区 ]
[ 顶部区域 56dp / 大标题 96dp ]   ← 只有一处
[ 内容区（可滚动） ]              ← 左右 16dp
[ 底部安全区 + 可选悬浮操作条 ]
```

---

## 5 圆角与描边

| Token | 值 | 用途 |
|---|---|---|
| `radius8` | 8dp | 小标签、输入框内元素 |
| `radius12` | 12dp | 列表项、小卡片 |
| `radius16` | 16dp | 卡片、课程块 |
| `radius20` | 20dp | 底部弹层顶部 |
| `radiusFull` | 999dp | 胶囊按钮、chip |

**描边替代阴影**：卡片 = `background: surface` + `border: 1dp separator`。只有**浮起元素**（底部弹层、悬浮操作条）用 `radius20 + 阴影 8dp/12%`。

---

## 6 组件规范

### 6.1 页面头（新增，统一所有 Tab）

| 形态 | 规格 |
|---|---|
| 大标题态（滚动位置 0） | 左边距 16dp，`display` 字号，下方 4dp 副标题 `caption` |
| 折叠态（滚动 > 56dp） | 高度 56dp，标题 `headline` 居中或左对齐，背景 `background` + 底部 1dp 分隔线 |
| 右侧动作 | 最多 2 个图标按钮（48dp 触控），其余收进「更多」菜单 |
| 返回型页面（登录/导入/提醒设置） | 56dp 高度，左返回箭头 48dp，标题 `headline` 居中 |

> 统一后**只有两种**（Tab 大标题 / 二级页返回标题）。

### 6.2 按钮

| 类型 | 规格 | 用途 |
|---|---|---|
| Primary | 高 48dp，`radiusFull`，`primary` 填充，白字 `headline` | 一屏一个，主操作 |
| Secondary | 高 48dp，`radiusFull`，`primarySubtle` 填充，`primary` 字 | 次操作 |
| Tertiary | 无底色，`primary` 文字，48dp 触控区 | 行内操作、取消 |
| Destructive | 同 Tertiary，`danger` 字 | 删除 |
| Icon | 48×48 触控区，24dp 图标 | 顶栏动作 |

**按压反馈**：`scale 0.97 + 亮度 -6%`，`spring(stiffness=800, damping=0.6)`，80–120ms。释放回弹同曲线。

### 6.3 输入框

- 填充式，`radius12`，底色 `surface`，聚焦时底色 `primarySubtle` + 1dp `primary` 描边（**不是加粗描边，是淡底色变化**）。
- **必须带常驻标签**（不用 placeholder 顶替），标签在上，`caption` 字号 `textSecondary`。
- 错误态：描边 `danger` + 下方 `caption` 错误文案（占位预留，避免跳动）。
- 密码框右侧 48dp 眼睛图标。

### 6.4 卡片 / 列表项

- 卡片：`surface` 底 + 1dp `separator` 描边 + `radius16` + 内边距 16dp。
- 列表项：高 56dp（单行）/ 72dp（双行），左侧可选图标 24dp + 12dp 间距，右侧可选箭头/开关。
- **列表项之间用 1dp 分隔线（左侧留 16dp 缩进），不用卡片间距**。
- 按压：整行 `primarySubtle` 淡入 100ms。

### 6.5 底部弹层（新增，替代部分居中弹窗）

| 场景 | 形态 |
|---|---|
| 课程详情 | 可拖拽底部弹层，初始高度 45%，可上拖至 90% |
| 选作息表 / 选时间 | 底部弹层 + 内嵌列表/滚轮 |
| 待办长按操作 | 底部操作表（Action Sheet），每项 56dp |
| 冲突确认 / 删除确认 | 居中对话框（保留，破坏性操作需要强打断） |

弹层规格：`radius20` 顶部、顶部 4dp×36dp 拖拽把手、遮罩 `#000 40%`、进入 `spring(damping=0.85, stiffness=380)`、退出 `tween 200ms FastOutLinearIn`、支持**下滑关闭 + 速度阈值**。

### 6.6 状态组件

| 状态 | 规格 |
|---|---|
| 空态 | 图标 48dp（`textTertiary`）+ 标题 `headline` + 说明 `callout` + **一个**主按钮；垂直居中，上下留白 48dp |
| 加载 | 骨架屏（列表/卡片轮廓 `surface` + 1.2s 呼吸动画）；**不用全屏转圈** |
| 错误 | 图标 + 原因一句话 + 「重试」按钮 + 可选「查看详情」 |
| 内联提示条 | 高 44dp，左侧 3dp 色条，`surface` 底，右侧可关闭 |

---

## 7 动效系统

### 7.1 时长与曲线（集中定义，禁止页面各自写）

```kotlin
object Motion {
    // 时长
    const val Instant = 100      // 按压、勾选
    const val Fast = 160         // 颜色/透明度
    const val Base = 240         // 展开/收起、弹层
    const val Slow = 340         // 页面转场

    // 曲线
    val enter = FastOutSlowInEasing      // 进场：先快后慢
    val exit = LinearOutSlowInEasing     // 退场：线性起步
    val emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    // 弹簧（跟手场景）
    val snappy = spring<Float>(dampingRatio = 0.85f, stiffness = 700f)  // 按钮、开关
    val gentle = spring<Float>(dampingRatio = 0.82f, stiffness = 380f)  // 弹层、卡片展开
    val bouncy = spring<Float>(dampingRatio = 0.7f, stiffness = 500f)   // 仅用于「添加成功」类正反馈
}
```

### 7.2 转场矩阵

| 场景 | 转场 | 时长 |
|---|---|---|
| Tab 切换 | **fade-through**：旧页 90ms 淡出，新页延迟 90ms 淡入 + `scale 0.98→1` | 220ms |
| 分段切换（同层横滑） | shared axis X：位移 30% + fade | 240ms |
| 二级页进入（登录/导入/提醒设置） | shared axis X：新页从右 30% 滑入 + fade，旧页左移 10% + fade | 340ms |
| 二级页返回 | 反向，且支持 **predictive back** 跟手 | 340ms |
| 详情底部弹层 | Y 位移 100%→0 + 遮罩淡入，`gentle` 弹簧 | 弹簧 |
| 居中对话框 | `scale 0.92→1` + fade | 200ms |
| 列表增删 | `animateItem()`（位移+淡入淡出） | 240ms |
| 数字变化（倒计时/周次） | `animateIntAsState` 或 tnum 等宽 | 200ms |
| 进度条 | `animateFloatAsState(Base)` | 240ms |
| 勾选完成 | 勾号 `drawWithContent` 描边动画 + 行位移到「已完成」 | 280ms |

### 7.3 手势

| 手势 | 场景 | 行为 |
|---|---|---|
| 左右滑动 | 周视图 | 切换上一周/下一周，跟手位移 + 松手按速度/位移决定翻页或回弹 |
| 左右滑动 | 今日/周视图之间 | 切换视图模式（可选，需评估与周切换冲突 → **首版不做**） |
| 下滑 | 底部弹层 | 跟手位移，超过 30% 高度或速度 > 800dp/s 关闭 |
| 左滑列表项 | 待办 | 露出「删除」；右滑露出「完成」 |
| 长按 | 课程块 | 触觉反馈 + 弹出快捷操作（详情/调课） |
| 系统返回手势 | 二级页 | 预测性返回：跟手缩放+位移，取消时回弹 |

**冲突处理原则**：周视图横向滑动优先；纵向滚动始终交给内容；系统返回手势**绝不拦截**。

### 7.4 性能约束

- 动画只改 `alpha/translation/scale`，不改 `width/height/padding`（避免每帧重新布局）。
- 列表动画用 `animateItem()`，不用 `AnimatedVisibility` 包整表。
- 弹簧动画不超过 3 个同时运行在同一元素。
- 尊重系统「移除动画」：`LocalAccessibilityManager` / `Settings.Global.ANIMATOR_DURATION_SCALE == 0` 时，所有 `tween` 降为 0ms，弹簧降为瞬变；**功能不受影响**。

---

## 8 无障碍

| 项 | 要求 |
|---|---|
| 对比度 | 正文 ≥ 4.5:1，大字 ≥ 3:1（保留现有 `Contrast` 测试并扩展到新色板） |
| 触控 | 所有可点元素 ≥ 48×48dp |
| 字体缩放 | 支持到 200%，`display` 在 1.3× 以上时自动降为 `title`，避免撑破 |
| 状态表达 | 不能只靠颜色：完成态加勾号，错误加图标+文案 |
| 内容描述 | 图标按钮必须有 `contentDescription`（现状多处为 `null`） |
| 焦点 | 键盘/遥控器焦点环 2dp `primary`，`focusable()` 顺序与视觉一致 |

---

## 9 落地方式

新增 `ui/theme/` 三个文件，**不删除**现有 `Design.kt`（逐步迁移）：

| 文件 | 内容 |
|---|---|
| `Tokens.kt` | 颜色、字号、间距、圆角、动效常量（本文 §2–§5、§7.1） |
| `Components.kt` | `AppScaffold` / `AppTopBar` / `AppButton` / `AppTextField` / `AppCard` / `AppSheet` / `AppEmptyState` / `AppSkeleton` |
| `Motion.kt` | 转场封装 `AppTransitions`、手势修饰符 `swipeBetweenWeeks()`、`draggableSheet()` |

迁移策略：**新组件与旧 `AppComponents.kt` 并存**，逐页替换；一页替换完成后删除该页对旧组件的引用。全部替换完再删 `AppComponents.kt`。
