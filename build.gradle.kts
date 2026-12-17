plugins {
    id("com.android.application") version "9.5.3" apply false
    // AGP 9 内置 Kotlin 支持；这里只把 KGP 版本提升到与 Compose 编译器插件一致
    id("org.jetbrains.kotlin.android") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
