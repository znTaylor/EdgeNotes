# EdgeNotes

EdgeNotes 是一个社区独立开发的原生 Android 笔记客户端（Kotlin + Jetpack Compose），既支持连接自己部署的 [EdgeEver](https://github.com/tianma-if/edgeever) 服务端（Cloudflare 或 Docker），也支持无需任何服务器的纯本地模式。

- 包名：`io.github.zntaylor.edgenotes`（debug 构建为 `io.github.zntaylor.edgenotes.debug`，可与正式版共存）
- 最低系统：Android 10（API 29），target API 36
- 许可证：[GNU AGPL-3.0](LICENSE)（与上游 EdgeEver 一致；分发修改版或安装包时须同步提供对应源码）

## 核心特性

- **双存储模式与工作区隔离**：
  - 首次启动可选择「本地模式（纯离线本机存储、零网络请求）」或「连接自建 EdgeEver 服务」；
  - 两种模式工作区按 `scope` 完全隔离，可在设置页随时切换而不丢失本地数据或云端缓存；
  - 云端登录支持服务器地址 + 用户名密码，以及两步验证（TOTP 验证码或恢复码）。
- **多形态阅读与编辑**：
  - **富文本模式**：复用上游 TipTap 编辑器（表格、公式、代码块、Mermaid 等），支持在阅读态点击/双击后保持原滚动位置并精确定位光标进入编辑；
  - **大纲模式**：原生 Compose 实现的幕布风格树形大纲，支持多级缩进、折叠/展开、节点钻取聚焦、拖拽排序、行内格式化与多步撤销/重做；
  - **思维导图模式**：基于同一份 Markdown 树结构的交互式横向思维导图，支持双指缩放/平移及高清 PNG 导出分享；
  - **编辑增强**：正文实时字数统计（中英混排、自动剔除 Markdown 标记）、页内查找、系统字体 / 霞鹜文楷 v1.530 切换（离线可用）。
- **组织管理与离线同步**：
  - 多级笔记本树（记住各账户上次选中的笔记本）、标签管理、回收站、历史版本、模板、本地全文搜索、批量操作；
  - 接收系统分享导入文本与图片，支持长图及多格式导出；
  - 离线优先：所有笔记缓存在本机 SQLite（Room），云端模式下支持增量拉取、Outbox 待上传队列、冲突解决与 WorkManager 联网重试。
- **附件与多媒体**：
  - 支持拍照/相册插入图片、分片上传（`/api/v1/memos/:id/resource-uploads`）与本地缓存预览；
  - 支持语音速记与音频转写（云端模式）。
- **AI 能力（云端模式）**：
  - 笔记内 AI 助手：支持整篇处理与选中片段「询问 AI」（悬浮胶囊 + 系统选区菜单双入口），支持局部润色/替换与一键撤销；
  - AI 伴侣对话、提示词模板管理，以及客户端 AI 技能库（`SKILL.md` 导入与斜杠命令）。
- **外观、语言与安全**：
  - 支持浅色 / 深色 / 跟随系统，内置 7 套主题配色；
  - 支持简体中文与 English 界面语言（跟随系统，非中文默认英文，亦可在设置页随时切换）；
  - 登录会话使用 Android Keystore 加密存储，支持云端公开分享链接管理。

> 注：多维表格、海报、信息图、可视化图表等结构化笔记目前在客户端为只读展示，与上游 iOS 客户端一致。

## 目录结构

```text
app/src/main/java/com/nullptr/evernotes/
  data/
    ai/            笔记 AI 助手、AI 伴侣、技能库（SKILL.md）、语音转写
    api/           REST 客户端与数据模型（对应上游接口契约）
    db/            Room 数据库：本地镜像、同步元数据、待上传队列
    session/       登录会话（Android Keystore 加密存储）与模式定义
    share/         分享链接与多格式/长图导出辅助
    sync/          同步引擎：SyncEngine、OutboxFlusher、SyncCoordinator、SyncWorker
  editor/          WebView 编辑器宿主、JS 桥、本地资源缓存、字数统计与局部替换
  i18n/            双语（简体中文 / English）语言解析与实时切换
  outliner/        幕布风格大纲树模型、Markdown 双向编解码、思维导图布局与 PNG 导出
  ui/
    common/        通用组件与冲突解决弹窗
    companion/     AI 伴侣界面
    home/          主界面、笔记本树抽屉、搜索与批量操作
    login/         首次启动模式选择与云端登录（含 MFA）
    note/          笔记详情、多视图切换、AI 助手、分享导出、历史版本与语音速记
    settings/      存储模式、账户、主题、同步队列、编辑器与关于页面
    share/         系统分享导入弹窗
    theme/         Material 3 配色主题与字体定义
third_party/edgeever/   上游仓库（git submodule，固定在经过验证的提交）
```

## 编辑器集成说明

富文本编辑器直接复用上游预构建的 `third_party/edgeever/apps/ios/EditorBundle`，构建时由 Gradle 任务 `copyEditorBundle` 复制到 APK 的 `assets/editor/`。
该编辑器通过 WKWebView 的 `window.webkit.messageHandlers.edgeever` 与原生通信；`NoteEditorView` 在加载 `index.html` 时向 `<head>` 注入桥接脚本，将其转接到 Android 的 `WebMessageListener` 并补充阅读态滚动锚点与选区跟踪，因此无需修改上游子模块源码。

笔记中的受保护图片（`/api/v1/resources/...`）在云端模式下由原生层携带会话凭证下载并缓存到应用私有缓存目录，通过同源虚拟域名提供给 WebView 显示；本地模式下的图片则直接从本地持久化资源目录读取，不触发任何网络请求。

## 构建与签名

需要 JDK 17+、Android SDK（`compileSdk 37.2`）。

```sh
git clone --recurse-submodules https://github.com/znTaylor/EdgeNotes.git
cd EdgeNotes
# 若克隆时未拉取子模块：
# git submodule update --init

./gradlew :app:testDebugUnitTest      # 运行单元测试
./gradlew :app:assembleDebug          # 输出 app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:installDebug           # 安装 debug 版到 USB 连接的手机
```

### 正式签名（Release）

签名密钥和配置文件保存在仓库之外。创建 `~/.config/edgenotes/signing.properties`（或通过环境变量 `EDGENOTES_SIGNING_PROPERTIES` 指定路径）：

```properties
storeFile=/path/to/edgenotes.jks
storePassword=...
keyAlias=edgenotes
keyPassword=...
```

生成密钥示例：

```sh
keytool -genkeypair -v -keystore ~/.config/edgenotes/edgenotes.jks -alias edgenotes -keyalg RSA -keysize 4096 -validity 10000
```

执行 `./gradlew :app:bundleRelease` 生成用于上架 Google Play 的签名 Android App Bundle（`app/build/outputs/bundle/release/app-release.aab`），或执行 `./gradlew :app:assembleRelease` 生成侧载安装包（`app/build/outputs/apk/release/app-release.apk`；未提供签名配置时将生成未签名产物）。

正式签名证书（`CN=EdgeNotes, O=nullptr`，RSA 4096，PKCS12）的公钥 SHA-256 指纹：

```text
d4f60b434d7786488b36d1d07961a0d4bb9b72fb64b0cb7ca79ac49a91b92690
```

校验安装包签名：`apksigner verify --print-certs app-release.apk`，指纹应与上方一致。请妥善备份自己的 `~/.config/edgenotes/` 目录；若更换签名密钥，将无法覆盖升级此前已安装的同签名版本。

## 更新上游子模块

```sh
cd third_party/edgeever && git fetch && git checkout <新的提交或 tag> && cd -
git add third_party/edgeever
```

更新后请重点核对 `EditorBundle` 桥接消息格式以及 `/api/v1/sync/*`、`/api/v1/memos` 等接口变化，并保持服务端版本与客户端对接的上游版本一致。

## 第三方资源与致谢

- 编辑器构建产物及上游接口规范：来自 [EdgeEver](https://github.com/tianma-if/edgeever)（GNU AGPL-3.0），见 `third_party/edgeever`
- 霞鹜文楷 LXGW WenKai v1.530 Regular：`app/src/main/assets/fonts/LXGWWenKai-Regular.ttf`，按 SIL Open Font License 1.1 授权，许可证见 [OFL-LXGWWenKai.txt](app/src/main/assets/fonts/OFL-LXGWWenKai.txt)（SHA-256 `2d73eea94ad808999d90c0000c239a84a33b09d4bc6ab6c5b8bbf1eda8a7fc8b`）
- 上游 `EditorBundle` 内嵌字体与静态资源（如 `GeistMono`、`Noto Sans` 等）：随 `third_party/edgeever` 子模块提供并遵循其对应开源许可

## 许可证、商标与免责声明

- **开源协议**：本项目以 **GNU Affero General Public License v3.0 (AGPL-3.0)** 开源发布，完整条款见 [LICENSE](LICENSE)。本软件按“原样”提供，不附带任何明示或暗示的担保。
- **隐私政策**：见 [PRIVACY.md](PRIVACY.md)（无开发者服务器、无广告、无行为统计与追踪）。
- **独立客户端与商标声明**：EdgeNotes 是社区独立开发和维护的第三方 Android 客户端，**并非 EdgeEver 官方应用**，亦未获得 EdgeEver 维护者或 Evernote Corporation 的授权、赞助或背书。`EdgeEver` 名称与标识归上游项目所有，`Evernote` 商标归 Evernote Corporation 所有。

## 待办规划

- 两步验证（TOTP）绑定与恢复码设置界面
- 多账号切换支持
