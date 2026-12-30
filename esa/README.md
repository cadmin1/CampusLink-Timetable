# CampusLink 同步后端 · 阿里云边缘函数 + OSS

用 **阿里云 ESA 边缘函数 + OSS 对象存储** 重写的云同步后端，对外模拟
Supabase 的协议子集（GoTrue + PostgREST），**App 端零改动**，只换域名。

- 线上地址：`https://api.example.edu`
- 函数：`<ROUTINE_NAME>`（ESA 边缘函数，生产环境已发布）
- 存储：OSS 桶 `<OSS_BUCKET>`（私有，杭州）
- 权限：RAM 子账号 `<OSS_RAM_USER>`，只允许该桶的 Get/Put/Head

## 为什么不是边缘存储（EdgeKV）

EdgeKV 是最终一致的，且只有 `get/put/delete`，**没有 list、没有 CAS**。
实测两个致命问题：

1. 写入后其他节点 30 秒到 2 分钟以上读不到，负缓存还会粘住 → 刚注册就登录会失败
2. 服务端"读-改-写"会用旧版本覆盖新数据 → 实测把课表覆盖成空

OSS 是**强一致**的，且支持 `If-Match` 条件写，正好当乐观锁。
实测：清空 App 数据后立刻登录，课程能马上拉回来。

## 为什么不能用 MySQL

需求里提到过"用边缘函数直连 MySQL"，实测**物理上不可行**：

| 检查项 | 结果 |
|---|---|
| 运行时 `connect` / `Socket` / `require` / `net` | 全部 `undefined`（无 TCP 能力） |
| `fetch('http://mysql-host.example.com:3311')` | `Direct access to privileged ports is not allowed: 3311` |
| 该库 443 / HTTP 端口 | 不可达（只有 3311 的 MySQL 协议） |

V8 隔离环境只提供 `fetch`，没有 socket API，MySQL 是 TCP 私有协议，
所以边缘函数连不了。要直连数据库只能用函数计算 FC 之类带 Node 运行时的产品。

## 数据布局

```
acct/{sha256(email)}.json   → 账号（盐、PBKDF2 哈希、令牌版本 tv）
data/{uid}.json             → 该用户六张表的全部数据
```

一个请求 = 1 次 GET（+ 1 次 PUT），边缘函数子请求上限 4，够用。

## 运行时约束（每条都对应一处设计）

| 约束 | 设计 |
|---|---|
| 入口 `export default { fetch(request, env, ctx) }` | Workers 风格，不是 `onRequest` |
| **出站会丢弃 `Authorization` 头** | OSS 一律用**预签名 URL**（签名放 query） |
| CPU 时间片 5/50/100ms | PBKDF2 10000 次（实测 7ms） |
| 子请求 ≤4 | 每次请求只碰 OSS 一两次 |
| 无环境变量配置 | 密钥/桶名由部署脚本注入 `INJECTED_CONFIG` |
| 代码包 4MB、仅 JS | 单文件零依赖 |

## OSS V4 预签名（踩过的三个坑）

1. 预签名时 **canonical headers 与 additional headers 都是空串**，不能写 `host:...`
2. 请求**不能带 `content-type`**——它是默认参与签名的头，带了必然失配
3. **canonical URI 要带桶名，实际请求路径不带**（虚拟主机风格），
   两边写成同一个会导致路径里出现两次桶名

## 本地测试

```bash
node esa/test/protocol-test.mjs
```

覆盖注册、登录、刷新、批量与单条 upsert、全量/增量拉取、墓碑、
六表往返、刷题七张表、用户隔离（含伪造 user_id）、登出令牌失效、
公共题库发布/搜索/下架、边界情况。

## 部署

```bash
# 1. 建桶 + RAM 子账号（只需一次，脚本未入库，按下面的变量清单手动建）
#    需要一个私有读写的 OSS 桶，以及只能读写这个桶的 RAM 子账号

# 2. 注入配置并发布（先安装 SDK：pip install alibabacloud_esa20240910 alibabacloud_tea_openapi）
export ALIYUN_AK_ID=... ALIYUN_AK_SECRET=...      # 发布用的账号（非桶账号，建议临时 RAM 子账号）
export OSS_BUCKET=... OSS_ACCESS_KEY_ID=... OSS_ACCESS_KEY_SECRET=...
export ANON_KEY=...                                # 与 App local.properties 的 SUPABASE_ANON_KEY 相同
export AUTH_SECRET=...                             # 不给就加 --rotate-auth-secret（会踢掉所有已登录用户）
export ADMIN_PASSWORD=...                          # 可选；至少 12 位，设置后启用 /admin 管理后台（只注入哈希）
export AI_BASE_URL=https://...  AI_API_KEY=...  AI_MODEL=...   # 可选
python deploy.py --dry-run                         # 先看校验结果
python deploy.py

# 3. 域名与路由（只需一次）
#    - create_record: api.example.edu → A 记录（proxied）
#    - create_routine_route: rule=(http.host eq "api.example.edu")
```

