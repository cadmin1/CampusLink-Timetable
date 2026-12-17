#!/usr/bin/env bash
# 切换同步后端地址并重新出包。
#
# 用法：
#   ./switch-sync-host.sh https://api.example.com
#   ./switch-sync-host.sh https://api.example.com --no-build   # 只改配置不打包
#   ./switch-sync-host.sh --restore                            # 回滚到上次备份
#
# 做的事：
#   1. 备份 local.properties → local.properties.bak（仅首次）
#   2. 改写其中 SUPABASE_URL 一行（其它配置原样不动）
#   3. 构建 release，把 APK 复制到 dist/，文件名带上域名便于区分
#
# 为什么只改这一个值就够：客户端所有请求都是 "$url/auth/v1/..."、
# "$url/rest/v1/..."，anon key 与域名无关，Supabase 侧无需任何改动。

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROPS="$SCRIPT_DIR/local.properties"
BACKUP="$SCRIPT_DIR/local.properties.bak"

JAVA_HOME="${JAVA_HOME:-D:\\data\\nixianggongju\\jdk\\jdk-17.0.20.1+1}"
ANDROID_HOME="${ANDROID_HOME:-D:\\data\\nixianggongju\\android-sdk}"
GRADLE="${GRADLE:-/d/data/nixianggongju/gradle/gradle-8.9/bin/gradle.bat}"

die() { echo "错误：$*" >&2; exit 1; }

[ -f "$PROPS" ] || die "找不到 $PROPS"

case "${1:-}" in
  ""|-h|--help)
    sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'
    exit 0
    ;;
  --restore)
    [ -f "$BACKUP" ] || die "没有备份文件 $BACKUP"
    cp "$BACKUP" "$PROPS"
    echo "已回滚 local.properties"
    exit 0
    ;;
esac

NEW_URL="$1"
shift || true
NO_BUILD=0
for arg in "$@"; do
  [ "$arg" = "--no-build" ] && NO_BUILD=1
done

case "$NEW_URL" in
  http://*|https://*) ;;
  *) die "地址要以 http:// 或 https:// 开头，收到：$NEW_URL" ;;
esac
NEW_URL="${NEW_URL%/}"

# ---- 1. 备份（只在第一次做，避免把已经改过的文件当成"原始配置"）----
[ -f "$BACKUP" ] || cp "$PROPS" "$BACKUP"

# ---- 2. 改写 SUPABASE_URL ----
CURRENT="$(grep -E '^SUPABASE_URL=' "$PROPS" | head -1 | cut -d= -f2- || true)"
if [ "$CURRENT" = "$NEW_URL" ]; then
  echo "SUPABASE_URL 已经是 $NEW_URL，无需改动"
else
  # 用临时文件重写，避免 sed -i 在 Windows/Git Bash 下的编码坑
  TMP="$PROPS.tmp"
  awk -v url="$NEW_URL" '
    /^SUPABASE_URL=/ && !done { print "SUPABASE_URL=" url; done=1; next }
    { print }
    END { if (!done) print "SUPABASE_URL=" url }
  ' "$PROPS" > "$TMP"
  mv "$TMP" "$PROPS"
  echo "SUPABASE_URL：$CURRENT → $NEW_URL"
fi

if [ "$NO_BUILD" = "1" ]; then
  echo "已跳过构建（--no-build）"
  exit 0
fi

# ---- 3. 构建 + 出包 ----
echo "构建 release ..."
(
  cd "$SCRIPT_DIR"
  JAVA_HOME="$JAVA_HOME" ANDROID_HOME="$ANDROID_HOME" \
    "$GRADLE" --no-daemon :app:assembleRelease 2>&1 | tail -4
)

APK="$SCRIPT_DIR/app/build/outputs/apk/release/app-release.apk"
[ -f "$APK" ] || die "构建结束但没找到 APK：$APK"

HOST="$(echo "$NEW_URL" | sed -E 's#^https?://##; s#[/:].*$##')"
DIST="$SCRIPT_DIR/../dist"
mkdir -p "$DIST"
OUT="$DIST/课程表-v0.1.0-release-$HOST.apk"
cp "$APK" "$OUT"

echo
echo "完成：$OUT"
echo "验收：bash ../scripts/verify-edge-endpoint.sh $NEW_URL"
