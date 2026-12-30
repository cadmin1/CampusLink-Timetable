# CampusLink 课程表

一个**安卓课程表 + 刷题 App**：把学校发的课表文件（PDF / Excel / CSV）导进手机，离线可用，可选跨设备云同步；刷题支持手动建题、文件导入、云端公共题库、学习通作业/考试自动生成题库与中断续刷。

- 应用 ID：`com.nokebiao.app`（NO课表；早期开发版曾为 `cn.campuslink.app`）
- 技术栈：Kotlin · Jetpack Compose · Room · WorkManager · OkHttp
- 平台：Android 8.0+（minSdk 26），targetSdk 35
- 状态：功能闭环，真机可跑；未上架应用商店
- 成品：最新签名 APK 发布于 GitHub Releases（同时保留在归档 `成品/` 目录）

> 以下截图均为真机（720×1280）实拍，对应当前最新版本：

| 课程表（周网格 + 悬浮磨砂导航） | 课表菜单（底部功能面板） | 待办（学习通横向时间轴） |
|---|---|---|
| ![课程表](docs/images/timetable-week.png) | ![课表菜单](docs/images/timetable-menu.png) | ![待办](docs/images/todos-chaoxing.png) |

| 待办（分组清单） | 刷题首页（静止浅层 25%） | 刷题（上滑完全覆盖） |
|---|---|---|
| ![待办清单](docs/images/todos-list.png) | ![刷题首页](docs/images/quiz-home.png) | ![刷题覆盖](docs/images/quiz-cover.png) |

| 分享码二级弹窗 | 分享码弹窗输入 | 我的 |
|---|---|---|
| ![分享码弹窗](docs/images/quiz-share-sheet.png) | ![分享码输入](docs/images/quiz-share-typed.png) | ![我的](docs/images/mine.png) |

| 公共题库（名称完整显示 + 紧凑加入按钮） | 新版题库预览（筛选 / 搜索 / 显隐答案） | 题库导出弹窗 |
|---|---|---|
| ![公共题库](docs/images/public-banks.png) | ![题库预览](docs/images/public-preview.png) | ![导出题库](docs/images/bank-export.png) |

---

## 功能

### 课程表

- **导入课表**：PDF（行式 / 转置表格两种排版）/ XLSX / CSV，自动识别课程名、教师、周次、节次、教室。解析在本机完成，文件不上传
- **周网格首页**：横向 7 天、纵向节次，今天列淡主色高亮、日期与「今天」胶囊；左右滑动切周；法定假日标「休」并压灰；一屏自适应节次高度
- **两种课表样式**：网格（等行高）/ 时间轴（按真实上课时间排布），在课表菜单里切换
- **课表菜单**（右上角按钮 → 底部功能面板）：课表操作（添加课程 / 导入课表 / 切换学期 / 设置开学日）+ 视图偏好（周末显示 / 上课时间 / 课表样式）
- **学期与周次**：设开学日 → 自动定位当前周；多学期切换；非本周时标题旁显示「非本周」胶囊，点一下回到本周
- **上课时间**：内置作息方案 + 自建作息表（节次时间可自定义）
- **调课 / 停课**：单次课次覆盖（某周某天的课换时间或取消），按日期显示
- **空态**：没有课表时显示迷你周课表插画 + 导入 / 手动添加引导

### 待办

- **学习通作业 / 考试**：登录后读取作业、考试、章节任务点与综合成绩（WebView 内由用户自行登录）；未登录时显示登录引导卡
- **横向时间轴**：一屏三格，连续轨道 + 「现在」游标，按截止时间比例定位；支持多任务批量
- **我的待办**：按「今天 / 明天 / 本周 / 以后 / 已过期」分组的卡片清单；圆角勾选框、优先级色点、右滑删除、支持提醒；右下角新建 FAB 避开悬浮导航
- **倒计时**：从最急的待交作业派生 + 自定义倒计时
- **头部操作**：登录后右上角为紧凑的刷新圆钮 + 「⋯」更多菜单（刷新学习通 / 退出学习通登录）

### 刷题

