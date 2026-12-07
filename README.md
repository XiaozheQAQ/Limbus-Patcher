# Limbus Patcher

> 边狱公司（Limbus Company）安卓端一键汉化工具：基于 **Shizuku** 的 shell 权限完成游戏资源覆盖，支持 **全自动监听注入**、悬浮球手动兜底与桌面快捷方式，界面使用 **Jetpack Compose + Miuix**（HyperOS / KernelSU 同款设计语言）。

[![Release](https://img.shields.io/github/v/release/XiaozheQAQ/Limbus-Patcher)](https://github.com/XiaozheQAQ/Limbus-Patcher/releases)
[![License](https://img.shields.io/github/license/XiaozheQAQ/Limbus-Patcher)](LICENSE)
![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF)
![Compose](https://img.shields.io/badge/UI-Jetpack%20Compose%20%2B%20Miuix-4F6BED)

![应用图标预览](docs/icon-preview.png)

## 特性

- **全自动监听注入**：在游戏登录界面「约 20MB 资源校验」刚结束时自动捕捉静默窗口并静默覆盖，免手动卡点。
- **一键启动快捷方式**：桌面固定「边狱巴士(汉化)」图标，点击后自动开启监听、拉起游戏，全程无主界面闪烁。
- **悬浮球手动兜底**：自动监听期间随时可点击悬浮球，立即取消监听并强制覆盖；成功后悬浮球变绿打勾，默认 2.5 秒后自动隐藏。
- **汉化包获取**：直连 GitHub Releases，支持 gh-proxy 等镜像加速、仓库路径可配置、404 自动回退；也可从本地 ZIP 导入。
- **增量合并覆盖**：只覆盖补丁包内存在的文件，绝不清空游戏原有资源。
- **环境自检**：Shizuku 状态机、悬浮窗权限、游戏安装与版本一键查看。
- **现代界面**：Miuix 风格大标题折叠、卡片分组、深/浅色自适应；Release 包（R8）冷启动约 200ms。

## 工作原理

1. 启动游戏前，Shizuku 侧（UID 2000）记录游戏数据目录中 Localize 语言子目录的基线快照（最大 mtime + 文件数）。
2. 游戏资源校验/下载开始时文件被持续改写，每 150ms 轮询即可检测到变化。
3. 当最大 mtime 与文件数**连续 3 次（约 450ms）不再变化**，判定校验刚刚结束。
4. 立刻执行增量覆盖 → 回调主进程 → 震动 + 绿色对勾 → 2.5 秒后关闭悬浮窗与前台通知。

> 全自动监听需要游戏启动时确实产生文件写入：补丁生效后，每次冷启动游戏都会重下被修改的资源，因此稳定运行时可以稳定命中静默窗口；若游戏资源是最新且从未被修改，首次可能等满 60 秒超时，此时手动点击悬浮球即可完成首次注入。

## 使用说明

1. 安装 [Shizuku](https://shizuku.rikka.app/) 并启动服务，授权本应用。
2. 打开 Limbus Patcher，授予 **悬浮窗** 与 **通知** 权限。
3. 在「汉化包管理」中选择与游戏内语言一致的补丁（**JP** 或 **KR**），点击「检查并下载最新补丁」；也可导入本地 ZIP。
4. 任选一种启动方式：
   - **推荐**：点击「添加桌面『一键汉化启动』快捷方式」，之后直接从桌面图标启动游戏；
   - 点击底部「开启悬浮球并启动游戏」；
   - 先「仅开启悬浮球」，进入游戏后在登录界面资源校验刚完成时点击悬浮球（手动兜底）。

### 关键时机

- 自动模式会自动卡点，无需手动操作；
- 手动模式下，请在登录界面「资源校验刚结束、尚未跳转加载画面」的瞬间点击悬浮球。

## 构建

环境要求：JDK 17+（推荐 21）、Android SDK 34。

```bash
# Debug
./gradlew :app:assembleDebug

# Release（R8 + 资源裁剪，使用 debug 签名便于自用安装）
./gradlew :app:assembleRelease
```

GitHub Actions：推送 main 或手动 workflow_dispatch 会自动构建 debug 与 release 两个 APK，并作为 LimbusPatcher-apks 产物上传。

## 项目结构

```text
Limbus-Patcher/
├─ app/
│  ├─ src/main/aidl/com/example/limbuspatcher/
│  │  ├─ IFileCopyService.aidl        # shell 侧文件服务 + 自动监听
│  │  └─ IAutoPatchCallback.aidl      # 监听状态/结果回调
│  ├─ src/main/java/com/example/limbuspatcher/
│  │  ├─ data/                        # 补丁下载/解压/存储/游戏检测
│  │  ├─ service/OverlayService.kt    # 悬浮球 + 自动监听 + 前台通知
│  │  ├─ shizuku/                     # Shizuku 状态机与 shell 服务实现
│  │  └─ ui/                          # Compose + Miuix 界面、快捷启动中转页
│  └─ src/main/res/                   # 图标、悬浮球布局、字符串
├─ .github/workflows/build.yml        # CI：构建 debug + release
├─ docs/                              # 文档资源
└─ gradle/                            # Gradle Wrapper
```

## 常见问题

**为什么汉化后字形看起来像繁体？**
汉化文本为避免游戏字体缺字，把简体字替换成了日文同形字（例如「这」→「這」），内容仍是简体中文译文，并非繁体版本。

**自动注入超时（悬浮球变红）？**
说明本次启动游戏没有产生资源写入（资源已是最新且未被修改）。手动点击悬浮球完成一次注入即可；之后每次启动游戏都会重下被修改的资源，自动模式即可正常命中。

**为什么需要 Shizuku？**
游戏数据位于 Android/data 目录，普通应用无权写入；Shizuku 通过 shell（UID 2000）提供写入能力。

**Debug 包有点卡？**
Debug 构建未经过 R8 优化。日常使用请安装 Release 包。

**游戏更新后还能用吗？**
汉化包与游戏版本需要匹配。若下载失败，请在界面中检查/修改 GitHub 仓库地址，或导入适配新版本的本地 ZIP。

## 权限与隐私

- 权限：INTERNET、SYSTEM_ALERT_WINDOW、FOREGROUND_SERVICE、FOREGROUND_SERVICE_SPECIAL_USE、POST_NOTIFICATIONS、VIBRATE。
- 本应用不收集、不上传任何个人信息；网络请求仅用于访问 GitHub API / Release 资产或用户配置的镜像。

## 免责声明

本项目仅供学习与技术交流使用。汉化文本版权归汉化组所有，游戏版权归 Project Moon 所有，请支持正版游戏。使用本工具产生的任何后果由使用者自行承担。

## 致谢

- [LocalizeLimbusCompany](https://github.com/LocalizeLimbusCompany/LocalizeLimbusCompany) 与 [pzwboy/LocalizeLimbusCompanyForAndroid](https://github.com/pzwboy/LocalizeLimbusCompanyForAndroid) 提供汉化文本与安卓发布包
- [Shizuku](https://github.com/RikkaApps/Shizuku) 提供免 root 的 shell 权限
- [Miuix](https://github.com/miuix-kotlin-multiplatform/miuix) 提供 HyperOS 风格 Compose 组件
- Jetpack Compose / AndroidX

## License

[MIT](LICENSE)
