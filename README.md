# A.M.T. · 哮喘管理终端

**Asthma Management Terminal** 是一款面向个人日常使用的离线 Android 应用。它把早晚峰流速、用药、不适和就诊检查记录集中在手机上，便于回看变化、整理复诊资料。应用支持单人档案，无需注册账号。

## 下载与安装

在本仓库的 **Releases → v1.2.0 → Assets** 下载 `AMT-1.2.0.apk`，在手机上打开安装。最低安装版本为 **Android 8.0（API 26）**。用药提醒可以在系统通知设置中管理，精确闹钟权限关闭时，提醒可能延迟。

已安装使用同一签名的 A.M.T. 旧版时，可以直接选择「更新」并保留已有记录。1.2.0 已核对与 1.1.0 的包名和签名一致，覆盖更新及导出保存仍待真机复测。

## 主要功能

| 页面 | 可以做什么 |
| --- | --- |
| 首页 | 查看今日早晚测量和维持用药打卡状态，快速记录峰流速、不适及缓解用药，查看在用药罐估算余量。 |
| 控制状况 | 补录或更正早晚峰流速（PEF），查看趋势、日／7 日／30 日变异率和数据覆盖率。配置个人行动计划后可查看分区和相关提示。 |
| 用药管理 | 管理维持处方版本，逐剂打卡并设置本地通知。为缓解药罐记录用药或试喷流水，按已知用量估算剩余喷数。 |
| 就诊与复查 | 整理就诊时间线，手动录入 FeNO、血嗜酸粒细胞、IgE 和肺功能结果，比较可比指标并关联不适、处方调整。 |
| 档案与行动计划 | 保存个人档案和医生制定的行动计划。条件符合时显示人群预测峰流速。可在「导出记录」中按分类导出 TXT 或 Markdown。 |

不适记录可以区分日间和夜间，汇总症状、疑似诱因与睡眠影响，并关联既有的缓解用药记录。导出时可以任选峰流速、发作与不适、用药和检查指标变化，所选分类的全部历史记录写入一个文件。

## 数据与用途

记录保存在设备上的应用私有存储。发布 APK 无联网权限，关闭自动备份，并将应用数据排除在 Android 的云备份和设备迁移之外。手动导出时，由你在系统文件选择器中指定保存位置。导出文件包含个人健康信息，请在分享前核对内容。

本应用用于记录、提醒和复诊沟通。诊断、处方及行动计划请遵循医嘱。

## 从源码构建

工程使用 Kotlin、Jetpack Compose、Room 和 Gradle Wrapper。准备 **JDK 17、Android SDK Platform 35 和 Build Tools 35.0.0**。在 Android Studio 打开仓库根目录，或将 `ANDROID_HOME` 指向本机 Android SDK 后使用命令行。首次构建需要下载 Gradle 和依赖。

Windows PowerShell

```powershell
.\gradlew.bat :app:assembleDebug :app:testReleaseUnitTest
```

macOS 或 Linux

```sh
./gradlew :app:assembleDebug :app:testReleaseUnitTest
```

调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。生成发布构建可运行 `:app:assembleRelease`。仓库中的发布构建默认生成未签名 APK，分发时需要使用发布者自己的密钥签名。

## 文档

- [功能设计与数据处理规则](docs/功能设计.md)
- [版本更新记录](CHANGELOG.md)

## 许可证

项目采用 **MIT + NO CLAUDE License（MITNC-1.0）**。完整授权条款见 [LICENSE](LICENSE)。