- **首页**：顶部数据横幅（今日已刷 / 今日正确率 / 待复习错题）+ 四个入口（错题本 / 公共题库 / 学习模式 / 格式示例）+ 学习通生成入口 + 分享码入口 + 继续上次练习 + 最近练习
- **我的题库（一体化分层）**：静止时只在底部露出约 25%（与上半层同底色、无圆角无阴影，看起来是一整页）；上滑时圆角/阴影/背景退后随进度渐显，直到完全覆盖；轻甩或拖过 35% 行程即吸附；完全覆盖后列表内下拉即可回落到浅层，标题栏有「收起」按钮
- **题库卡片**：题数 / 已刷进度 / 绑定课程；开始刷题 / 继续答题 + 学习模式；「同步更新学习通来源」增量更新；「⋯」更多弹层收纳导入、编辑绑定、分享、发布/下架、重置进度、删除
- **刷题**：顺序 / 随机 / 错题重练；即时判题；错题本；中断续刷（每个题库独立保存进度与当前作答）；学习模式（展开全部答案，支持题型筛选与题干/选项/答案/解析搜索）
- **导入题目**：CSV / XLSX / PDF / DOCX；内置格式示例；题库详情页支持导出 CSV / TXT（导出文件可直接重新导入）
- **公共题库**：云端浏览、搜索、预览（支持题型筛选、关键词搜索、显示/隐藏答案）、加入我的题库；可直接导出 CSV / TXT
- **分享**：生成 8 位分享码；通过分享码导入题库（首页一行入口 → 二级底部弹窗输入 8 位码）
- **学习通自动生成题库（按课程合并）**：一门课生成一个题库，该课程下的作业 / 考试题目自动合并；同步更新时会现查该课程有没有新的作业 / 考试并增量合并，不重复加题；可按课程设置黑名单，把无用的作业 / 考试标记为「不加入」，生成和同步时自动跳过；没有正确答案的题留空并显示「暂无标准答案」；自建题库可绑定课程
- **题目配图**：公共题库中的图片随题一起导入；刷题时显示题干图，答案图在判题后或学习模式显示
- **管理后台**：云端 `/admin` 网页可管理用户与公共题库，支持禁用账号、推荐/下架题库和预览题目
- **题库网页端（/quiz）**：与 App 联动的网页版刷题端（`https://api.example.edu/quiz`）。与 App 共用同一账号和同一份云端题库数据：App 里的题库、错题、收藏、练习记录网页端实时可见，网页端的作答与错题 App 同步后也能看到。支持我的题库、题库详情（搜索/题型筛选）、顺序/随机练习（即时判题 + 简答自评）、错题本、收藏、公共题库浏览/导入、练习记录；手机与桌面自适应、支持深色模式

### 我的 / 提醒 / 同步

- **上课提醒**：前台服务 + WorkManager 双通路；常驻通知显示未来 8 小时课程/待办、48 小时作业；上课中显示横轴进度条；支持提前提醒分钟数与上课自动静音
- **云同步**：登录后课表 / 学期 / 作息 / 调课 / 待办 / 刷题跨设备同步；**离线优先**，改动排队等联网
- **底部导航**：悬浮磨砂胶囊，浮在四个页面之上（内容可从胶囊下方穿过）；选中项为主色浅底胶囊 + 主色图标文字；待办 Tab 有待办时显示小圆点

---

## 设计思路

### 最重要的取舍

| 取舍 | 选择 | 理由 |
|---|---|---|
| 云端优先 vs 本机优先 | **本机优先** | 课表含学号、姓名、院系；解析放本机，文件不出域。没网、没账号也应能用 |
| 谁来解析课表 | **本机解析**（PDF / XLSX / CSV 全在本地） | 服务端解析意味着上传个人课表文件，且离线不可用 |
| 状态容器 | **`AppViewModel` 主状态 + `LearnViewModel` 学习通 + `QuizViewModel` 刷题** | 主流程共享状态远多于独立状态，集中管理；学习通与刷题是独立域，各自一个 ViewModel |

由此推出一条贯穿全项目的原则：

> **所有写操作先落本地（`syncState = PENDING_UPLOAD`），网络只是后置的搬运工。**
> 用户永远不用等网络；网络失败不阻塞任何本地功能。

### 分层

```
ui/screens/          Compose 页面（只画界面、只调 ViewModel）
       ↓
ui/AppViewModel.kt   主状态容器（课表 / 学期 / 待办 / 同步 / 导入）
ui/LearnViewModel.kt 学习通独立状态容器
ui/QuizViewModel.kt  刷题独立状态容器
       ↓
data/TimetableRepository.kt   本地 CRUD + 云同步编排（拉取 / 推送 / 冲突合并）
data/quiz/                    刷题：判题、导入、分享、学习通抓题生成
       ↓
data/local/          Room（显式迁移链，当前 version 14）
data/remote/         OkHttp（Supabase 协议客户端）
data/import/         课表文件解析（PDF / XLSX / CSV）
data/timetable/      纯逻辑：周次规则、冲突检测、课表组装、提醒排期
data/chaoxing/       学习通客户端与解析
       ↓
notify/              前台服务 + WorkManager + 通知构建
```

