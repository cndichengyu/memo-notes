# 构建环境示例。复制一份为 tools/env.sh（已在 .gitignore 中），改成你自己的路径后：
#   source tools/env.sh
# 也可以不用这个脚本，直接用 Android Studio 打开项目。

DEV_ROOT=${DEV_ROOT:-$HOME/android-dev}      # SDK、Gradle 缓存、模拟器都放这里（可放移动硬盘）

export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}   # JDK 21
export ANDROID_HOME=$DEV_ROOT/sdk
export ANDROID_SDK_ROOT=$ANDROID_HOME
export ANDROID_AVD_HOME=$DEV_ROOT/avd
export GRADLE_USER_HOME=$DEV_ROOT/gradle
# 国内网络可用腾讯云 SDK 镜像（sdkmanager 用）
export SDK_TEST_BASE_URL=https://mirrors.cloud.tencent.com/AndroidSDK/
export PATH=$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH
