# 云同步接入 Supabase（免自建服务器）

> 目标：**不买服务器、不写后端、不配数据库运维**，只靠 Supabase 一个
> PostgreSQL 实例完成「登录 + 课表云同步」。
>
> 状态：**已开通**（2026-10-20）。项目 `kechengbiao`（东京区），表结构与 RLS 已部署。
>
> 已验证：注册、上传 13 门课、换设备恢复课表、RLS 隔离三条。
> 未验证：学期 / 作息 / 调课 / 待办 / 昵称的同步 —— 属于后来新增的范围，
> 代码与表都已就位，但当前网络对 `*.supabase.co` 项目域名 TCP 重置
> （`api.supabase.com` 管理域名通），跑不了真机验证。

---

## 为什么选它

| | 自建 NestJS | Supabase |
|---|---|---|
| 要买的资源 | 服务器 + PostgreSQL + 域名 + HTTPS | 无 |
| 后端代码 | 一整套（Controller/Service/鉴权/迁移） | 0 行，API 自动生成 |
| 权限隔离 | 自己写，写错就串数据 | **数据库层 RLS 强制**，App 无需可信 |
| 你的工作量 | 部署 + 排障（实测被云托管/数据库挡住两步） | 执行一段 SQL + 填两个 key |
| 免费额度 | 服务器要钱 | 500MB 库 + 5万月活，个人用不完 |

对课表这种数据量（一年几百行）和个人使用场景，免费额度等于无限。

---

## 你要做的三步（约 10 分钟）

### 第 1 步：建项目 ✅ 已完成

项目 `kechengbiao` 已建好（ref `your-project-ref`，东京区 ap-northeast-1）。
如果你要另建，步骤是：

1. 打开 <https://supabase.com>，用 GitHub 或邮箱注册
2. **New project**：名称随意，数据库密码让系统生成
3. Region 选 **Northeast Asia (Tokyo)** —— 国内直连延迟最低
4. 等约 2 分钟，项目变绿

### 第 2 步：建表（一段 SQL）✅ 已执行

1. 左侧 **SQL Editor** → **New query**
2. 把 `docs/supabase-schema.sql` **整段粘贴**进去，点 **Run**
3. 应看到 `Success. No rows returned`
4. 验证：再跑一遍文件最后那行自检 SQL，应返回一行 `own rows only`

### 第 3 步：把两个 key 填进项目

Supabase 控制台 → **Project Settings** → **API**，抄两个值：

| 抄什么 | 填到哪 | 本项目的实际值 |
|---|---|---|
| Project URL | `SUPABASE_URL=` | `https://your-project-ref.supabase.co` |
| `anon` `public` key | `SUPABASE_ANON_KEY=` | Project Settings → API → `anon` 那一条（`eyJ...` 开头，208 字符） |

`local.properties` 示例（文件不存在就新建，**已被 .gitignore 忽略**）：

```properties
SUPABASE_URL=https://your-project-ref.supabase.co
SUPABASE_ANON_KEY=<your-anon-key>
```

> **不要填 `service_role` / `sb_secret_` 开头的那把。** 那把能绕过 RLS，
> 打进 APK 等于把数据库大门钥匙发给所有人。`anon` / `sb_publishable_`
> 才是给客户端用的。

---

## 之后怎么用

填完 key 后**重新编译安装**（`./gradlew assembleDebug`）。App 行为：

| 场景 | 行为 |
|---|---|
| 未登录 | 全部本地，不联网（和现在一样） |
| 登录/注册 | 走 Supabase Auth（邮箱 + 密码） |
| 改了课表 | 自动上传（`syncState = PENDING_UPLOAD` 的行） |
| **换新设备登录** | **自动拉取云端全量**，课表出现在新设备上 |
| 两台设备同时改 | 版本号不一致的那条标为「冲突」，**不自动覆盖**，让你逐条选 |
| 删了一门课 | 墓碑同步，新设备上这门课也消失 |

「我的 → 课表同步 → 立即同步」按钮仍是手动触发入口。

---

## 安全模型（为什么 anon key 公开也没事）

`anon key` 会被打进 APK，反编译就能看到——**这是设计如此，不是漏洞**。因为：

1. 它只相当于「一把公众钥匙」，能到的所有表都开了 RLS
2. `timetable_entries` 的策略是 `user_id = auth.uid()`
   —— 没登录的人连一行都读不到，不是"读了但藏起来"，是**行不存在**
3. 登录后拿到的 access token 才带 `sub`（用户 ID），RLS 据此放行本人行
4. token 1 小时过期，Refresh Token 自动续

**唯一不能公开的是 `service_role` key**（绕过 RLS 的管理员钥匙）——
本项目用不到它，你也永远不要把它写进 App。

---

## 排障

