// 根构建脚本：集中声明插件版本（各模块裸 apply）
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("com.android.library") version "8.7.3" apply false
}

tasks.register("cleanAll", Delete::class) {
    delete(rootProject.layout.buildDirectory)
}
