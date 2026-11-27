# EdgeNotes

EdgeNotes 是一个原生 Android 客户端（Kotlin + Jetpack Compose），连接自己部署的
[EdgeEver](https://github.com/tianma-if/edgeever) 服务端（Cloudflare 或 Docker）。

- 包名：`com.nullptr.evernotes`（debug 构建为 `com.nullptr.evernotes.debug`，可与正式版共存）
- 最低系统：Android 10（API 29），target API 36
- 许可证：AGPL-3.0（与上游一致，分发 APK 时需要同时公开源码）

## 第一阶段功能

- 登录：服务器地址 + 用户名密码，支持两步验证（TOTP 验证码或恢复码）
- 笔记本树（多级、可展开）、全部笔记、按笔记本筛选、本地全文搜索
- 阅读与编辑：复用上游的 TipTap 编辑器（表格、公式、代码、Mermaid 等）
- 离线优先：所有笔记缓存在本机 SQLite；离线新建/编辑先进入待上传队列，联网后自动上传
- 同步：启动/回到前台、下拉刷新、编辑后自动同步；失败时由 WorkManager 在联网后重试
- 新建笔记、新建笔记本、删除笔记（移到服务器回收站）
- 设置：账户信息、同步状态、未同步修改列表（可放弃）、退出登录
- 启动时打开上次选择的笔记本（按账户分别记录）
- 笔记字体：系统字体 / 霞鹜文楷（内置完整版 v1.530，离线可用）

多维表格、海报、信息图、可视化图表这几类结构化笔记只读，与上游 iOS 客户端的做法一致。

## 目录结构

```
app/src/main/java/com/nullptr/evernotes/
  data/api/        REST 客户端和数据模型（对应上游 apps/ios/EdgeEver/Data/Network、Models）
  data/db/         Room 数据库：本地镜像、同步元数据、待上传队列
  data/sync/       同步：SyncEngine（拉取）、OutboxFlusher（推送）、SyncCoordinator、SyncWorker
  data/session/    登录会话（用 Android Keystore 加密保存）
  editor/          编辑器 WebView 宿主、JS 桥、图片资源加载
  ui/              Compose 界面：login、home、note、settings
third_party/edgeever/   上游仓库（git submodule，固定在某个提交）
```

## 编辑器

编辑器直接使用上游预构建的 `third_party/edgeever/apps/ios/EditorBundle`，
构建时由 Gradle 任务 `copyEditorBundle` 复制到 APK 的 `assets/editor/`。
这个包通过 WKWebView 的 `window.webkit.messageHandlers.edgeever` 与原生通信；
`NoteEditorView` 在加载 `index.html` 时注入一小段脚本，把它转接到 Android 的
`WebMessageListener`，所以编辑器代码不需要修改。

笔记里的图片（包括需要登录才能访问的 `/api/v1/resources/...`）由原生代码带 token 下载，
通过同源地址交给 WebView 显示，并缓存在应用缓存目录；token 只会发给你的服务器。

## 构建

需要 JDK 17+、Android SDK（compileSdk 37.2）。

```sh
git submodule update --init          # 拉取上游仓库（编辑器包）
./gradlew :app:assembleDebug         # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:installDebug          # 安装到 USB 连接的手机
```

### 正式签名

签名信息放在仓库之外。创建 `~/.config/edgenotes/signing.properties`
（或用环境变量 `EDGENOTES_SIGNING_PROPERTIES` 指定路径）：

```properties
storeFile=/home/you/.config/edgenotes/edgenotes.jks
storePassword=...
keyAlias=edgenotes
keyPassword=...
```

生成密钥：`keytool -genkeypair -v -keystore ~/.config/edgenotes/edgenotes.jks -alias edgenotes -keyalg RSA -keysize 4096 -validity 10000`

然后 `./gradlew :app:assembleRelease`，输出 `app/build/outputs/apk/release/app-release.apk`。
没有签名配置时会生成未签名的 APK。

正式签名证书（`CN=EdgeNotes, O=nullptr`，RSA 4096，PKCS12）的 SHA-256 指纹：

```
d4f60b434d7786488b36d1d07961a0d4bb9b72fb64b0cb7ca79ac49a91b92690
```

校验已发布的 APK：`apksigner verify --print-certs app-release.apk`，指纹应与上面一致。
密钥丢失后无法再发布可覆盖升级的版本，务必把 `~/.config/edgenotes/` 备份到仓库以外的安全位置。

## 更新上游

```sh
cd third_party/edgeever && git fetch && git checkout <新的提交或 tag> && cd -
git add third_party/edgeever
```

更新后重点检查：编辑器 `main.ts` 的桥接消息类型、`/api/v1/sync/*` 和 `/api/v1/memos` 接口是否有变化。
服务端版本应与客户端对接的上游版本接近。

## 第三方资源

- 编辑器：来自上游 EdgeEver（AGPL-3.0），见 `third_party/edgeever`
- 霞鹜文楷 LXGW WenKai v1.530 Regular：`app/src/main/assets/fonts/`，
  SIL Open Font License 1.1，许可证见同目录 `OFL-LXGWWenKai.txt`。
  SHA-256 `2d73eea94ad808999d90c0000c239a84a33b09d4bc6ab6c5b8bbf1eda8a7fc8b`

## 后续阶段

2. 附件：拍照/相册插入图片、分片上传（`/api/v1/memos/:id/resource-uploads`）、附件预览（已完成）
3. 标签、回收站、历史版本、模板、系统分享导入（已完成）
4. AI 助手、分享链接、导出长图、页内查找、批量操作、冲突解决（已完成）
5. AI 伴侣、提示词模板管理、语音速记与音频转写（已完成）
6. 两步验证设置、多账号（待实现）
