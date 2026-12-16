# Changelog

本文件记录 **TorrDeck** 双端（iOS / iPadOS 与 Android）的版本发布与重要变更。

## [1.0.1] - 2026-12-13

### iOS / iPadOS
- 采用 iOS 26 原生三栏悬浮底栏（数据 / 工具 / 设置），支持滚动自动收起与同排独立玻璃搜索按钮
- 新增「工具」与「设置」枢纽页（Hub）导航结构
- 新增红种角标策略（关闭 / 仅新增异常 / 始终显示）
- 关于页新增手动检查 GitHub Releases 新版本功能

### Android（双端合并与 1.0.1 对齐）
- 正式将 `TorrDeck-Android` 并入主仓库，统一双端功能与交互体验
- 手机端采用 Material 3 贴底 `NavigationBar`（3 标签：数据 / 工具 / 设置），平板端（`>= 600dp`）自动切换左侧 `NavigationRail`
- 种子列表顶栏支持内联展开搜索及收起后的活动筛选提示条
- 同步红种角标策略（关闭 / 仅新增异常 / 始终显示）与异常确认清零逻辑
- 新增基于 GitHub Releases API 的版本更新检查（点击下载直跳系统浏览器，无需额外安装权限）
- 体积与构建优化：移除 `material-icons-extended` 改为 `TorrDeckIcons.kt` 按需本地矢量图标，清理 `proguard-rules.pro` 整包 `-keep` 规则并开启 `packaging.dex.useLegacyPackaging = true`，将 Release APK 体积压缩至 ~3.3 MB
- 新增 `.github/workflows/build-apk.yml` 自动执行单元测试与 Release APK 构建

## [1.0.0] - Initial Release

### iOS / iPadOS
- 首次开源发布 TorrDeck（Swift 6 / SwiftUI Liquid Glass）
- 完整支持 qBittorrent WebUI API v2 与 Transmission JSON-RPC 双协议
- 支持多服务器分组、内外网双地址自动路由、自定义请求头与自签名证书放行
- 支持种子速率趋势图、多维筛选、批量操作、辅种保护删除与红种/Tracker 异常诊断中心
- 支持 WidgetKit 主屏与锁屏小组件、剪贴板智能嗅探与 JSON 配置备份导入导出（支持完整导出与脱敏导出）
