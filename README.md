# AniMeow（追番喵）

<div align="center">

离线优先、跨端互通的个人动画、书籍、游戏与音声记录与策展工具。

![Android](https://img.shields.io/badge/Android-v2.3.3-3DDC84?style=flat-square&logo=android&logoColor=white)
![Windows Studio](https://img.shields.io/badge/Windows_Studio-v2.3.24-0078D4?style=flat-square&logo=windows&logoColor=white)
![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)
![Platform](https://img.shields.io/badge/Platform-Android_8.0%2B_%7C_Windows_10%2B-lightgrey?style=flat-square)

[官网下载](https://www.xunlys.top) · [GitHub Releases](https://github.com/xunlys7930/AniMeow/releases) · [核心特性](#核心特性) · [跨端数据互通](#跨端数据互通) · [从源码构建](#从源码构建) · [开源许可与致谢](#开源许可与致谢)

</div>

---

## 双端版本与下载速览

| 平台 | 目录 | 当前开源版本 | 技术栈 | 系统要求 | 发行版 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Android 手机端** | `android_app/` | `v2.3.3` | Kotlin / Jetpack Compose / Material 3 / Room / DataStore / Media3 / WorkManager | Android 8.0 (API 26)+ | [android-v2.3.3](https://github.com/xunlys7930/AniMeow/releases/tag/android-v2.3.3) |
| **Windows 桌面工坊** | `desktop_studio/` | `v2.3.24` | Rust / Tauri 2 / React 19 / TypeScript / SQLite | Windows 10/11 x64 (WebView2) | [desktop-v2.3.24](https://github.com/xunlys7930/AniMeow/releases/tag/desktop-v2.3.24) |

---

## 核心特性

### Android 手机端（`android_app/`）

- **多媒介收藏与精细记录**：支持动画、轻小说/漫画、游戏、音声四类记录；支持系列归组与长按拖动归组、标签配色与联合筛选、自定义状态、追番日历与按日期补录、提醒通知、统计仪表盘与个人神作榜。
- **资料检索与发现**：接入 Bangumi、AniList、VNDB、DLsite、trace.moe 公开接口；提供新番季度总览、今日放送，以及 Bangumi 收藏双向对比合并工作台。
- **阅读与观看体验**：内置本地 TXT / EPUB 小说阅读器（支持独立字体、插图总览、Novelia 下载管理与《开源阅读》书架同步）；支持应用内动画观看、离线缓存与可选 Lanczos / Anime4K CNN 画质增强着色器。
- **AI 伴看助手与角色陪伴**：支持接入 OpenAI 兼容、DeepSeek、Gemini 等自定义模型与多模型管理；区分「助手模式」与「角色聊天」双模式、括号旁白双色显示、分批整理提案与一键撤销；API Key 通过 Android Keystore 加密保存。
- **高度自定义外观**：提供现代与经典双前端风格、多套同源主题与渐变/流动强调色、3 款内置 OFL 开源字体、3 套原创矢量图标、自定义导航与预测性返回。

### Windows 桌面工坊（`desktop_studio/`）

- **五套结构级排版主题**：内置「文库活版」「作画律表」「银盐暗房」「秋叶原磁带机」「桧木书斋」五套主题，搭配无边框自绘顶栏与可拖拽悬浮属性检视器。
- **宽屏策展工作台**：提供律表（万行虚拟滚动）、状态看板与书脊画册三视图、全局快捷命令（`Ctrl+K`）、自定义状态与标签配色、多独立系统窗口编辑、Bangumi 标题对齐向导、数据透视年鉴与神作榜。
- **本机媒体与伴侣能力**：支持本机视频与 `RJ` 音声库索引、回环流媒体播放与 ASS/SRT 字幕、已绑定游戏退驻托盘静默计时、白名单本地播放器进度感知、`Alt+Space` 灵感速记与跨媒体角色关系画布。
- **桌面端 AI 智能体工作台**：支持 OpenAI 兼容、Gemini、Ollama 与 MCP 扩展；支持多自定义人设、防剧透绑定、多格式文件导入整理、确认卡片与一键撤销、桌面外独立悬浮球；云端会话与 API Key 经 Windows DPAPI 加密保护。

---

## 跨端数据互通

- **双库物理隔离**：`animeow.db`（22 张跨端核心表）负责动画/书籍/游戏/音声收藏、进度、系列、标签、角色与关系等通用数据；桌面端的 `desktop_local.db` 独立存放本机媒体库、游戏计时、速记与 AI 会话轨迹，互不污染。
- **离线备份与云端合并**：双端共用 `.animeow.zip` 原生备份格式，支持离线导入导出与按范围恢复；云端备份冲突支持按作品逐项选择保留或合并。
- **完全离线可用**：所有本地记录、导入导出、离线阅读与本地媒体播放均不依赖云端服务即可独立使用。

---

## 仓库目录结构

```text
AniMeow/
├── android_app/                Android 原生客户端（Kotlin + Jetpack Compose）
│   ├── app/src/main/           业务源码、Compose 界面与资源
│   ├── app/src/test/           JVM 单元测试
│   ├── app/src/androidTest/    Android 仪器化测试
│   └── test-fixtures/          合成数据库结构测试夹具
├── desktop_studio/             Windows 桌面工坊（Rust + Tauri 2 + React 19）
│   ├── crates/animeow-core/    纯 Rust 核心引擎、AI 智能体与单元测试
│   ├── src-tauri/              Tauri 2 宿主进程、托盘守护与 NSIS 打包配置
│   └── src/                    React 19 + TypeScript 前端工作台
├── LICENSE                     MIT 开源协议
└── README.md                   项目说明
```

---

## 从源码构建

### Android（`android_app/`）

环境要求：**Android SDK（`compileSdk 36`）** 与 **JDK 17+**（可使用 Android Studio 自带 JBR）。

```powershell
cd android_app
.\gradlew.bat :app:testDebugUnitTest --console=plain
.\gradlew.bat :app:assembleRelease --console=plain
```

正式版签名需使用仓库外的私钥 keystore。

#### 可选云端配置（Android）

本地资料库与离线功能不依赖云端服务。如需连接自建或官方云端接口，可通过 Gradle 属性、环境变量或未提交的 `android_app/local.properties` 提供：

```properties
CLOUD_API_BASE=https://your-server.example
API_TOKEN=replace-with-a-restricted-read-token
```

公网地址要求使用 HTTPS（仅本地回环与私有局域网允许 HTTP 调试）。请勿将特权凭据写入公开仓库或发行 APK；`BuildConfig` 字段可被反编译读取。

### Windows 桌面工坊（`desktop_studio/`）

环境要求：**Node.js 20+**、**Rust（stable，MSVC 工具链）** 与 **Windows WebView2 运行时**。

```powershell
cd desktop_studio
npm ci

# 运行 Rust 核心引擎测试
cargo test -p animeow-core

# 前端类型检查、单测与构建
npm run typecheck
npm run test
npm run build

# 构建内嵌前端资源的独立可执行程序（不要直接运行裸 cargo build --release）
npm run build:exe

# 构建 Windows x64 NSIS 安装包
npm run build:nsis
```

---

## 开源许可与致谢

- 本仓库采用 [MIT License](LICENSE) 开源。
- 后端服务与其他内部维护脚本暂不包含在本仓库中；客户端本地记录、导入导出与离线功能均可独立使用。
- 第三方开源组件与字体声明：
  - 画质增强着色器改编自 [Anime4K](https://github.com/bloc97/Anime4K)（MIT License，Copyright 2019–2021 bloc97），各 `.glsl` 文件内均保留完整授权声明。
  - Android 内置子集字体基于 Noto Sans SC、Noto Serif SC 与 LXGW WenKai Lite，均遵循 SIL Open Font License 1.1，授权全文见 `android_app/app/src/main/assets/font-licenses/`。
  - 感谢 Jetpack Compose、AndroidX Media3、Room、Tauri 2、React、hls.js、jassub 等开源项目。
