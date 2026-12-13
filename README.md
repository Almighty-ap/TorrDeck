<div align="center">

<img src="TorrDeck-iOS/TorrDeck/Resources/Assets.xcassets/app_logo.imageset/app_logo.png" width="96" height="96" alt="TorrDeck Logo" />

# TorrDeck

**本地优先、原生 Liquid Glass 设计的 qBittorrent & Transmission 远程管理客户端**

专为 iOS / iPadOS 与 Android 打造 · 本地优先 · 无账号无订阅

![Platform](https://img.shields.io/badge/Platform-iOS%2026%2B%20%7C%20Android%2010%2B-0A84FF?style=flat-square)
![Swift](https://img.shields.io/badge/Swift-6.0-F05138?style=flat-square&logo=swift&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0%20%7C%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)
![License](https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square)

</div>

---

## 简介

**TorrDeck** 是一款双端原生编写的 BitTorrent 远程管理应用（iOS 端采用 **Swift 6 / SwiftUI Liquid Glass**，Android 端采用 **Kotlin / Jetpack Compose + Material 3**），同时支持 **qBittorrent** 与 **Transmission** 两大主流下载器。

无论你是在家里局域网管理 NAS 下载机，还是在外通过公网反代巡检数千个保种任务，TorrDeck 都力求提供流畅、安全且不打扰的原生体验——**所有服务器地址与凭证仅保存在你的设备本地，不包含任何账号体系、云端同步、广告或付费功能。**

---

## 界面预览

> 注：出于 PT 站点隐私保护，以下截图中已隐藏种子名称与 Tracker 链接，并开启了服务器地址隐藏。

<table>
  <tr>
    <td align="center" width="33%">
      <img src="assets/screenshots/overview.webp" alt="全服数据总览" width="250" />
      <br /><sub><b>全服数据总览</b></sub>
    </td>
    <td align="center" width="33%">
      <img src="assets/screenshots/torrents.webp" alt="种子列表与速度趋势" width="250" />
      <br /><sub><b>种子列表与速度趋势</b></sub>
    </td>
    <td align="center" width="33%">
      <img src="assets/screenshots/diagnostics.webp" alt="红种与 Tracker 诊断" width="250" />
      <br /><sub><b>红种与 Tracker 诊断</b></sub>
    </td>
  </tr>
</table>

---

## 核心特性

### 1. 双协议完整支持
- **qBittorrent（WebUI API v2）**：Cookie 会话登录、`sync/maindata` 增量同步轮询、分类与标签管理、队列调整、单种限速与分享率/做种时长限制、自动种子管理（AutoTMM）、超级做种、强制开始、顺序下载、首尾块优先、文件树与优先级、Peer 列表与单 IP 封禁、Tracker 增删改、`.torrent` 原文件导出、全局备用限速、服务端偏好设置与日志查看。
- **Transmission（JSON-RPC）**：HTTP Basic Auth、`X-Transmission-Session-Id` 自动握手与重试、种子启停/校验/汇报/删除、队列移动、标签（Labels）管理、重命名与路径迁移、单种限速与分享率设置、文件优先级、Tracker 管理、Peer 查看、全局备用限速与会话参数设置。

### 2. 多服务器管理与内外网智能切换
- **多机分组与拖拽排序**：支持添加多台 qBittorrent / Transmission 服务器，支持自定义分组、手柄拖拽排序、默认服务器，以及一键隐藏真实域名/地址保护截屏隐私。
- **内外网双地址自动路由**：单台服务器可同时填写内网地址与公网地址；处于 Wi-Fi / 有线网络时优先快速探测内网直连，不可达时自动回退公网并冷却防抖；纯蜂窝网络下直接走公网，网络环境变化时自动重探。
- **反向代理友好**：支持配置自定义 HTTP 请求头，并可按「全部线路 / 仅公网 / 仅内网」设定生效范围（适配反向代理鉴权等场景）；支持按服务器独立开关自签名 TLS 证书放行。

### 3. 种子管理、批量操作与辅种安全
- **速率趋势与多维筛选**：内置实时上传/下载速率趋势图，支持按状态、分类、标签、Tracker 等条件组合筛选与搜索，提供筛选交叉计数与体积统计。
- **高效批量操作**：多选模式下支持一键批量开始、暂停、强制汇报、重新校验、删除、修改分类/标签/保存路径、限速及批量编辑 Tracker。
- **辅种检测与安全删除**：删种时自动检测同数据的辅种任务，提供「仅无辅种时删除本地文件」「同时删除辅种」「删除前重新汇报」等可配置默认策略，避免误删保种数据。

### 4. 红种与 Tracker 异常诊断中心
- **双模式扫描**：提供「智能快扫」（优先检测无工作 Tracker 与报错任务，适配大批量保种规模）与「全量深扫」（覆盖暂停任务与多 Tracker 辅报错）。
- **智能故障归类**：自动将异常归类为已删种/未注册/未种审、Passkey/鉴权异常、汇报超时、连接被拒、限流/客户端受限、本地文件错误等类别，支持按异常类型或站点维度聚合。
- **一键急救**：针对不同故障直接提供批量强制汇报、批量替换 Passkey / Tracker 域名、以及联动辅种保护的安全清理。

### 5. 数据总览与桌面 / 锁屏小组件
- **全服数据仪表盘**：汇总展示所有服务器的实时上传/下载速率、剩余空间、任务分布与按站点/状态维度的可视化图表。
- **双端原生小组件**：内置「**全服速率总览**」与「**单服务器状态**」两款小组件——iOS 端基于 WidgetKit 覆盖主屏（小/中/大号）与锁屏（圆形/矩形/行内），自适应 iOS 26 Liquid Glass 外观；Android 端基于 Jetpack Glance 提供多尺寸桌面小组件与单机目标切换。

### 6. 快捷添加与系统集成
- **剪贴板智能嗅探**：自动识别 `magnet://` 磁力链、独立 InfoHash（40 位 Hex / 32 位 Base32 自动转为磁力链）与 `.torrent` 直链；支持「静默胶囊」（通过系统 `PasteButton` 避免弹窗打扰）与「自动解析」两种模式。
- **系统级唤起**：支持直接响应 `magnet://` 链接、`torrdeck://` 深链及系统「打开方式」导入本地 `.torrent` 文件。
- **完整添加选项**：添加时可配置保存路径、分类、标签、暂停添加、跳过校验、AutoTMM、顺序下载、首尾块优先与单种限速。

### 7. Liquid Glass 界面与个性化
- **原生底部栏与快捷搜索**：双端统一采用三栏主导航（数据 / 工具 / 设置）：iOS 端为 iOS 26 原生悬浮底栏（滚动自动收起）与同排独立玻璃搜索按钮；Android 端在手机上采用 Material 3 贴底 `NavigationBar`、平板上切换左侧 `NavigationRail`，并在种子列表顶栏支持内联展开搜索；红种角标统一支持「关闭 / 仅新增异常 / 始终显示」三档策略。
- **深度外观定制**：支持浅色 / 深色 / 跟随系统、预设与自定义主题强调色、主背景壁纸裁剪与不透明度调节，并尊重系统「降低透明度」无障碍设置。
- **配置备份、日志与更新检查**：支持 JSON 格式「完整备份（含密码与敏感头）」与「脱敏备份（不含敏感信息）」导入导出；内置应用运行日志（最多保留 500 条，敏感凭证自动脱敏），并在关于页提供公开仓库入口与手动检查新版本发行版。

---

## 协议能力对照

| 能力 | qBittorrent (WebUI API v2) | Transmission (JSON-RPC) |
| --- | :---: | :---: |
| 种子启停 / 校验 / 汇报 / 删除 | ✅ | ✅ |
| 增量同步 (`sync/maindata`) | ✅ | —（全量 RPC 同步） |
| 分类管理（Categories） | ✅ | —（使用标签 Labels） |
| 标签管理（Tags / Labels） | ✅ | ✅ |
| 重命名与路径迁移 | ✅ | ✅ |
| 队列排序 / 强制开始 / 顺序下载 | ✅ | ✅ |
| 单种限速 / 分享率与做种时长限制 | ✅ | ✅ |
| 自动种子管理 / 超级做种 / 首尾块优先 | ✅ | — |
| 文件树查看与下载优先级 | ✅ | ✅ |
| Tracker 增删改与红种批量诊断 | ✅ | ✅ |
| Peer 查看与 IP 归属地查询 | ✅ | ✅ |
| Peer 单 IP 封禁 | ✅ | — |
| `.torrent` 原文件导出 | ✅ | —（可复制磁力链接） |
| 备用限速切换与服务端设置 | ✅ | ✅ |
| 服务端运行日志查看 | ✅ | — |

---

## 系统要求

- **iOS / iPadOS**：iPhone 或 iPad，需 **iOS 26.0 / iPadOS 26.0** 及以上系统
- **Android**：Android 手机或平板，需 **Android 10（API 29）** 及以上系统
- **下载器服务端**：
  - qBittorrent（启用 WebUI，支持 API v2）
  - Transmission（启用 RPC）

---

## 安装方式

### Android 安装
1. 在本仓库的 **Releases**（或 GitHub Actions 的 **Build & Package TorrDeck Android** 构建产物）中下载最新的 `TorrDeck-*-android.apk` 直接安装（经 R8 精细裁剪 + 本地矢量图标 + DEX 压缩，Release APK 体积约 3.5 MB）。
2. 从源码构建（需 JDK 21 与 Android SDK 35）：
   ```bash
   cd TorrDeck-Android
   ./gradlew testDebugUnitTest assembleRelease
   ```
   仓库内置的 GitHub Actions 工作流 [.github/workflows/build-apk.yml](.github/workflows/build-apk.yml) 会在 `ubuntu-latest` Runner 上自动执行单测并构建 Release `.apk`。

### iOS 安装

TorrDeck 当前不提供 App Store 分发，可通过以下方式安装到 iPhone / iPad：

#### 方式一：下载无签名 IPA 自签安装（推荐）
1. 在本仓库的 **Releases**（或 GitHub Actions 的 **Build & Package TorrDeck iOS** 构建产物）中下载最新的 `TorrDeck-*-unsigned.ipa`。
2. 使用 **AltStore**、**SideStore** 或其他 iOS 自签工具导入并签名安装。

#### 方式二：从源码自行编译安装
需准备运行 **macOS** 与 **Xcode 26** 的开发机，以及 [XcodeGen](https://github.com/yonaskolb/XcodeGen)：

```bash
# 1. 安装 XcodeGen（若尚未安装）
brew install xcodegen

# 2. 生成 Xcode 工程
cd TorrDeck-iOS
xcodegen generate
```

随后用 Xcode 26 打开生成的 `TorrDeck-iOS/TorrDeck.xcodeproj`，在 **Signing & Capabilities** 中为你自己的 Apple ID / Team 配置签名（同时为主 App `TorrDeck` 与小组件扩展 `TorrDeckWidgetExtension` 修改 Bundle Identifier 前缀及对应的 App Group 标识），连接真机即可编译运行。

#### 命令行无签名构建与单测

```bash
cd TorrDeck-iOS
xcodegen generate

# 构建无签名 Release 包
xcodebuild build \
  -project TorrDeck.xcodeproj \
  -scheme TorrDeck \
  -configuration Release \
  -sdk iphoneos \
  -destination 'generic/platform=iOS' \
  CODE_SIGNING_ALLOWED=NO

# 运行单元测试（将 <SIM_UDID> 替换为本地 iOS 模拟器 UDID）
xcodebuild test \
  -project TorrDeck.xcodeproj \
  -scheme TorrDeck \
  -destination "platform=iOS Simulator,id=<SIM_UDID>" \
  CODE_SIGNING_ALLOWED=NO
```

仓库内置的 GitHub Actions 工作流 [.github/workflows/build-ipa.yml](.github/workflows/build-ipa.yml) 会在 `macos-26` Runner 上自动执行单元测试并打包无签名 `.ipa`。

---

## 项目结构

```text
TorrDeck-iOS/
├── project.yml              # XcodeGen 工程配置（单一事实来源）
├── TorrDeck/                # 主应用源码（Swift 6 / SwiftUI）
│   ├── Models/              # 服务器配置、种子模型、设置与日志模型
│   ├── Services/            # qB / TR 客户端、内外网路由、筛选与诊断引擎、持久化
│   ├── ViewModels/          # AppState 全局状态与轮询调度
│   ├── Views/               # 仪表盘、种子列表/详情、红种诊断、主题与设置界面
│   └── Resources/           # 图标、资源、Info.plist 与本地化配置
├── TorrDeckWidget/          # 主屏与锁屏小组件（WidgetKit / AppIntents）
├── TorrDeckShared/          # 主应用与小组件共享模型及数据容器
└── TorrDeckTests/           # 引擎逻辑与协议客户端单元测试

TorrDeck-Android/
├── app/
│   ├── build.gradle.kts     # Compose / Material 3 / R8 / DEX 压缩与签名配置
│   ├── proguard-rules.pro   # 精简 R8 规则（依赖各 AAR consumer rules）
│   └── src/main/java/.../
│       ├── core/            # 模型、双协议客户端、路由、诊断与筛选引擎、Keystore 持久化
│       ├── ui/              # M3 自适应导航壳、本地矢量图标、仪表盘/种子/工具/设置界面
│       └── widget/          # Jetpack Glance 桌面小组件与 WorkManager 刷新
└── app/src/test/            # JVM 单元测试与 Compose/Robolectric UI 测试
```

---

## 隐私与安全

- **本地优先**：所有服务器配置、应用设置与自定义壁纸均仅保存在你的设备本地，不上传至任何第三方服务器。
- **系统级加密存储**：服务器登录密码与标记为敏感的自定义 HTTP 请求头在 iOS 端使用系统 **Keychain**（`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`），在 Android 端使用 **Android Keystore + EncryptedSharedPreferences** 加密存储，均不会写入运行日志。
- **备份安全提示**：导出的「完整备份」JSON 文件包含明文密码与敏感请求头，请妥善保管；跨设备分享配置结构时建议使用「脱敏导出」。
- **Peer 归属地第三方接口说明**：在种子详情页查看 Peer 归属地时，应用仅会将目标公网 Peer 的 IP 地址发送至第三方公共查询接口（主接口 `ip9.com.cn`，失败时回退 `api.vv1234.cn`）以展示归属地信息；局域网与回环地址仅在本地识别，不对外发送。
- **手动版本检查说明**：在关于页点击「检查更新」时，应用才会向 GitHub 公开仓库 Releases 接口发起只读查询以比对最新版本号，平时不会在后台自动联网。
- **无账号、无追踪**：不包含账号体系、遥测统计、广告或任何付费功能。

---

## 反馈与贡献

欢迎提交 Issue 反馈问题或提出功能建议，也欢迎直接发起 Pull Request。贡献代码前请确保：
- **iOS 端**：保持 **零第三方运行时依赖** 与 **Swift 6 严格并发** 编译通过；修改工程结构请同步更新 `TorrDeck-iOS/project.yml`（不要提交自动生成的 `*.xcodeproj`），并为纯逻辑改动补充 `TorrDeckTests` 单元测试。
- **Android 端**：保持目标平台（API 29+）编译通过；新增图标统一按需提取至 `TorrDeckIcons.kt`（不重新引入全量 `material-icons-extended`），并为引擎或界面改动补充或更新 `app/src/test` 单元测试。

版本变更记录请参阅 [CHANGELOG.md](CHANGELOG.md)。

---

## 开源协议

本项目基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 协议开源。你可以自由使用、研究、修改和分发本软件，但任何基于本项目的修改或衍生分发作品同样必须以 GPL-3.0 协议开源并保留原始版权声明。

