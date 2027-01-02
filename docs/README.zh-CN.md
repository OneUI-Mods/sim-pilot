# SIM Pilot

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/sim-pilot?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/sim-pilot/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/sim-pilot/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/sim-pilot/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/sim-pilot?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/sim-pilot/releases/latest)
![One UI 7, 8, 9](https://img.shields.io/badge/One_UI-7%20%7C%208%20%7C%209-6750a4?style=flat-square)

[日本語](../README.md) | [English](../README.en.md) | [한국어](README.ko.md) | **简体中文** | [繁體中文](README.zh-TW.md) | [Русский](README.ru.md) | [Português (BR)](README.pt-BR.md) | [Bahasa Indonesia](README.id.md) | [Türkçe](README.tr.md) | [Español](README.es.md)

一款面向双卡设备的工具，可分别管理移动数据、通话和短信的默认 SIM 卡，并通过对比信号与通信质量自动切换移动数据 SIM 卡。

## 开机后自动启动

**设置**中的**开机后自动启动**默认开启；如果您此前手动关闭过，则会保持关闭状态。设备开机后仅恢复您已启用的监测与 Wi-Fi 切回功能，不会更改各功能开关、权限或锁屏限制。即使关闭自动启动，打开应用后仍可恢复这些功能。

## 主要功能

- 支持手动切换，以及在通信质量下降时自动切换。
- 连接 Wi-Fi 时，可分别为移动数据、通话和短信指定要切回的默认 SIM 卡。
- 显示各张 SIM 卡的信号、基站小区与通信质量信息（支持 Android 16 和 One UI 7/8/9 环境下的 `SignalStrength` 回退获取）。
- 支持月度套餐、自定义周期、多笔流量叠加包及手动输入剩余流量的套餐管理。
- 通话期间抑制切换；具备连续判定、冷却时间、迟滞阈值、防乒乓反复切换、按候选卡退避以及手动切换后临时保持等保护机制。
- 在执行临时切换前先核验通信质量，避免仅因信号格下降而触发不必要的切换。当系统网络验证结果更新较慢时，通过不会挂起的有界探测直接测试实际连通性。
- 测速时在获得足够数据的情况下，优先采用排除初始建连等待时间后的稳态传输速率。
- **省电模式（类似 5G 自动的智能 4G 控制）**：通过 Shizuku / Sui 仅使用 Android 的 `ALLOWED_NETWORK_TYPES_REASON_POWER`，在不覆盖用户首选网络类型（`REASON_USER`）的前提下，在连接 Wi-Fi、息屏（15 秒宽限）、高速移动（小区切换频率检测与 3 分钟保持）及低电量（≤20%，≥25% 或充电时解除）时自动限制并恢复 5G NR，支持目标 SIM 选择、通话中保护与可靠自动恢复。
- 省电与流量优化：息屏期间暂停监测；关闭自动切换（仅启用 Wi-Fi 切回）时抑制不必要的唤醒；在省电模式与高速移动期间自动降低定期测速、候选 SIM 检测与无线刷新频率；稳定连接 Wi-Fi 时降频至 5 分钟间隔并抑制蜂窝网络触发；设备重启或应用更新后自动恢复运行。
- 查看并导出保存在设备本地的诊断日志。
- **首页**、**无线网络**、**设置**三个界面基于 Jetpack Compose 与 Material 3 构建。**设置**中的 **Material You**（默认开启）可通过 Dynamic Color 依据壁纸自适应主题色；关闭后恢复默认蓝色主题。
- 进入**设置** → **许可证**即可在单一全屏列表中查看 SIM Pilot 本体与开源库信息，支持按名称、许可证或 ID 搜索，点开详情页即可阅读完整许可证文本或复制到剪贴板。
- **完整支持 10 种语言**：支持日语、英语、韩语、简体中文、繁体中文、俄语、葡萄牙语（巴西）、印度尼西亚语、土耳其语和西班牙语，并适配 Android 13 及以上版本的应用独立语言设置（`locales_config.xml`）。

## 适用环境与初始设置

需要运行 Android 12（API 31）及以上版本、支持 `arm64-v8a` 的双卡双待双通/双卡双待（DSDV）设备，以及 Shizuku 或 Shizuku Plus。已兼容 Android 16 与 One UI 7/8/9，且仅启用在当前设备上检测到可用切换方式的功能。

稳定版 `v1.12.2` 的目标 SDK 为 API 37。发布版 APK 通过 R8 进行代码压缩并移除未使用资源，且仅打包受支持的 10 种语言区域（`en` / `ja` / `ko` / `zh-CN` / `zh-TW` / `ru` / `pt-BR` / `id` / `tr` / `es`）以控制安装包体积。

1. 从 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [GitHub Releases](https://github.com/OneUI-Mods/sim-pilot/releases/latest) 安装发布版 APK。
2. 启动 Shizuku 并授权 SIM Pilot 访问。
3. 授予电话和位置权限，按需将应用加入电池优化白名单。
4. 在**设置**中确认质量判定条件、连接 Wi-Fi 时的行为以及流量套餐设置。
5. 开启**自动切换移动数据 SIM 卡**。

## 流量消耗与限制

通信质量测量会消耗网络流量。连接 Wi-Fi 期间会停止自动故障切换与蜂窝网络触发，息屏期间会暂停监测与网络测速。切换或对比过程中网络可能会短暂中断。尽管通话期间会抑制切换，但并不能保证所有通信应用完全不中断。

系统对剩余流量的统计存在延迟。账单及准确剩余流量请以运营商查询结果为准，必要时可使用手动剩余流量功能。即使开启了自动恢复，在 Shizuku 启动之前切换操作也会保持等待。

## 隐私与停用

诊断日志仅保存在设备本地，不会记录电话号码、ICCID 或 IMEI。但日志包含运营商名称、信号数值、小区标识、流量统计与切换记录，分享前请先检查内容。连通性检测使用 Android 连接检测端点，速度测试使用 Cloudflare Speed Test。

如需停止自动切换，请关闭对应开关；必要时请手动恢复移动数据、通话和短信的默认 SIM 卡。

## 开发者指南与许可证

构建步骤、内部架构与验证方法请参阅[开发者指南（日语）](development.md)，所用工具版本请参阅[构建环境](build-environment.md)。提交问题反馈请前往 [Issues](https://github.com/OneUI-Mods/sim-pilot/issues)，并附上设备型号、系统及目标应用版本与复现步骤。

如 [LICENSE](../LICENSE) 所述，SIM Pilot 本体保留所有权利（**All rights reserved**）。仓库公开并不代表授予再分发许可。第三方组件许可请参阅 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)。

[OneUI Mods 应用列表](https://github.com/OneUI-Mods)

## 支持开发

如果这个项目对你有帮助，欢迎通过 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的开发工作。

[![支持开发](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
