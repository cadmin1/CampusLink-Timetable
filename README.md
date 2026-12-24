# CampusLink 课程表

一个**安卓课程表 App**：把学校发的课表文件（PDF / Excel / CSV）导进手机，离线可用，可选跨设备云同步。

- 应用 ID：`cn.campuslink.app`
- 技术栈：Kotlin · Jetpack Compose · Room · WorkManager · OkHttp
- 平台：Android 8.0+（minSdk 26），targetSdk 35
- 状态：功能闭环，真机可跑；刷题支持中断续刷与学习模式、学习通作业/考试自动生成题库；未上架应用商店
- 成品：最新签名 APK 同时发布于 GitHub Releases 与归档 `成品/` 目录

> 界面截图：

| 今天视图 | 周视图（高亮即将上课） |
|---|---|
| ![今天视图](docs/images/today-view.png) | ![周视图](docs/images/week-view-highlight.png) |

---

## 功能

- **导入课表**：PDF（行式 / 转置表格两种排版）/ XLSX / CSV，自动识别课程名、教师、周次、节次、教室。解析在本机完成，文件不上传
- **三种视图**：今天 / 周视图（网格 + 时间轴两种样式）/ 待办
- **学期与周次**：设开学日 → 自动定位当前周；多学期切换
- **上课时间**：内置作息方案（通用 8:00 等）+ 自建作息表（13 节可自定义）
- **调课 / 停课**：单次课次覆盖（某周某天的课换时间或取消），按日期显示
- **待办**：关联课程、支持提醒
- **上课提醒**：前台服务 + WorkManager 双通路；常驻通知显示未来 8 小时课程/待办、48 小时作业；上课中显示横轴进度条
- **周末 / 节假日**：法定假日标「休」并压灰
- **学习通集成**：登录后读取作业、考试、章节任务点与综合成绩（WebView 内由用户自行登录）
- **云同步**：登录后课表 / 学期 / 作息 / 调课 / 待办跨设备同步；**离线优先**，改动排队等联网
- **刷题模块**：手动建题、CSV / XLSX / PDF / DOCX 导入、云端公共题库、即时判题、错题本、分享与发布
- **学习通自动生成题库**：从学习通作业 / 考试抓题在本机生成题库（不依赖云端），带进度条；题库与题目用稳定唯一标识增量更新，重复同步不重复加题；没有正确答案的题留空并显示「暂无标准答案」；自建题库可绑定课程
- **中断续刷**：每个题库独立保存题目进度与当前作答；有进度时按钮显示「继续答题」，可单独重置进度
- **学习模式**：题库内直接展开全部答案，支持按单选 / 多选 / 判断 / 填空 / 简答筛选，并搜索题干、选项、答案与解析
- **题目配图**：公共题库中的图片随题一起导入；刷题时显示题干图，答案图在判题后或学习模式显示
- **管理后台**：云端 `/admin` 网页可管理用户与公共题库，支持禁用账号、推荐/下架题库和预览题目

---

## 设计思路

### 最重要的取舍

| 取舍 | 选择 | 理由 |
|---|---|---|
| 云端优先 vs 本机优先 | **本机优先** | 课表含学号、姓名、院系；解析放本机，文件不出域。没网、没账号也应能用 |
| 谁来解析课表 | **本机解析**（PDF / XLSX / CSV 全在本地） | 服务端解析意味着上传个人课表文件，且离线不可用 |
| 状态容器 | **`AppViewModel` 主状态 + `LearnViewModel` 学习通** | 主流程共享状态远多于独立状态，集中管理；学习通是独立域，单独一个 ViewModel |

由此推出一条贯穿全项目的原则：

> **所有写操作先落本地（`syncState = PENDING_UPLOAD`），网络只是后置的搬运工。**
> 用户永远不用等网络；网络失败不阻塞任何本地功能。

### 分层

```
ui/screens/          Compose 页面（只画界面、只调 ViewModel）
       ↓
ui/AppViewModel.kt   主状态容器（课表 / 学期 / 待办 / 同步 / 导入）
ui/LearnViewModel.kt 学习通独立状态容器
       ↓
data/TimetableRepository.kt   本地 CRUD + 云同步编排（拉取 / 推送 / 冲突合并）
       ↓
data/local/          Room（显式迁移链，当前 version 14）
data/remote/         OkHttp（Supabase 协议客户端）
data/import/         课表文件解析（PDF / XLSX / CSV）
data/timetable/      纯逻辑：周次规则、冲突检测、课表组装、提醒排期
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
- `Tok.TypeScale`：8 档字阶（display 28 → micro 11）
- `Tok.Radii` / `Tok.Size`
- `AppColor`：语义色（`page / surface / inset / accent / danger / warning / success` 等）
- `CoursePalette`：课程色按名字哈希取名，同名永远同色；文字色按实际底色算对比度
- 共享组件在 `ui/theme/Components.kt`：按钮、卡片、列表行、页面头、弹层、开关行、提示块、标签、步进按钮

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
│   │   ├── data/         Room 实体/DAO、仓库、同步、导入解析、学习通
│   │   ├── notify/       前台服务、WorkManager、通知构建
│   │   └── ui/           Compose 界面 + ViewModel
│   └── local.properties.example
├── esa/                  云同步后端：阿里云 ESA 边缘函数（模拟 Supabase 协议）
│   ├── functions/api.js
│   ├── deploy.py
│   └── test/protocol-test.mjs
├── docs/                 设计文档（产品、架构、数据模型、UI 设计系统等）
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

---

## 已知限制

- 未上架应用商店，仅提供自签名 APK
- 节假日数据内置到 2026 年，之后需更新数据
- PDF 解析为自研轻量实现，复杂排版支持有限，复杂文件建议转 CSV / XLSX
- 小米 MIUI 对第三方通知横幅有系统白名单限制，非代码可解

---

## 许可

本项目为学习 / 个人项目，未附开源许可证。