部署脚本做四件事：生成/复用 `AUTH_SECRET` → 把配置注入
`INJECTED_CONFIG` → **上传前校验密钥没有第二处出现** → 上传代码并发布到生产。

**仓库里的 `functions/api.js` 永远是空 `INJECTED_CONFIG` 的干净版本**，
注入只发生在内存副本上，所以密钥不会进 git。

### 公共题库（App 不自带题库）

App 安装包里**不包含任何题库**；公共题库完全由云端提供：

- `GET /public/v1/banks?q=关键词`：公共题库目录（只带 apikey，无需登录）
- `GET /public/v1/banks/{bank_id}`：题库详情（题库 + 题目）
- `POST /public/v1/share`：登录用户写入/撤销共享快照（`shared/banks/{id}.json` + `shared/codes/{code}.json`）
- `POST /public/v1/publish`：登录用户把题库发布/下架到公共目录（`public/catalog.json`）
- 存储：`public/catalog.json`（目录）+ `shared/banks/{bank_id}.json`（题库快照）

> 每个请求最多访问 OSS 4 次（ESA 边缘函数子请求上限）；分享/发布拆成两个接口就是为了不超限。

首次部署后，用仓库脚本把示例题库导入云端公共题库：

```bash
node scripts/seed-public-bank.mjs \
  --base https://api.example.edu \
  --anon-key <SUPABASE_ANON_KEY> \
  --file "docs/题库数据/人工智能应用导论_选择判断填空专项_539题.json" \
  --email seed-admin@example.edu --password <至少 8 位密码>
```

脚本会注册/登录发布账号、分批写入 539 题、写分享记录并发布到公共目录；
重复执行幂等。加 `--unpublish` 可从公共目录下架。

### 管理后台（/admin）

部署时设置 `ADMIN_PASSWORD` 后，访问 `https://api.example.edu/admin` 用该密码登录。
浏览器只保存 4 小时有效的管理令牌；密码本身只以 PBKDF2 哈希 + 随机盐写入线上配置，
不进源码、不进 OSS，明文也不会出现在网页里。

管理端功能：

- **用户**：按邮箱 / ID 搜索、查看注册时间和状态、禁用 / 启用账号、删除账号。被禁用的账号无法登录、刷新令牌或同步数据，旧令牌也会立即失效；删除账号只删除账号对象，用户数据文件保留，且需要二次确认。
- **公共题库**：搜索、推荐 / 取消推荐、下架 / 上架；「详情」预览前 100 题，长文本自动截断，图片不加载到管理页。下架只把题库标记为隐藏并撤销分享，不删除题目数据，列表里会以「已下架」保留，可随时点「上架」恢复；普通作者不能通过重新分享或重新发布绕过管理员的下架。
- 用户索引保存在 `admin/users.json`，是登录时补写的辅助索引；历史账号在按邮箱精确查询时也能直接读到。
- 自动「重建索引」依赖 OSS 子账号具备 `oss:ListObjects` 权限；当前线上子账号仅有 Get/Put/Head，因此历史账号暂时不能自动回填。需要在阿里云 RAM 控制台给该子账号追加一条仅允许列取 `<OSS_BUCKET>/acct/*` 的策略，或让用户重新登录一次以补写索引。

管理接口（都需要 `Authorization: Bearer <管理令牌>`，不需要 App apikey）：

- `POST /admin/api/login`
- `GET /admin/api/users?q=...`、`POST /admin/api/users`（`{ email, action: "disable" | "enable" }`）
- `POST /admin/api/users/reindex`（`{ start_after }`）：分批从 `acct/` 重建用户索引，每次请求只处理一个账号，符合 ESA 子请求上限
- `POST /admin/api/users/index`（`{ email }`）：按邮箱补写单个账号到用户索引，用于没有 `ListObjects` 权限时手动恢复列表
- `GET /admin/api/banks?q=...`、`POST /admin/api/banks`（`{ bank_id, action: "feature" | "unfeature" | "unpublish" | "publish" }`；上架旧数据时可带 `share_code`）
- `GET /admin/api/banks/{bank_id}`：题库详情预览；已下架的题库仍在管理列表中，可直接查看。兼容旧数据时可带 `?share_code=...` 读取已从目录移除的题库快照。

