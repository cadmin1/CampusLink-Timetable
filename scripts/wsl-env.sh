#!/bin/bash
# WSL 侧构建环境（本机 Windows 的 Gradle 起不来，原因见文件末尾）
#
# 用法：
#   source scripts/wsl-env.sh          # 配好变量
#   gradle :app:testDebugUnitTest      # 直接跑
#
# 这个文件只解决「在哪跑」，不改项目本身。

export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME="$HOME/android-sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$HOME/tools/gradle-8.9/bin:$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"

# 复用 Windows 那套 SDK 里与平台无关的部分（platforms/android-35 的 android.jar 等），
# build-tools 必须用 Linux 版（Windows 版全是 .exe，Linux 下 AGP 会判定 corrupted）。
W=/mnt/d/data/nixianggongju/android-sdk
if [ -d "$W/platforms/android-35" ] && [ ! -e "$ANDROID_HOME/platforms/android-35" ]; then
  mkdir -p "$ANDROID_HOME/platforms"
  ln -sfn "$W/platforms/android-35" "$ANDROID_HOME/platforms/android-35"
fi
if [ -d "$W/platform-tools" ] && [ ! -e "$ANDROID_HOME/platform-tools" ]; then
  ln -sfn "$W/platform-tools" "$ANDROID_HOME/platform-tools"
fi

# ── 为什么不用 Windows 的 Gradle ────────────────────────────────────────
# 本机 Windows 的 IPv4 回环被黑洞（`ping 127.0.0.1` 100% 丢包，TCP 连自己
# 5 秒超时；IPv6 回环正常）。Gradle 每次构建都要 fork daemon / worker 进程，
# 再用回环 socket 连回去（java.nio.channels.Pipe 内部就是回环 TCP），
# 于是必然失败：
#   java.io.IOException: Unable to establish loopback connection
#     at java.nio.channels.PipeImpl$Initializer$LoopbackConnector.run
# 最小复现：`java PipeTest.java` 单行 Pipe.open() 即失败 —— 与 Gradle、与本项目无关。
# 强推 -Djava.net.preferIPv4Stack=true / JAVA_TOOL_OPTIONS / 跳过 javac 都无效。
# 换成 WSL 里的 Linux JDK 后 Pipe 与回环都正常，构建通过。
#
# ── 这套 SDK 是怎么拼出来的（重建时照做）────────────────────────────────
#   sudo apt-get install -y --no-install-recommends openjdk-17-jdk-headless
#   python3 -c "import zipfile;zipfile.ZipFile('/mnt/d/.../gradle-8.9-bin.zip').extractall('$HOME/tools')"
#   curl -o /tmp/bt35.zip https://mirrors.cloud.tencent.com/AndroidSDK/build-tools_r35_linux.zip
#   # 该包实际是 35.0.0，而项目要 35.0.1，需同时改两处标识（少改一处都会报
#   # "Failed to find Build Tools revision 35.0.1"）：
#   sed -i 's|path="build-tools;35.0.0"|path="build-tools;35.0.1"|' package.xml
#   sed -i 's/^Pkg.Revision=35.0.0/Pkg.Revision=35.0.1/' source.properties