依赖只向下，底层不持有 ViewModel 或 Composable 引用。`CampusLinkApp` 是极简手写容器（没有引入 DI 框架）。

### 数据与同步

- **Room 是唯一真相来源**；云端是副本。每张可同步表都有 `syncState`：`SYNCED / PENDING_UPLOAD / FAILED_RETRY / CONFLICT`
- **软删除 + 墓碑**：删课不物理删除，置 `deletedAt` + `PENDING_UPLOAD`，同步时把删除推到云端，否则下次拉取会「复活」
- **冲突只提示不合并**：`CONFLICT` 行永远不自动上传，由用户决定保留哪一份
- **null 不下发**：PostgREST 的 `merge-duplicates` 会把 JSON null 写成 NULL，抹掉其它设备的设置；只发非空字段
- **迁移一律显式**：14 个版本的迁移链，每版都有 JVM 单测（sqlite-jdbc 跑真实 SQL）；**绝不** `fallbackToDestructiveMigration()`
- **离线模式在传输层拦截**：`ApiClient` 与 `SupabaseSyncClient` 都检查 `localOnly`，一个字节都不发

### 导入引擎

```
read(fileName, bytes) → RawSheet → suggestMapping(headers) → plan(sheet, mapping, existing, termId) → ImportPlan
```

- 两种 PDF 排版：行式（按行解析）与表格版（靠表格线反推行列边界，跨页继承列位置）
- GB18030 编码支持（老教务系统导出的 CSV 常用）
- 周次解析是四分支状态机：单/双周、范围、枚举、全周
- 解析与文件读取都在 `Dispatchers.IO`，5MB 文件不冻结 UI

### 提醒系统

| 通路 | 机制 | 负责 |
|---|---|---|
| 前台服务 | `ClassWatcherService` 每 20 秒轮询 | 上课提醒 + 常驻状态通知 |
| WorkManager | 一次性任务 + 15 分钟周期自愈 | 待办 / 作业截止提醒；服务被杀后复活 |

- **常驻通知**：只显示未来 8 小时课程与待办、48 小时作业；显示真实时间点，不显示倒计时；上课中显示横轴进度条（`setProgress`）
- **下课后清理**：WorkManager 在下课时刻 +1 分钟主动 `cancel()` 一次性提醒，服务轮询再兜底一次（MIUI 不保证执行 `setTimeoutAfter`）
- **通知 ID 号段**（互不重叠）：
  - 上课提醒 `10_000 .. 89_999`
  - 截止提醒 `1_000_000 .. 1_065_535`
  - 自检通知 `2_000_000 .. 2_000_899`
  - 常驻状态 `1_002`

### UI 设计系统

单一来源：`ui/theme/Tokens.kt`

- `Tok.Space`：4 的倍数网格
- `Tok.TypeScale`：8 档字阶（display 26 → micro 11，另加 button 15）
- `Tok.Radii` / `Tok.Size`（触控 48dp、输入框 56dp、主按钮 52dp）
- `AppColor`：语义色（`page / surface / inset / accent / danger / warning / success` 等），主色雾蓝靛蓝 `#3157D5`
- `CoursePalette`：课程色按名字哈希取名，同名永远同色；文字色按实际底色算对比度
- 共享组件在 `ui/theme/Components.kt`：按钮、卡片、列表行、页面头、弹层、开关行、提示块、标签、步进按钮；`AppButton` 的 `Text` 样式按内容收紧、其余样式通栏
- 底部导航 `AppBottomBar`：悬浮磨砂胶囊（半透明玻璃渐层 + 顶部高光 + 1dp 亮边 + 柔和投影），选中项主色浅底胶囊，切换横向滑动

硬约束：**课名必须完整显示**（任何地方不得截断课程名）；触控目标不低于 48dp。

---

## 搭建与构建

### 一、客户端（Android）

**环境**：JDK 17、Android SDK（build-tools 35.0.1，compileSdk 35）、Gradle 8.9（项目未带 wrapper）

1. 复制配置模板并填写：

```bash
cd app-android
cp local.properties.example local.properties
```

`local.properties` 至少填：

