<p align="center">
  <a href="https://www.xunlys.top/"><img src="desktop_studio/src-tauri/icons/icon.png" width="136" height="136" alt="追番喵官网"></a>
</p>

<h1 align="center">追番喵 AniMeow</h1>

<p align="center">
  <strong>追到第几集，读到哪一章？</strong><br>
  在手机和电脑上管理动画、真人影视、书籍、游戏与音声，离线也能记录进度。
</p>

<p align="center">
  <a href="https://github.com/xunlys7930/AniMeow/releases/tag/android-v2.4.0"><img src="https://img.shields.io/badge/Android-2.4.0-11755F?style=flat&amp;labelColor=24384E" alt="Android 2.4.0"></a>
  <a href="https://github.com/xunlys7930/AniMeow/releases/tag/desktop-v2.4.0"><img src="https://img.shields.io/badge/Windows-2.4.0-23669F?style=flat&amp;labelColor=24384E" alt="Windows 2.4.0"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-B6434C?style=flat&amp;labelColor=24384E" alt="MIT 许可证"></a>
</p>

<p align="center">
  <a href="https://www.xunlys.top/">官网</a> ·
  <a href="#下载安装">下载</a> ·
  <a href="#跨端备份">跨端备份</a> ·
  <a href="#从源码构建">构建</a> ·
  <a href="https://github.com/xunlys7930/AniMeow/issues">反馈</a>
</p>

## 下载安装