登录失败 5 次会按来源 IP 锁定 15 分钟。未配置 `ADMIN_PASSWORD` 时管理页仍可打开，
但登录接口返回 503，不会影响 App 的任何功能。

### 题库网页端（/quiz）

访问 `https://api.example.edu/quiz` 即可打开与 NO课表 App 联动的网页题库端（手机/桌面自适应，支持浅色/深色）。
网页端与 App 共用同一个账号体系和同一份云端数据（`data/{uid}/quiz_*.json`，字段与 App 的
PostgREST 行完全一致），所以：

- 在 App 里生成/导入的题库，网页端刷新就能看到；网页端的作答、错题、收藏、练习记录 App 同步后也能看到；
- 账号就是 App 里的用户名/邮箱 + 密码（用户名自动映射到 `@users.campuslink.app`）；
- 登录态是 HMAC 签名的 HttpOnly Cookie（7 天）；退出登录会让账号令牌版本 +1，App 与网页同时下线。

网页端功能：我的题库列表、题库详情（搜索/题型筛选/答案展开）、顺序/随机练习（单选/判断点选即判，
多选/填空/简答提交后判）、简答自评、错题本（连续答对 2 次自动掌握，可手动标记掌握）、收藏、
公共题库浏览/预览/导入副本、练习记录、公开/私有切换。

接口（都走 Cookie 会话，未登录返回 401；除 `/quiz` 页面外不要求 apikey）：

- `GET /quiz`：网页端页面
- `POST /quiz/api/login` / `POST /quiz/api/signup` / `POST /quiz/api/logout`
- `GET /quiz/api/state`：我的题库列表 + 错题/收藏计数
- `GET /quiz/api/bank?bank_id=`：题库详情 + 题目列表
- `POST /quiz/api/practice`：`{ kind: "answer" | "session" | "wrong", ... }` 单表写入
- `GET /quiz/api/sessions`、`GET /quiz/api/wrong-list`、`GET /quiz/api/favorites`
- `POST /quiz/api/wrong`（标记掌握）、`POST /quiz/api/favorite`（收藏/取消）
- `POST /quiz/api/bank/visibility`：公开/私有切换
- `GET /quiz/api/public?q=&bank_id=`、`POST /quiz/api/public`（`phase: "bank" | "questions"` 两段式导入）

> 子请求预算：每个接口控制在 authUser(1) + 读/写 ≤3 次 OSS 访问内；公共题库导入拆成两段，
> 每段 ≤3 个子请求，符合 ESA 边缘函数 4 个子请求上限。

本地测试：`node esa/test/quiz-web-test.mjs`（协议级，56 项）；`node esa/test/local-server.mjs 8791`
可把函数包成真实 HTTP 服务在浏览器里打开 `http://127.0.0.1:8791/quiz` 调试。

### AI 对话代理

`POST /ai/v1/chat` 是 OpenAI 兼容的转发，key 只存在于边缘函数里，绝不下发到 App：

- 登录用户带 `Authorization: Bearer <JWT>`，游客带 `X-Anon-Key: <ANON_KEY>`
- 配额在服务端按身份 + 全局两层记账，存在 OSS 里，客户端改不了
- 上游地址和 key 都不会出现在任何响应或错误信息里（有单测覆盖）
- `GET /ai/v1/probe` 用来确认线上到底配没配：只回 `hasApiKey`/`hasBaseUrl` 这类布尔值

没有配置 `AI_BASE_URL` / `AI_API_KEY` 时，聊天接口返回 503 而不是崩掉，
App 会退回到本地规则生成的计划骨架。

## 验收

```bash
bash scripts/verify-edge-endpoint.sh https://api.example.edu --signup
```

真机验证（已通过）：注册 → 加课 → 同步（0 待同步）→ 清空 App 数据 →
**立刻**登录 → 课程 1 门已拉回。

## 已知限制

- 刷新令牌是自签的（无状态），登出时把账号 `tv` 加一作废，**access token 无法撤销**，
  7 天后自然过期
- 单用户数据上限 4MB（课表几千门课才会碰到）
- 未做请求限流；如需防刷可在 ESA 控制台配速率限制规则
