# MUERZHI 工作台

**MUERZHI 万能 AI 悬浮球** 的官方 Android 配套工作台，支持通过公网安全连接电脑端桌面服务，随时随地处理 AI 审批与待办事项。

- GitHub 仓库：<https://github.com/CKKLIN/MUERZHI-Workbench>
- Gitee 仓库：<https://gitee.com/ckklin/MUERZHI-Workbench>
- 桌面端项目：<https://github.com/CKKLIN/MUERZHI-Multi-functional-AI-Floating-Ball>

## 核心功能

1. **AI 远程审批**
   - 实时轮询电脑端 Claude Code / Antigravity / ZCode 会话状态与待审批队列。
   - 手机端直接查看工具调用参数，一键执行 **允许 / 始终允许 / 拒绝**，或直接回复 AI 提问。
2. **待办与备忘同步**
   - 顶部实时统计待完成 / 已贴屏 / 已完成数量，支持按分类筛选。
   - 支持新建、编辑、完成、贴屏置顶与删除待办/备忘录，修改会实时同步并刷新电脑端桌面待办与贴屏便签。
3. **公网安全连接**
   - 所有接口均通过 `Authorization: Bearer <Token>` 鉴权。
   - 在电脑端「设置 → 远程工作台服务器」开启服务后，自动生成公网访问地址与 Bearer Token，复制到手机端「连接设置」即可使用。

## 构建正式版 APK

项目采用 **Kotlin + Jetpack Compose (Material 3)** 构建，已配置发布签名与 R8 代码混淆/资源压缩：

```powershell
.\gradlew.bat assembleRelease
```

输出产物：`app/build/outputs/apk/release/MUERZHI 工作台-v1.0.0.apk`

## 自动发版与客户端更新

1. **GitHub Actions 自动发版**
   - 配置文件：[`.github/workflows/release.yml`](.github/workflows/release.yml)
   - 触发方式：推送 `v*` 标签（例如 `git tag v1.0.1 && git push origin v1.0.1`），或在 GitHub Actions 页面手动触发 `workflow_dispatch`。
   - 需在 GitHub 仓库 **Settings → Secrets and variables → Actions** 中配置以下 Secrets：
     - `RELEASE_KEYSTORE_BASE64`：`app/release.keystore` 的 Base64 编码内容（确保自动发布的 APK 与本地签名一致，可覆盖安装）。
     - `RELEASE_STORE_PASSWORD` / `RELEASE_KEY_ALIAS` / `RELEASE_KEY_PASSWORD`（可选，不填则使用 `app/build.gradle.kts` 中的默认配置）。
2. **App 内自动检查更新**
   - App 启动时会自动检查最新版本（优先 GitHub Releases，失败时自动回退到 Gitee Releases），也可在「连接设置 → 应用版本与更新」中手动检查。
   - 发现新版本后支持 App 内直接下载 APK 并拉起系统安装器完成升级。

## 双仓库同步推送说明

本仓库已配置 `origin` 同时推送至 Gitee 与 GitHub，执行一次 `git push` 即可同步两个远端：

```powershell
git push origin main
```