| 2.4.0 安装包 | 系统要求 |
| --- | --- |
| [**Android&nbsp;APK**](https://github.com/xunlys7930/AniMeow/releases/download/android-v2.4.0/AniMeow2.4.0.apk) | Android 8.0 及以上 |
| [**Windows&nbsp;EXE**](https://github.com/xunlys7930/AniMeow/releases/download/desktop-v2.4.0/AniMeow-Studio-Setup-2.4.0-x64.exe) | Windows 10/11 x64，需 WebView2 |

[查看更新日志与其他附件](https://github.com/xunlys7930/AniMeow/releases) · [官网备用下载](https://www.xunlys.top/#download)

## 从第一集到第二遍

**刚开始追一部番**，可以搜索作品加入收藏，也可以从 Bangumi 导入已有记录。看完点一下「+1 集」，点错了可以撤销。忘了打卡，就在日历里选中那一天补记。

**想重看一遍**，新建重看轮次就能从第一集重新开始。每轮按集记录，第一次看完的日期和进度依然保留。

**本机和 Bangumi 都改过收藏**，可以按字段双向合并动画的状态、集数、评分、标签和短评。比如在手机上写了短评，又在 Bangumi 标记了新一集，可以保留手机上的文字，只同步最新进度。

### 在手机上随手记录

- **收藏与日历**　用系列和标签整理作品，在日历中查看放送、提醒和自己的观看足迹。
- **实景编辑**　直接在页面上移动、缩放组件。网格、列表和紧凑视图可以各自保存卡片样式。
- **阅读**　打开本地 TXT 或 EPUB，调整字体、查看插图，也可以同步《开源阅读》的书架。

[查看手机界面](https://www.xunlys.top/#real-screens) · [浏览 Android 源码](android_app/)

### 在电脑上整理收藏

- **个人工作台**　用智能收藏夹聚合常看的作品，在画册、看板和列表间切换，按分类保存布局。
- **本机媒体库**　索引视频和音声，加载字幕，记录游戏时长。阅读器支持本地 TXT、EPUB 和离线续读。
- **快捷操作**　按 <kbd>Ctrl</kbd> + <kbd>K</kbd> 搜索命令，按 <kbd>Alt</kbd> + <kbd>Space</kbd> 记下刚想到的感想。

[查看桌面工坊](https://www.xunlys.top/#desktop-studio) · [浏览 Windows 源码](desktop_studio/)

## 跨端备份

1. 在原设备导出 `.animeow.zip` 备份，把文件复制到新设备。
2. 在新设备导入，先查看差异，再选择要恢复的内容。使用云端备份时也可以逐项处理冲突。
3. 核对收藏、进度、重看记录和标签。确认无误前，建议保留原设备上的数据和备份文件。

> **电子书原文件和本地媒体请单独备份。** 手机上的在线小说分卷阅读位置、电脑上的本机媒体库、游戏计时和 AI 会话也不随跨端备份迁移。

## 从源码构建

本仓库包含两个客户端的 2.4.0 源码、测试和构建资源。请从 `oss-release` 分支克隆。发行页自动生成的 **Source code** 压缩包对应打标签时的提交，可能早于这次源码更新。

```powershell
git clone --single-branch --branch oss-release https://github.com/xunlys7930/AniMeow.git
cd AniMeow
```

请保留两个工程的相对位置。桌面端编译时会读取 Android 工程里的[特摄条目清单](android_app/app/src/main/res/raw/tokusatsu_bangumi_ids.txt)。

<details>
<summary><strong>Android 手机端</strong></summary>

客户端使用 Kotlin、Jetpack Compose、Material 3、Room 和 Media3。准备 JDK 17 或更高版本和 Android SDK Platform 36。用 `ANDROID_HOME` 或 `android_app/local.properties` 中的 `sdk.dir` 指定 SDK 目录。

```powershell
cd android_app
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug --console=plain
.\gradlew.bat :app:assembleRelease --console=plain
cd ..
```

Release 构建默认未签名。自行分发时需使用自己的签名密钥。不同签名的 APK 无法直接覆盖官方安装包。

</details>

<details>
<summary><strong>Windows 桌面工坊</strong></summary>

桌面工坊使用 Rust、Tauri 2、React 19、TypeScript 和 SQLite。准备 Node.js 20 或更高版本、Rust stable（MSVC 工具链）、Visual Studio C++ 生成工具、Windows SDK 和 WebView2。在仓库根目录执行以下命令。

```powershell
npm --prefix desktop_studio ci
npm --prefix desktop_studio run typecheck
npm --prefix desktop_studio run test
cargo test --manifest-path desktop_studio/Cargo.toml -p animeow-core
cargo check --manifest-path desktop_studio/src-tauri/Cargo.toml
npm --prefix desktop_studio run build:exe
```

独立程序位于 `desktop_studio/target/release/animeow-studio.exe`。如需用 `npm --prefix desktop_studio run build:nsis` 制作支持自动更新的安装包，请先配置自己的更新签名及分发地址。

</details>

<details>
<summary><strong>可选服务与密钥配置</strong></summary>

- 记录收藏、管理进度和使用本地备份都可以离线完成。云端同步、在线检索等功能需要相应服务。
- Android 的 `CLOUD_API_BASE` 和 `API_TOKEN` 默认留空。可通过 Gradle 属性、环境变量或本机的 `android_app/local.properties` 配置。公网地址需使用 HTTPS。
- 如需使用 AI 助手，可自行配置模型。Android 使用 Android Keystore，Windows 使用 DPAPI 保护本机保存的密钥。
- 编入客户端的配置可以被提取。请勿在客户端中存放管理员密钥，也不要提交本机配置、账号令牌或签名私钥。

</details>

## 反馈与许可

遇到问题时，请在 [Issues](https://github.com/xunlys7930/AniMeow/issues) 附上平台、系统版本、应用版本和复现步骤。提交前请遮住截图里的账号、私人收藏和访问令牌。

客户端源码采用 [MIT 许可证](LICENSE)。本仓库不包含服务端、用户数据、签名私钥、设计原稿或实际播放来源配置。播放相关测试使用合成数据。

- 画质增强着色器改编自 [Anime4K](https://github.com/bloc97/Anime4K)（MIT，Copyright 2019–2021 bloc97），授权声明保留在各 `.glsl` 文件中。
- Android 内置 Noto Sans SC、Noto Serif SC 和 LXGW WenKai Lite 子集字体，遵循 SIL Open Font License 1.1。详见[字体授权与来源](android_app/app/src/main/assets/font-licenses/)。
- 感谢 Jetpack Compose、AndroidX Media3、Room、Tauri、React、hls.js、jassub 等开源项目。
