# 把同步后端放到国内边缘加速（EdgeOne / 阿里云 DCDN）

> **已改用更彻底的方案：`esa/README.md`（阿里云 ESA 函数 + 边缘存储）。**
> 本文保留作为"只加速、不迁数据"的对照方案 —— 它需要 Supabase 原样留在境外，
> 而现在数据与计算都在国内边缘，不再依赖跨境链路。

> 目的：解决手机网络到 `*.supabase.co` 被 TCP 重置（`ERR_CONNECTION_RESET`）的问题。
> 结论：**可行，而且这是标准解法**。但真正的门槛不是技术，是 **ICP 备案**。

---

## 0. 先搞清楚一件事：要"部署"的不是后端

边缘加速（EdgeOne / DCDN）是**加速层，不是服务器**。Supabase 的后端（Auth + PostgREST + PostgreSQL）
仍然在东京，你不需要动它一行代码、一行数据。

要做的事只有三件：

1. 买/用一个自己的域名，完成 **ICP 备案**；
2. 在 EdgeOne 里加一个子域名（如 `api.example.com`），**回源到 Supabase 项目域名**；
3. 把 App 的 `SUPABASE_URL` 换成 `https://api.example.com`，重新打包。

```
手机（国内）
   │  https://api.example.com  ← 证书是 EdgeOne 免费签发的
   ▼
EdgeOne 国内 POP（就近接入，TLS 在此终结）
   │  跨境专线回源（这正是付费买的东西）
   ▼
your-project-ref.supabase.co （东京，Supabase 原样不动）
```

为什么能绕过阻断：手机的 SNI 变成了 `api.example.com`（没人封它），
到 Supabase 的那一跳由 EdgeOne 自己的线路完成。

---

## 1. 前置条件（缺一不可）

| 条件 | 说明 | 阻塞程度 |
|---|---|---|
| **域名** | 需要一个可备案的域名（`.com`/`.cn`/`.app` 等） | 必须 |
| **ICP 备案** | EdgeOne「中国大陆可用区」或「全球可用区」的加速域名**必须备案**；未备案只能用「不含中国大陆」可用区，国内没有 POP，等于白买 | **最大阻塞，10~20 天** |
| **预算** | EdgeOne 个人版 29.9 元/月（含 50 GB 流量 + 300 万请求，中国大陆按 1:1 抵扣） | 低 |
| 云账号实名 | 腾讯云/阿里云需实名认证，且**备案主体要与域名持有者一致** | 必须 |

> 备案要求：备案需要一台境内服务器（轻量应用服务器即可，最低配约 60~90 元/月，或买 1 个月备案专用）。
> 备案通过后这台服务器可以退掉，只留域名。

**如果不想备案**，只有两条路：
- 手机侧挂代理（现在就能用，零成本）；
- 自建后端放境内服务器（见第 5 节，工作量大）。

---

## 2. 腾讯云 EdgeOne 配置（推荐）

### 2.1 添加站点
1. 控制台 → 边缘安全加速平台 EO → **添加站点**，填根域名（如 `example.com`）；
2. 接入模式选 **CNAME 接入**（不用改 DNS 服务器，最省事）；
3. 套餐选**个人版**（29.9 元/月）；
4. 按提示到域名 DNS 服务商添加 EdgeOne 给的 CNAME 记录。

### 2.2 添加加速域名（关键）
在站点下 → **域名管理 → 添加域名**：
- 加速域名：`api.example.com`
- 加速区域：**中国大陆可用区**（或全球可用区；未备案域名这里会拦）
- 源站配置：
  - 源站类型：**域名回源**
  - 源站地址：`your-project-ref.supabase.co`
  - 端口：`443`（HTTPS）
  - **回源 Host：`your-project-ref.supabase.co`** ← 最容易漏的一项，
    填错会 404（Supabase 网关按 Host 路由）
- 协议：回源 HTTPS，跟随客户端协议

### 2.3 HTTPS 证书
域名管理 → HTTPS 配置 → **申请免费证书**（EdgeOne 托管，自动续期）。
必须开，App 里是 https 请求。

### 2.4 缓存：全部关掉（第二个大坑）
本 App 的请求全是动态 API（`/auth/v1/*`、`/rest/v1/*`），**一条都不能缓存**：

- 缓存配置 → 关闭「缓存遵循源站」的默认缓存规则；
- 添加规则：路径 `/auth/*` 与 `/rest/*` → **不缓存**（绕过缓存）；
- 关闭「离线缓存」「智能压缩」对 API 的影响可忽略，但**不要开"缓存预刷新"类功能**。

