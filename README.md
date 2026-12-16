<div align="center">

<img src="TorrDeck-iOS/TorrDeck/Resources/Assets.xcassets/app_logo.imageset/app_logo.png" width="96" height="96" alt="TorrDeck Logo" />

# TorrDeck

**qBittorrent / Transmission 远程管理客户端（iOS & Android）**

本地保存配置 · 无账号无订阅 · 原生双端实现

![Platform](https://img.shields.io/badge/Platform-iOS%2026%2B%20%7C%20Android%2010%2B-0A84FF?style=flat-square)
![Swift](https://img.shields.io/badge/Swift-6.0-F05138?style=flat-square&logo=swift&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0%20%7C%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)
![License](https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square)

</div>

---

## 简介

**TorrDeck** 是一款面向 **qBittorrent** 与 **Transmission** 的原生远程管理客户端：iOS 端基于 **Swift 6 / SwiftUI（Liquid Glass）**，Android 端基于 **Kotlin / Jetpack Compose（Material 3）**。

适合在局域网管理 NAS 下载机，或在公网反代下巡检数千个保种任务。所有服务器地址与登录凭证只保存在本机，不包含账号体系、云同步、广告或任何付费功能。

---

## 界面预览

> 注：截图中已开启服务器地址隐藏，并打码处理了种子名称和 Tracker 链接。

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

## 功能特性

### 1. 协议支持
- **qBittorrent（WebUI API v2）**：Cookie 会话登录、`sync/maindata` 增量轮询、分类与标签、队列调整、单种限速与分享率/做种时长限制、自动种子管理（AutoTMM）、超级做种、强制开始、顺序下载、首尾块优先、文件树与优先级、Peer 列表与单 IP 封禁、Tracker 增删改、`.torrent` 原文件导出、备用限速、服务端偏好设置与日志查看。
- **Transmission（JSON-RPC）**：HTTP Basic Auth、`X-Transmission-Session-Id` 会话握手与重试、种子启停/校验/汇报/删除、队列移动、标签（Labels）、重命名与路径迁移、单种限速与分享率设置、文件优先级、Tracker 管理、Peer 查看、备用限速与会话参数设置。

### 2. 多服务器与内外网切换
- **多机分组与排序**：支持添加多台 qBittorrent / Transmission 服务器，支持自定义分组、拖拽排序、设默认服务器，以及一键隐藏真实域名/地址方便截屏。
- **内外网自动切换**：单台服务器可同时填写局域网地址与主地址（公网）。连接 Wi-Fi 或 VPN 时优先试连局域网，不通或超时自动切回主地址并冷却防抖；移动网络下直接走主地址，网络变化时自动重探。
- **反代与自签证书**：支持自定义 HTTP 请求头，并可按「全部线路 / 仅公网 / 仅内网」设定生效范围（适配反代鉴权等场景）；每台服务器可单独开关自签 TLS 证书放行。

### 3. 种子管理、批量操作与辅种保护
- **速率趋势与多维筛选**：内置实时上传/下载速度趋势图，支持按状态、分类、标签、Tracker 组合筛选与搜索，可选显示筛选交叉计数与总体积。
- **批量操作**：多选模式下可批量开始、暂停、强制汇报、重新校验、删除，以及批量修改分类、标签、保存路径、限速和 Tracker。
- **辅种检测与安全删除**：删种时自动检查同服辅种，提供「仅无辅种时删本地文件」「同时删除辅种」「删除前汇报」等默认策略，避免误删共享数据。

### 4. 红种与 Tracker 诊断
- **两种扫描模式**：提供「智能快扫」（只扫无工作 Tracker 与报错任务，适合保种数量较多时使用）和「全量深扫」（逐一检查范围内全部任务，覆盖暂停任务和备用 Tracker 报错）。
- **异常自动归类**：将异常归类为已删种/未注册/未过审、Passkey/鉴权异常、汇报超时、连接被拒、限流/客户端受限、本地文件错误等类别，支持按错误类型或站点汇总。
- **批量处理**：在诊断页直接批量强制汇报、替换 Passkey 或 Tracker 域名，或在辅种保护下清理已删种任务。

### 5. 数据总览与桌面小组件
- **全服数据总览**：汇总展示所有服务器的实时上传/下载速率、剩余空间、任务分布，以及按站点/状态维度的统计图表。
- **双端小组件**：内置「**全服速率总览**」与「**单服务器状态**」两款小组件——iOS 端基于 WidgetKit 覆盖主屏（小/中/大号）与锁屏（圆形/矩形/行内），长按可切换监控服务器；Android 端基于 Jetpack Glance 提供多尺寸桌面小组件，点击可切换或刷新目标。

### 6. 快捷添加与系统联动
- **剪贴板链接识别**：识别 `magnet://` 磁力链、独立 InfoHash（40 位 Hex / 32 位 Base32，自动转磁力链）和 `.torrent` 链接；提供「静默胶囊」（避免切回前台弹系统读取提示）与「自动解析」两种模式。
- **系统唤起**：支持直接打开 `magnet://`、`torrdeck://` 链接和本地 `.torrent` 文件（Android 同时支持从系统分享菜单接收链接或种子文件）。
- **添加选项**：添加时可配置保存路径、分类、标签、暂停添加、跳过校验、AutoTMM、顺序下载、首尾块优先与单种限速。

### 7. 界面定制与实用功能
- **三栏导航与快捷搜索**：双端统一采用「数据 / 工具 / 设置」三栏主导航：iOS 端为 iOS 26 原生悬浮底栏（滚动自动收起）和同排玻璃搜索按钮；Android 端手机用底部 `NavigationBar`、平板切换左侧 `NavigationRail`，并在种子列表顶栏内联展开搜索。底栏红种角标默认关闭，可选「仅新增异常」或「始终显示」。
- **主题与壁纸**：支持浅色 / 深色 / 跟随系统、预设与自定义主题强调色、背景壁纸裁剪与不透明度调节，并遵循系统「降低透明度」设置。
- **备份、日志与更新检查**：支持导出 JSON 格式「完整备份（含密码与敏感请求头）」和「脱敏备份」；内置运行日志（内存保留最多 500 条，不落盘，凭证自动脱敏）；关于页提供仓库入口和手动检查 GitHub Releases 新版本。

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

- **iOS / iPadOS**：iPhone 或 iPad，需 **iOS 26.0 / iPadOS 26.0** 及以上
- **Android**：Android 手机或平板，需 **Android 10（API 29）** 及以上
- **下载器服务端**：
  - qBittorrent（启用 WebUI，支持 API v2）
  - Transmission（启用 RPC）

---

## 安装方式

### Android 安装
1. 在本仓库的 **Releases**（或 GitHub Actions 的 **Build & Package TorrDeck Android** 构建产物）下载最新的 `TorrDeck-*-android.apk` 直接安装（已启用 R8 裁剪、本地按需图标与 DEX 压缩）。
2. 从源码构建（需 JDK 21 与 Android SDK 35）：
   ```bash
   cd TorrDeck-Android
   ./gradlew testDebugUnitTest assembleRelease
   ```
   GitHub Actions 工作流 [.github/workflows/build-apk.yml](.github/workflows/build-apk.yml) 会在 `ubuntu-latest` Runner 上自动执行单测并打包 Release `.apk`。

### iOS 安装

TorrDeck 当前不上架 App Store，可通过以下方式安装到 iPhone / iPad：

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

用 Xcode 26 打开生成的 `TorrDeck-iOS/TorrDeck.xcodeproj`，在 **Signing & Capabilities** 中为自己的 Apple ID / Team 配置签名（同时为主 App `TorrDeck` 与小组件扩展 `TorrDeckWidgetExtension` 修改 Bundle Identifier 前缀及对应的 App Group 标识），连接真机即可编译运行。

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

GitHub Actions 工作流 [.github/workflows/build-ipa.yml](.github/workflows/build-ipa.yml) 会在 `macos-26` Runner 上自动执行单元测试并打包无签名 `.ipa`。

---

## 项目结构

```text
TorrDeck-iOS/
├── project.yml              # XcodeGen 工程配置（权威来源）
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

- **本地保存**：服务器配置、应用设置与自定义壁纸均只保存在本地设备，不上传至任何第三方服务器。
- **系统级加密存储**：服务器密码与敏感自定义请求头在 iOS 端通过系统 **Keychain**（`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`）加密存储，在 Android 端通过系统 **Android Keystore (AES-256-GCM)** 加密存储，写入失败时显式报错且绝不静默降级为明文落盘，也不会写入日志。
- **备份安全提示**：支持基于 **PBKDF2-HMAC-SHA256 + AES-256-GCM** 的口令加密配置备份导出与跨端恢复（推荐用于含密码备份）；同时保留「明文完整导出」与不含密码/敏感头的「脱敏导出」以兼容旧备份与结构分享。
- **Peer 归属地查询**：在种子详情页查看 Peer 归属地时，默认会将公网 Peer 的 IP 发送至第三方公共查询接口（主接口 `ip9.com.cn`，失败时回退 `ipwho.is`），可在「应用设置」中随时关闭；私网与非公网段（`10.0.0.0/8`、`172.16.0.0/12`、`192.168.0.0/16`、`100.64.0.0/10` CGNAT/Tailscale、`127.0.0.0/8`、`169.254.0.0/16`、`fc00::/7`、`fe80::/10` 及 IPv4 映射私网地址）均在本地直判，不对外发送。
- **手动检查更新**：仅在关于页点击「检查更新」时请求 GitHub 公开仓库 Releases 接口比对版本号，平时不会后台联网。
- **无账号、无追踪**：不含账号体系、统计埋点、广告或付费功能。

---

## 反馈与贡献

欢迎提交 Issue 反馈问题或建议，也欢迎发起 Pull Request。贡献代码前请确认：
- **iOS 端**：保持零第三方运行时依赖与 Swift 6 严格并发编译通过；改动工程结构时同步更新 `TorrDeck-iOS/project.yml`（不要提交 `*.xcodeproj`），纯逻辑改动补充 `TorrDeckTests` 单测。
- **Android 端**：保持 API 29+ 编译通过；新增图标按需放入 `TorrDeckIcons.kt`（不引入全量 `material-icons-extended`），引擎或界面改动同步补充或更新 `app/src/test` 单测。

版本变更记录见 [CHANGELOG.md](CHANGELOG.md)。

---

## 开源协议

本项目基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 协议开源。你可以自由使用、修改和分发本软件，衍生或修改后的分发版本同样须以 GPL-3.0 协议开源并保留原始版权声明。