| 现象 | 原因 | 处理 |
|---|---|---|
| 登录提示 `Invalid login credentials` | 邮箱未确认 | Supabase 默认开邮箱确认。测试期可关：Authentication → Providers → Email → 关掉 **Confirm email** |
| 同步转圈很久 |  Region 太远 | Project Settings → 迁移 Region（数据会清空重来） |
| `new row violates row-level security policy` | user_id 没带对 | 确认上传时带的是登录用户的 `sub`，代码已处理 |
| pull 拉不到旧数据 | 没执行完整 SQL | 重跑一遍 `supabase-schema.sql` |
| 注册报 `email_address_invalid` | 邮箱域名是保留域名 | `.local` / `.test` 会被拒。App 已改用 `@users.campuslink.app` |
| 上传报 `PGRST100 failed to parse filter` | upsert 参数名写错 | 是 `on_conflict=`（下划线），不是 `on-conflict=` |
| 登录后课表不出现 | 只上传没下载 | 现在登录成功会自动 pull；也可点「我的 → 课表同步 → 立即同步」 |

---

## 实测记录（2026-10-20）

在 MuMu 模拟器（Android 15）上完整跑通：

| 步骤 | 结果 |
|---|---|
| App 内注册 | ✅ 成功，身份显示 `testapp01@users.campuslink.app` |
| 点「立即同步」 | ✅ 13 门课上传到云端，触发器生成 server_version=1 与 updated_at |
| `pm clear` 清数据（模拟新设备） | ✅ 首页回到「还没有课程」空态 |
| 新设备登录同一账号 | ✅ 成功，**课表自动从云端恢复**（显示「人工智能应用导论 / 3C226 · 冯志林 · 1-16 周」） |

### RLS 隔离验证（用 API 直接测）

| 场景 | 期望 | 实际 |
|---|---|---|
| 用户 A 读自己的数据 | 有数据 | ✅ 读到 |
| 用户 B 读 A 的数据 | 空 | ✅ `[]` |
| 未登录（只带 anon key）读 | 空 | ✅ `[]` |
| 用户 B 伪造 `user_id` 写 A 的数据 | 403 | ✅ `new row violates row-level security policy` |

### 过程中修掉的三个真 bug

1. **`.local` 域名被 Supabase 拒绝** —— 原本约定「账号不含 @ 就补 @campuslink.local」，
   实测报 `email_address_invalid`（`.local` 是保留域名）。改用 `@users.campuslink.app`。
2. **upsert 参数名是 `on_conflict`** —— 写成 `on-conflict` 会报
   `PGRST100 failed to parse filter`。
3. **Supabase 分流加在了没人调用的函数上** —— AuthScreen 调的是 `doLogin()`，
   而分流加在了 `login()`（死代码）。结果配了 key 登录还是走旧后端、
   点按钮毫无反应。**改之前必须确认谁在调用。**


---

## 同步范围（v2，2026-10-20 晚）

云同步**不只同步课表条目**。以下六类数据全部进云端：

| 数据 | 表 | 为什么要同步 |
|---|---|---|
| 课表条目 | `timetable_entries` | 核心 |
| **学期 + 开学日** | `terms` | 换设备后不知道第几周，整张表都算错 |
| **自建作息表** | `period_schedules` | 提醒时间会整体错位 |
| **调课 / 停课** | `timetable_overrides` | 调课信息丢失最误导 |
| **待办** | `todos` | 换设备后待办白记 |
| **昵称** | `user_profiles` | 换设备后认不出"这是我那个号" |

**不同步**：提醒开关、静音、提前量 —— 通知权限是设备级的，换设备本来就要
重新授权，把开关同步过来只会造成"看起来开着却不响"。

### 合并规则（所有表统一）

| 本地状态 | 云端有 | 动作 |
|---|---|---|
| 本地没有 | 有 | 插入 |
| 本地干净（SYNCED） | 有 | 用云端覆盖 |
| 本地有未上传改动 | 有 | **跳过**，保留本地 |
| 任意 | 云端是墓碑 | 本地删除 |

第三条是红线：在设备 A 离线改的东西，不能被设备 B 的拉取吃掉。

### 删除怎么同步

本地删除 → 写墓碑（`local_tombstone`）→ 同步时以 `deleted_at` 推到云端 →
拉取时据此软删本地。

**之前有个 bug**：`pendingUpload()` 的 SQL 带 `deletedAt IS NULL`，
软删的行永远查不到 —— 删除永远不会同步到云端，换设备后被删的课会复活。
已加 `pendingDeletions()` 单独处理。

### 数据库结构

见 `supabase-schema-extended.sql`（5 张新表 + 各自的 RLS 策略 + 索引）。
执行顺序：先 `supabase-schema.sql`，再 `supabase-schema-extended.sql`。