> 若缓存误开：登录接口被缓存会导致不同用户拿到同一个 token（串号），
> 这是最严重的事故形态，配置完必须用第 3 节的脚本验收。

### 2.5 其他建议
- 关闭「页面优化」（HTML 压缩/图片处理对 JSON API 无意义，反而可能改坏响应）；
- 开启「智能加速 / 动态加速」（默认随套餐启用）；
- 不需要 WebSocket（本 App 是纯 REST 同步）。

---

## 3. 验收（配置完立刻跑）

```bash
# 1) 证书与连通性：期望 401（说明 TLS 通、请求到达了 Supabase 的 auth 网关）
curl -s -o /dev/null -w "%{http_code}\n" https://api.example.com/auth/v1/health

# 2) 确认响应来自 Supabase 而不是缓存：连续两次，带 apikey 应返回同样的 JSON
curl -s https://api.example.com/auth/v1/health -H "apikey: <ANON_KEY>" | head -c 200

# 3) 确认没有被缓存（关键）：响应头不应有 x-cache: HIT / Age
curl -sI https://api.example.com/rest/v1/timetable_entries -H "apikey: <ANON_KEY>" | grep -iE "cache|age"
```

期望：1) 返回 `401`；2) 返回 Supabase 的 JSON 错误体；3) 没有 `Age` 或 `x-cache: HIT`。

---

## 4. App 侧切换（改一个值 + 重新打包）

同步地址是编译期注入的，只有一个来源：

```
app-android/local.properties
SUPABASE_URL=https://api.example.com      # ← 改这里
SUPABASE_ANON_KEY=<不变>
```

然后：

```bash
cd app-android
JAVA_HOME="D:\data\nixianggongju\jdk\jdk-17.0.20.1+1" \
ANDROID_HOME="D:\data\nixianggongju\android-sdk" \
/d/data/nixianggongju/gradle/gradle-8.9/bin/gradle.bat --no-daemon :app:assembleRelease
```

产物 `app/build/outputs/apk/release/app-release.apk`，复制到 `dist/` 即可。

> **代码零改动**：客户端所有请求都是 `"$url/auth/v1/..."`、`"$url/rest/v1/..."`，
> 只要 `SUPABASE_URL` 换了，全部跟着走。anon key 与域名无关；
> Supabase 签发的 JWT 里 `iss` 仍指向 supabase.co，但 PostgREST 不校验 iss，不影响。

**换域名后的兼容性**：老版本 App 仍然打 supabase.co，能连的继续能用；
新版本打自己的域名。两者读写同一套数据库，数据互通。

---

## 6. 阿里云对应产品（备选，配置项一一对应）

阿里云侧用 **DCDN 全站加速**（或 ESA 边缘安全加速），要点与 EdgeOne 完全对应：

| EdgeOne | 阿里云 DCDN / ESA |
|---|---|
| 添加站点 + CNAME 接入 | 添加域名，CNAME 接入 |
| 加速区域：中国大陆可用区 | 加速区域：**仅中国内地**（同样要求备案） |
| 源站：域名回源 + 回源 Host | 源站信息：**域名源站**，回源 Host 填 Supabase 域名 |
| HTTPS 免费证书 | 证书管理：申请免费 DV 证书 |
| 缓存规则关掉 `/auth/*`、`/rest/*` | **缓存配置：动态加速，关闭缓存**（关键） |

两者价格量级相近（按流量计费或套餐制），选哪家看有没有现成账号。

---

## 7. 风险清单

1. **备案是硬门槛**：没备案 → 只能用不含大陆的可用区 → 问题依旧。别先买套餐。
2. **缓存必须关**：API 被缓存会导致登录串号，属于灾难级配置错误，验收脚本必跑。
3. **回源 Host 必须对**：填成本域名会 404。
4. **Supabase 免费项目会休眠**：长期无访问会暂停，恢复需在控制台点一下；
   前置加速层不影响这个机制。
5. **流量估算**：一次同步约 5~20 KB，50 GB/月够 250 万~1000 万次同步，个人/小范围使用绰绰有余。
6. 备案主体、域名持有者、云账号实名必须一致，否则备案会被驳回。

---

## 8. 现在就能做 / 需要你决定

**不需要等备案就能做的**：
- 决定域名（买或复用现有）；
- 决定用哪家云（有账号的那家）；
- 确认是否要我先加一个「同步地址可配置」的隐藏设置页（不重新打包也能切地址）。

**必须你本人操作的**（涉及账号与实名）：
- 域名注册、ICP 备案、云账号实名、EdgeOne/DCDN 下单与站点接入。

配置完成后把加速域名给我，我改 `local.properties`、重新打包并跑第 3 节验收。
