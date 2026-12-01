# Privacy Policy / 隐私政策

**Effective Date / 生效日期**: 2026-12-01  
**Application / 应用名称**: EdgeNotes (`io.github.zntaylor.edgenotes`)  
**Source Repository / 源码仓库**: [https://github.com/znTaylor/EdgeNotes](https://github.com/znTaylor/EdgeNotes)

---

## English

### 1. Overview
EdgeNotes is a community-developed, open-source Android note-taking client licensed under GNU AGPL-3.0. **The developer does not operate any backend servers, collect telemetry, run analytics, or serve advertisements.**

### 2. Local Mode (Offline Storage)
When you choose **Local Mode**, all notes, notebooks, tags, images, and attachments are stored strictly on your device in the app's private storage. EdgeNotes makes **zero network requests** in Local Mode.

### 3. Cloud Mode (Self-Hosted EdgeEver Server)
When you connect to your own self-hosted [EdgeEver](https://github.com/tianma-if/edgeever) instance:
- Your server address, login credentials, two-factor authentication (TOTP/recovery) codes, notes, and attachments are transmitted **exclusively between your device and the server URL you configure**.
- Your active session token is stored locally on your device using Android Keystore encryption.
- Android system cloud backup and device-to-device data transfer are disabled (`allowBackup="false"` and `data_extraction_rules.xml`) so sensitive tokens and local note caches are not uploaded to Google Drive backup.

### 4. Microphone Permission (`RECORD_AUDIO`)
- Microphone access is **optional** and requested only when you explicitly tap voice note recording in Cloud Mode.
- Recorded audio is stored temporarily on your device and sent solely to your configured EdgeEver server / speech transcription provider when you initiate transcription, never to the EdgeNotes developer.

### 5. Optional AI Features
- AI Assistant, AI Companion, and speech-to-text features are available only in Cloud Mode and run solely when you explicitly invoke them.
- Prompts and note content you choose to process are sent exclusively to your self-hosted EdgeEver instance or the AI provider endpoints configured by you (BYOK).

### 6. Data Retention & Deletion
- **On-device data**: You can delete individual notes or empty the Trash inside the app at any time, or remove all local app data by clearing app storage or uninstalling EdgeNotes.
- **Self-hosted server data**: Managed and deleted directly on your own EdgeEver server according to your own retention policies.

### 7. Changes & Contact
Updates to this Privacy Policy will be published in this repository. For questions or privacy inquiries, please open an issue at:  
[https://github.com/znTaylor/EdgeNotes/issues](https://github.com/znTaylor/EdgeNotes/issues)

---

## 简体中文

### 1. 概述
EdgeNotes 是基于 GNU AGPL-3.0 协议开源的社区第三方 Android 笔记客户端。**本应用开发者不运营任何后台服务器，不收集任何使用遥测或行为分析数据，也不包含任何广告或第三方追踪 SDK。**

### 2. 本地模式（纯离线存储）
当你选择**本地模式**时，所有笔记、笔记本、标签、图片和附件均仅保存在你设备的本地应用私有存储空间内。本地模式下应用**不会发起任何网络请求**。

### 3. 云端模式（连接自建 EdgeEver 服务）
当你连接自己部署的 [EdgeEver](https://github.com/tianma-if/edgeever) 服务时：
- 你输入的服务器地址、账号密码、两步验证（TOTP / 恢复码）、笔记内容与附件仅在**你的设备与你自己指定的服务器**之间传输，不经过开发者任何中转服务器。
- 会话凭证在本地使用 Android Keystore 加密保存。
- 应用已禁用 Android 系统云备份与设备迁移备份（`allowBackup="false"` 及 `data_extraction_rules.xml`），防止登录凭证和本地缓存随系统备份上传至第三方云端。

### 4. 麦克风权限（`RECORD_AUDIO`）
- 麦克风权限为**可选权限**，仅在你在云端模式下主动使用「语音速记」录音功能时请求。
- 录音文件仅临时保存于本机缓存并在你发起转写时发送至你配置的 EdgeEver / 语音转写服务，开发者无法访问任何音频内容。

### 5. 可选 AI 功能
- 笔记内 AI 助手、AI 伴侣和语音转写功能仅在云端模式且由你主动触发时执行。
- 你选择发送的文本或选中片段仅发往你的自建 EdgeEver 实例或由你自己配置的服务端 AI 接口（BYOK）。

### 6. 数据留存与删除
- **本机数据**：你可以随时在应用内删除笔记、清空回收站，或通过系统「清除应用数据」/ 卸载应用彻底删除本机存储的全部内容。
- **云端数据**：完全保存在你自己的 EdgeEver 服务器上，由你自主管理、导出或删除。

### 7. 政策更新与联系方式
本隐私政策的更新将直接发布于本仓库。如有任何隐私相关疑问或反馈，请通过 GitHub Issues 联系维护者：  
[https://github.com/znTaylor/EdgeNotes/issues](https://github.com/znTaylor/EdgeNotes/issues)
