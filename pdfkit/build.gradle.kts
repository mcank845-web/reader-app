// pdfkit 模块：Android library（Java only），minSdk 26（跟整机一致）
plugins {
    id("com.android.library")
}

android {
    namespace = "io.github.mcank845.pdfkit"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            // android.util.Log 等桩方法在 JVM 上返回默认值而不是抛异常
            isReturnDefaultValues = true
        }
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    // JVM 单测：错误码 / 参数校验 / close 幂等 / 页码越界 / 渲染尺寸计算
    // （渲染本身依赖 PdfRenderer 原生实现，JVM / Robolectric 都跑不了，
    //  只能真机 demo 验收 —— 见任务书第 5 节）
    testImplementation("junit:junit:4.13.2")
}
