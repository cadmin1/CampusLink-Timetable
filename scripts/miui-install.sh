#!/bin/bash
# MIUI 的 USB 安装确认页是 10 秒倒计时，超时即自动拒绝（INSTALL_FAILED_USER_RESTRICTED）。
# 所以必须：发起安装 → 轮询确认页 → 解析「继续安装」(android:id/button2) 坐标 → 点击。
# 注意：绝不能点 do_not_ask_checkbox，勾上「不再提示」后安装会被静默拒绝，再也弹不出来。
ADB=/mnt/d/data/nixianggongju/android-sdk/platform-tools/adb.exe
D=${ADB_DEVICE:-127.0.0.1:5555}
APK=${1:-/data/local/tmp/cl.apk}
adb_() { "$ADB" -s $D "$@"; }

echo ">>> 发起安装 $APK"
adb_ shell pm install -r -g "$APK" > /tmp/inst_result.txt 2>&1 &
PID=$!

for i in $(seq 1 20); do
  sleep 0.5
  if ! kill -0 $PID 2>/dev/null; then
    echo ">>> 安装进程已退出（第 ${i} 次轮询，未抓到确认页）"; break
  fi
  F=$(adb_ shell dumpsys window 2>/dev/null | grep -i mCurrentFocus | tr -d '\r')
  case "$F" in
    *AdbInstallActivity*)
      adb_ shell uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1
      NODE=$(adb_ shell cat /data/local/tmp/ui.xml 2>/dev/null | tr '<' '\n' | grep 'resource-id="android:id/button2"')
      B=$(echo "$NODE" | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -1 | sed 's/bounds="//; s/[]"]//g')
      if [ -n "$B" ]; then
        X1=${B%%,*}; rest=${B#*,}; Y1=${rest%%,*}; rest=${rest#*,}
        X2=${rest%%,*}; Y2=${rest#*,}
        CX=$(( (X1 + X2) / 2 )); CY=$(( (Y1 + Y2) / 2 ))
        echo ">>> 第 ${i} 次轮询抓到确认页 bounds=$B → tap ($CX,$CY)"
        adb_ shell input tap $CX $CY
        break
      fi
      ;;
  esac
done

wait $PID 2>/dev/null
echo "=== 安装结果 ==="; cat /tmp/inst_result.txt
echo "=== 包状态 ==="; adb_ shell pm list packages | grep -i campus || echo "(未安装)"
