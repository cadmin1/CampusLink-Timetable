#!/usr/bin/env bash
# 边缘加速接入验收。
#
# 用法：
#   bash scripts/verify-edge-endpoint.sh https://api.example.com
#   bash scripts/verify-edge-endpoint.sh https://api.example.com --signup
#
# 检查四件事，任一不过就说明配置有问题：
#   1. TLS 能通、请求真的到达了 Supabase（health 返回 401）
#   2. 响应体是 Supabase 的 JSON（不是 EdgeOne 的错误页）
#   3. 没有被缓存（无 Age / x-cache: HIT）—— 缓存了登录会串号，最严重
#   4. （可选）真实注册一次，验证 POST /auth/v1/signup 能穿过加速层

set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROPS="$SCRIPT_DIR/../app-android/local.properties"

BASE="${1:-}"
[ -z "$BASE" ] && { echo "用法：bash verify-edge-endpoint.sh https://api.example.com [--signup]"; exit 2; }
BASE="${BASE%/}"
SIGNUP=0
[ "${2:-}" = "--signup" ] && SIGNUP=1

ANON_KEY="$(grep -E '^SUPABASE_ANON_KEY=' "$PROPS" 2>/dev/null | head -1 | cut -d= -f2- || true)"
[ -z "$ANON_KEY" ] && { echo "错误：local.properties 里没有 SUPABASE_ANON_KEY"; exit 2; }

PASS=0; FAIL=0
ok()   { echo "  [通过] $*"; PASS=$((PASS+1)); }
bad()  { echo "  [失败] $*"; FAIL=$((FAIL+1)); }
info() { echo "  [信息] $*"; }

echo "验收目标：$BASE"
echo

# ---- 1. health 返回 401 = TLS 通且到达 Supabase ----
echo "1) 连通性与证书"
CODE="$(curl -s -o /tmp/_edge_health.txt -w '%{http_code}' --max-time 15 "$BASE/auth/v1/health" || echo 000)"
case "$CODE" in
  401) ok "GET /auth/v1/health → 401（TLS 通，已到达 Supabase 网关）" ;;
  000) bad "连不上（超时/重置）—— 加速域名未生效或回源未配好" ;;
  403) bad "403 —— 可能被 EdgeOne 的防护/WAF 拦了，检查防护策略" ;;
  404) bad "404 —— 回源 Host 大概率填错了，必须是 Supabase 项目域名" ;;
  *)   bad "返回 $CODE，预期 401" ;;
esac

BODY="$(head -c 200 /tmp/_edge_health.txt 2>/dev/null || true)"
case "$BODY" in
  *message*|*error*|*code*) ok "响应体是 JSON：${BODY:0:80}" ;;
  *html*|*HTML*)            bad "响应体是 HTML 页面 —— 加速层拦截或回源到了错误地址" ;;
  "")                        : ;;
  *)                         info "响应体：${BODY:0:80}" ;;
esac

# ---- 2. 缓存检查 ----
echo "2) 缓存（关键：缓存了 API 会导致用户串号）"
HEADERS="$(curl -sI --max-time 15 "$BASE/rest/v1/timetable_entries?select=entry_id" -H "apikey: $ANON_KEY" || true)"
if echo "$HEADERS" | grep -qiE '^age:'; then
  bad "响应头有 Age：$(echo "$HEADERS" | grep -i '^age:' | tr -d '\r') —— 被缓存了，必须关闭 /auth 与 /rest 的缓存"
elif echo "$HEADERS" | grep -qiE 'x-cache:[[:space:]]*HIT'; then
  bad "x-cache: HIT —— 命中缓存，必须关闭 /auth 与 /rest 的缓存"
else
  ok "未命中缓存（无 Age / x-cache: HIT）"
fi

# ---- 3. 鉴权穿透：带 anon key 访问 REST 应返回 200 或 401（取决于 RLS 与 token）----
echo "3) REST 接口穿透"
RCODE="$(curl -s -o /dev/null -w '%{http_code}' --max-time 15 \
  "$BASE/rest/v1/timetable_entries?select=entry_id&limit=1" -H "apikey: $ANON_KEY" || echo 000)"
case "$RCODE" in
  200|206) ok "GET /rest/v1/timetable_entries → $RCODE" ;;
  401|403) info "GET /rest/v1/timetable_entries → $RCODE（无用户 token，符合预期）" ;;
  000)     bad "REST 接口连不上" ;;
  *)       bad "GET /rest/v1/timetable_entries → $RCODE" ;;
esac

# ---- 4. 可选：真实注册 ----
if [ "$SIGNUP" = "1" ]; then
  echo "4) 真实注册（会创建一个测试账号）"
  TS="$(date +%s)"
  MAIL="probe${TS}@users.campuslink.app"
  SCODE="$(curl -s -o /tmp/_edge_signup.txt -w '%{http_code}' --max-time 20 \
    -X POST "$BASE/auth/v1/signup" \
    -H "apikey: $ANON_KEY" -H "Content-Type: application/json" \
    -d "{\"email\":\"$MAIL\",\"password\":\"probe${TS}pass\"}" || echo 000)"
  case "$SCODE" in
    200) ok "POST /auth/v1/signup → 200（注册链路通，测试账号 $MAIL）" ;;
    400|422) bad "注册被拒（$SCODE）：$(head -c 160 /tmp/_edge_signup.txt)" ;;
    000) bad "注册请求连不上" ;;
    *)   bad "POST /auth/v1/signup → $SCODE：$(head -c 160 /tmp/_edge_signup.txt)" ;;
  esac
fi

echo
echo "结果：通过 $PASS 项，失败 $FAIL 项"
[ "$FAIL" -eq 0 ] && { echo "结论：加速层配置正确，可以出包了。"; exit 0; } || { echo "结论：先按上面失败的项改配置，改完重跑。"; exit 1; }