```properties
sdk.dir=/path/to/android-sdk
SUPABASE_URL=https://你的同步服务地址
SUPABASE_ANON_KEY=你的客户端 anon key
```

可选（发布签名）：`KEYSTORE_FILE`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`。不填则 release 包为未签名。

2. 构建：

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
cd app-android
gradle :app:assembleDebug
# 发布包：
gradle :app:assembleRelease -x lintVitalRelease
```

产物在 `app/build/outputs/apk/`。

3. 运行单元测试：

```bash
gradle :app:testDebugUnitTest
```

> 注意：项目路径若含非 ASCII 字符，需要 `gradle.properties` 里的 `android.overridePathCheck=true`（已配置）。

### 二、云同步后端（可选）

项目附带一个**模拟 Supabase 协议**的后端（阿里云 ESA 边缘函数 + OSS），客户端换 URL 即可用，也兼容标准 Supabase。

**方案 A：使用标准 Supabase**

1. 在 supabase.com 新建项目
2. 按 [`docs/supabase-schema.sql`](docs/supabase-schema.sql) / [`docs/supabase-schema-extended.sql`](docs/supabase-schema-extended.sql) 建表并开启 RLS
3. 把 Project URL 与 anon key 填入 `local.properties`

**方案 B：阿里云 ESA + OSS（`esa/` 目录）**

1. 准备阿里云 OSS 私有桶
2. 准备环境变量（**不要写进代码**）：

```bash
export ALIYUN_AK_ID=...            # 发布用 RAM 账号
export ALIYUN_AK_SECRET=...
export OSS_BUCKET=...
export OSS_ACCESS_KEY_ID=...       # 桶读写用的子账号
export OSS_ACCESS_KEY_SECRET=...
export ANON_KEY=...                # App 内置的匿名 key
export AUTH_SECRET=...             # 或加 --rotate-auth-secret 自动生成
```

3. 部署：

```bash
python3 esa/deploy.py
```

部署脚本会把配置注入代码副本的 `INJECTED_CONFIG` 后上传；仓库里的 `esa/functions/api.js` 永远是空配置的干净版本。

4. 本地协议测试：

```bash
node esa/test/protocol-test.mjs
```

> 密钥文件与口令（`local.properties`、签名 keystore、服务端 `.env`）只存在于本地或部署环境，**不进源码仓库**。GitHub Release 成品 APK 内置 `SUPABASE_URL` 与设计上公开的 `SUPABASE_ANON_KEY`（匿名客户端 key，数据隔离靠数据库 RLS 与后端权限控制），因此成品安装后公共题库与云同步可直接使用。

---

## 目录结构

```
.
├── app-android/          安卓客户端
│   ├── app/src/main/java/cn/campuslink/app/
│   │   ├── data/         Room 实体/DAO、仓库、同步、导入解析、学习通、刷题
│   │   ├── notify/       前台服务、WorkManager、通知构建
│   │   └── ui/           Compose 界面 + ViewModel
│   └── local.properties.example
├── esa/                  云同步后端：阿里云 ESA 边缘函数（模拟 Supabase 协议）
│   ├── functions/api.js
│   ├── deploy.py
│   └── test/protocol-test.mjs
├── docs/                 设计文档（产品、架构、数据模型、UI 设计系统等）与界面截图
├── scripts/              运维脚本
└── README.md
```

---

## 文档导航

| 想了解 | 文件 |
|---|---|
| 设计思路总览（推荐先读） | [`docs/设计思路总览.md`](docs/设计思路总览.md) |
| 同步协议与表结构 | [`docs/SUPABASE-SYNC.md`](docs/SUPABASE-SYNC.md) |
| UI 设计系统 | [`docs/UI_DESIGN_SYSTEM.md`](docs/UI_DESIGN_SYSTEM.md) |
| 后端选型与踩坑 | [`esa/README.md`](esa/README.md) |
| 客户端构建细节 | [`app-android/README.md`](app-android/README.md) |
| 更新记录 | [`CHANGELOG.md`](CHANGELOG.md) |

---

## 已知限制

- 未上架应用商店，仅提供自签名 APK
- 节假日数据内置到 2026 年，之后需更新数据
- PDF 解析为自研轻量实现，复杂排版支持有限，复杂文件建议转 CSV / XLSX
- 小米 MIUI 对第三方通知横幅有系统白名单限制，非代码可解
- 底部导航磨砂为半透明玻璃质感（非系统级实时模糊），旧机型同样可用

---

## 许可

本项目为学习 / 个人项目，未附开源许可证。
