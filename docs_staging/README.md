# 阅读器 App (`io.github.mcank845.reader`) — v1.9.2

纯原生 Java Android 电子书阅读器（支持 TXT / EPUB / PDF、书架分组与批量导入/导出/删除、书内/书架搜索、OpenAI 兼容 TTS 朗读、Zip 备份恢复、长按划词笔记与段落书签及 MD/TXT 导出、本地阅读统计、自定义阅读背景、集成 Tomato 本地下载器）。

## 构建说明
- 正式未签名 APK：`./gradlew :app:assembleRelease -x lintVitalRelease --offline --no-daemon`
- 开发者调试 APK（含 `127.0.0.1:17891` 调试服务）：`./gradlew :app:assembleDebug -PdevDebug=true --offline --no-daemon`
- 全模块单元测试：`./gradlew :app:testDebugUnitTest :epubkit:testDebugUnitTest :pdfkit:testDebugUnitTest --offline --no-daemon`
