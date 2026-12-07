# Limbus Patcher · 项目总结与交接（summary）

> 生成时间：2026-12-07
> 工程路径：`F:\.Vsc\android\lcc`
> 仓库：https://github.com/XiaozheQAQ/Limbus-Patcher
> 当前版本：`1.1.1`（versionCode `3`），Release 已发布

---

## 1. 项目是什么

**Limbus Patcher** 是《边狱巴士公司》（Limbus Company，Android 包名 `com.ProjectMoon.LimbusCompany`）的安卓端汉化补丁工具：

- 通过 **Shizuku**（shell UID 2000）向游戏数据目录写入汉化文件；
- 从 GitHub Releases 自动下载汉化包（支持 JP / KR、镜像加速、仓库可配置、404 自动回退），也支持本地 ZIP 导入；
- **全自动监听注入**：检测游戏登录界面「约 20MB 资源校验」结束后的静默窗口，自动完成增量覆盖；
- 悬浮球手动兜底、注入成功后自动隐藏、震动与状态反馈；
- 桌面「一键汉化启动」快捷方式；
- 界面为 **Jetpack Compose + Miuix**（HyperOS / KernelSU 风格）。

游戏数据目录（固定）：

```text
/storage/emulated/0/Android/data/com.ProjectMoon.LimbusCompany/files
└─ Assets/Resources_moved/Localize/jp|kr|en/...
```

汉化包源仓库：`pzwboy/LocalizeLimbusCompanyForAndroid`（原规格中的 `LocalizeLimbusCompany/LocalizeLimbusCompanyForAndroid` **不存在**，API 404）。资产：`jp.zip` / `kr.zip`（各约 7.36 MB，对应游戏 v1.120.1）。

---

## 2. 技术栈与版本（全部已验证可编译）

| 项 | 版本 / 值 |
| --- | --- |
| 语言 | Kotlin `2.0.21`（100% Kotlin） |
| Android Gradle Plugin | `8.5.2` |
| Gradle | `8.7`（wrapper；CI 自动生成） |
| compileSdk / targetSdk / minSdk | `34 / 34 / 26` |
| Compose | BOM `2024.09.03`（ui/foundation/runtime）、activity-compose `1.9.3`、lifecycle `2.8.6` |
| UI 组件 | Miuix `top.yukonga.miuix.kmp:miuix:0.3.0` |
| 协程 / 网络 | coroutines-android `1.8.1`、OkHttp `4.12.0` |
| Shizuku | `dev.rikka.shizuku:api:13.1.5` + `provider:13.1.5` |
| 其他 | profileinstaller `1.3.1`、core-ktx `1.13.1` |

> **重要**：Miuix `0.3.4` 使用 Kotlin `2.1.0` 编译，Kotlin `2.0.21` 编译器无法消费其元数据；`0.3.0` 是 Kotlin 2.0.21 + Compose 1.7.1 构建，API 与 0.3.4 基本一致，因此锁定 `0.3.0`。若要升级 Miuix 0.8.x，需要同时把 Kotlin/Compose 升级到 2.1+。



---

## 3. 关键演进时间线（从 0 到开源）

1. **从零搭建工程**：Kotlin + 传统 XML/Material3 界面；AIDL `IFileCopyService`（checkDirectoryExists / overwriteDirectory / destroy）；ShizukuManager 五态状态机；PatchRepository（GitHub API、镜像、解压、目录自适应）；OverlayService 悬浮球；MainActivity。
2. **首次本地构建**：本机没有 JDK 17 / ANDROID_HOME，使用 JDK **21**（`C:\Users\35646\.jdks\jdk-21.0.13+9`）与 SDK `F:\.Dev\AS_sdk`（安装 `platforms;android-34` + `build-tools;34.0.0`）。Gradle 8.7 发行包因 GitHub 直连被墙，曾用腾讯镜像下载，随后把 wrapper 配置恢复官方地址并预置缓存。
3. **修复 GitHub API 404**：原默认仓库不存在；改为 `/releases?per_page=5` 列表 + 遍历匹配资产 + 404 回退（默认仓库 → 主仓库 → `pzwboy/LocalizeLimbusCompanyForAndroid`），API 永不拼接镜像，报错附带真实 URL；主界面新增可配置仓库输入框。
4. **定位汉化不生效根因**：jp.zip 内部是整包路径 `Android/data/com.ProjectMoon.LimbusCompany/files/Assets/Resources_moved/Localize/jp/...`，旧版解压映射把整棵 `Android/...` 复制进了游戏的 `files/Android/data/...`。修复 `resolveEffectiveSource()`：自动识别包含 `Assets` / `Localize` 的 `files` 目录。
5. **实测游戏资源校验行为**：冷启动约 50–60 秒后，游戏会把 `Localize/jp` 下 **2478 个文件**重写回原版（原文件 4035 字节 ↔ 补丁文件 3750 字节）；「先打补丁再重启」必失效——这是后来做自动监听的根本原因。
6. **UI 重构**：迁移到 Jetpack Compose + Miuix；保留 `OverlayService` 与 `layout_floating_ball.xml` 原生 View，保留 `viewBinding`；启用 Kotlin 2.0.21 + Compose 编译器插件；删除 `activity_main.xml` 与 Material 依赖。
7. **悬浮球重绘**：68dp 窗口 / 52dp 渐变圆球 + 柔光 + 高光描边，按下缩放、长按震动、成功/失败渐变状态；呼吸动画用于自动监听。
8. **新图标**：源图 1024×1024 webp（深色圆角方块 + 金色徽记，四角白色）。生成 5 套自适应前景 PNG（108~432px）：白角填 `#141316`、内缩 16px 去亮边、整体缩放 0.86 居中以保证徽记落在 72dp 可视区；背景色 `#141316`；删除旧 vector 前景。
9. **性能优化**（解决“太卡”）：
   - Shizuku 初始化/刷新移出主线程；
   - 游戏信息检测改 `LaunchedEffect + IO`，先显示「检测中…」；
   - SharedPreferences 首帧一次性读取；
   - 下载进度、输入框状态拆独立 Composable，避免整屏重组；
   - Release 启用 R8 + 资源裁剪 + profileinstaller，debug 签名便于覆盖安装。
   实测：冷启动 639ms(debug) → **204–235ms(release)**；滑动 95th 帧 31ms → **12–13ms**；APK 8.35MB → **1.59MB**。
10. **全自动监听注入**（当前版本核心）：
    - 新增 `IAutoPatchCallback.aidl`；`IFileCopyService` 增加 `startAutoPatchWatch / stopAutoPatchWatch`；
    - `FileCopyService` 三阶段算法（基线 → 150ms 轮询写入 → 连续 3 次≈450ms 静默 → 增量覆盖）；
    - 扫描范围收敛到 `Localize/<lang>`（2478 文件，约 40ms/次；全树 12601 文件约 310ms/次）；
    - OverlayService 双模式（呼吸提示、通知实时更新、成功震动+Toast+2.5s 自动隐藏、手动点击优先）；
    - `LaunchGameActivity` 透明中转页 + 桌面快捷方式（`ShortcutManagerCompat.requestPinShortcut`）；
    - 主界面新增「自动化与快捷启动」卡片（两个 `SuperSwitch` + 添加快捷方式 `SuperArrow`）；
    - Manifest 增加 `VIBRATE` 与 LaunchGameActivity。
11. **真机端到端验证通过**（日志见第 7 节）。
12. **开源与发布**：
    - 仓库：https://github.com/XiaozheQAQ/Limbus-Patcher（Public / MIT / 默认分支 main）
    - 首次提交 `b6b252b`（50 文件 / 4266 行），含 README、LICENSE、CI、docs 图标；
    - Release `v1.1.1`（含 release + debug 两个 APK）；
    - CI 运行 `47757610983` 成功（5m1s），产物 `LimbusPatcher-apks`。

---

## 4. 代码结构与关键文件

```text
app/src/main/aidl/com/example/limbuspatcher/
├─ IFileCopyService.aidl          # shell 文件服务 + 自动监听
└─ IAutoPatchCallback.aidl        # 监听状态 / 成功 / 失败回调

app/src/main/java/com/example/limbuspatcher/
├─ data/
│  ├─ PatchPaths.kt               # 统一路径；readyDir 放在外部私有目录（shell 可读）
│  ├─ PatchRepository.kt          # GitHub API / 镜像 / 下载 / Zip Slip 安全解压 / 目录自适应 / 发布
│  ├─ PatchStore.kt               # SharedPreferences + 桌面快捷方式
│  ├─ PatchModels.kt              # PatchLanguage / ReleaseAsset / RemoteRelease / LocalPatchInfo
│  └─ GameInspector.kt            # 游戏安装/版本检测
├─ service/OverlayService.kt      # 悬浮球 + 自动监听 + 前台通知 + 震动 + 自动隐藏
├─ shizuku/
│  ├─ ShizukuManager.kt           # 五态状态机 + UserService 绑定/重连
│  └─ FileCopyService.kt          # shell 侧：增量覆盖 + 三阶段静默窗口监听
└─ ui/
   ├─ MainActivity.kt             # ComponentActivity + enableEdgeToEdge + 后台 Shizuku init
   ├─ MainScreen.kt               # Miuix 主界面 + 自动化开关 + 快捷方式
   ├─ LaunchGameActivity.kt       # 透明中转页：校验环境 → 开监听 → 拉起游戏
   └─ theme/Theme.kt              # MiuixTheme 深浅色

app/src/main/res/
├─ layout/layout_floating_ball.xml   # 原生 View 悬浮球（唯一剩余 XML 布局）
├─ drawable*/                         # 悬浮球渐变/光晕、图标、通知小图标
└─ values*/                           # strings / colors / themes（轻量启动主题）
```

CI：`.github/workflows/build.yml`（push main / workflow_dispatch → 构建 debug + release → 上传 `LimbusPatcher-apks`）。

---

## 5. 运行机制细节

### 5.1 补丁获取与发布
- API 直连 `https://api.github.com/repos/{owner}/{repo}/releases?per_page=5`（**永不**拼接镜像前缀）；
- 镜像仅拼接在资产 `browser_download_url` 前；
- 遍历 releases，匹配 `jp.zip` / `kr.zip`（完全同名 → 后缀 → 文件名语言标记）；
- 404 时依次尝试：默认仓库 → 主仓库 → `pzwboy/LocalizeLimbusCompanyForAndroid`；其他错误直接抛出并带 URL；
- 解压到 `cacheDir/patch_extract_tmp`，Zip Slip 校验，自动定位有效源目录（含 `Assets`/`Localize` 的 `files`），发布到 `getExternalFilesDir("patch_ready")`（原因：shell 进程读不到应用私有 cacheDir）。

### 5.2 自动监听算法（FileCopyService）
常量：`POLL_INTERVAL_MS=150`、`STABLE_THRESHOLD=3`、`DEFAULT_TIMEOUT_MS=60000`。
1. 等目标目录出现；
2. 选监听根：优先 `target/files/Assets/Resources_moved/Localize/<补丁语言>`（约 2478 文件），其次整个 `Localize`，最后 `target`；
3. 基线：递归取最大 `lastModified` + 文件数；
4. 阶段一：mtime/文件数变化 → 判定进入资源校验；
5. 阶段二：连续 3 次扫描无变化（约 450ms）→ 判定结束；
6. 阶段三：调用 `overwriteDirectory` 增量覆盖，回调 `onAutoPatchSuccess(count)` 或 `onAutoPatchFailed`；
7. `AtomicBoolean watchRunning` 防重入；`stopAutoPatchWatch()` 置 false + interrupt。

### 5.3 OverlayService
- `start(context, autoWatch)` 传 `EXTRA_AUTO_WATCH`；
- 自动模式：呼吸动画（alpha 1.0↔0.45，900ms）+ 通知文案更新；
- 手动点击：先取消监听，再立即强制覆盖；
- 自动成功：震动 60ms + 绿色对勾 + Toast「汉化已自动注入（共 N 个文件）」→ 2.5s 后按 `autoHideOverlayAfterSuccess` 决定 `stopSelf()` 还是恢复普通球；
- 自动失败：红色感叹号 + Toast，2.5s 后恢复普通球（可继续手动）。

### 5.4 LaunchGameActivity
- 透明无界面、`noHistory`、`excludeFromRecents`；
- 校验：补丁就绪 → 悬浮窗权限 → `ShizukuManager` READY（等待上限 2500ms）；
- 启动 OverlayService（`autoWatch = store.autoWatchEnabled`）→ 拉起游戏 → `finish()`；
- 任一失败：Toast + 跳 MainActivity。

### 5.5 持久化（PatchStore）
键：`patch_tag / patch_language / ui_language / patch_updated_at / patch_file_count / patch_ready / mirror_prefix / remote_tag / remote_repo / repo_slug / auto_watch_enabled / auto_hide_overlay`；
快捷方式 id：`limbus_quick_launch`，图标使用 `R.drawable.ic_launcher_foreground`（PNG，非 adaptive）。

---

## 6. 构建与发布环境

- **JDK 只能用 21**：`C:\Users\35646\.jdks\jdk-21.0.13+9`；本机 Zulu 25 在 AGP 8.5.2 下会失败（实测报 `25.0.4`）。
- SDK：`F:\.Dev\AS_sdk`；`local.properties` 为 `sdk.dir=F:/.Dev/AS_sdk`（已 gitignore）。
- 构建：
  ```powershell
  $env:JAVA_HOME="C:\Users\35646\.jdks\jdk-21.0.13+9"
  $env:ANDROID_HOME="F:\.Dev\AS_sdk"
  cd F:\.Vsc\android\lcc
  .\gradlew.bat :app:assembleDebug
  .\gradlew.bat :app:assembleRelease
  ```
- 设备：OPPO PA2573（ColorOS），adb：`F:\.Dev\platform-tools\adb.exe`；日志标签 `LimbusAutoWatch`。
- 仓库推送：本地 `origin` 为 HTTPS，gh 凭据助手已配置；**gh OAuth token 不含 `workflow` scope**，修改 `.github/workflows/*` 前需执行 `gh auth refresh -h github.com -s workflow`（或临时 deploy key）。
- Release 签名：`release` 使用 debug keystore（`signingConfig = signingConfigs.getByName("debug")`），可直接覆盖安装；正式分发需替换。
- 版本号与 Shizuku 用户服务绑定：`UserServiceArgs.version(BuildConfig.VERSION_CODE)`，**每次修改 FileCopyService 逻辑都要 bump versionCode**，否则 Shizuku 可能继续使用旧服务进程。

---

## 7. 实测数据与验证证据

### 7.1 自动监听端到端（真机日志）
```text
00:54:54 LaunchGameActivity start
00:54:55 shizuku ready=true
00:54:55 watch start  source=.../patch_ready target=.../LimbusCompany/files budget=60000
00:54:55 watch root  .../Assets/Resources_moved/Localize/jp
00:54:55 state 等待游戏启动… / 已开始监听资源校验…
00:55:36 write phase detected: files=2478
00:55:36 state 检测到游戏资源校验，等待完成…
00:55:37 sync settled, injecting patch
00:55:39 auto patch success: OK:2478
00:55:39 overlay success: 2478
```
注入后：目标文件 3750 字节（补丁版）；2.5s 后 OverlayService 消失（`dumpsys activity services` 无记录），前台通知移除。桌面快捷方式实测出现在启动器（标签「边狱巴士 · 一键自动汉化启动」）。

### 7.2 性能（同一设备、同一手势）
| 指标 | Debug（优化前） | Release（当前） |
| --- | --- | --- |
| 冷启动 | 639ms | 204–235ms |
| 滑动 95th 帧 | 31ms | 12–13ms |
| fling 99th 帧 | 42ms | 14ms |
| 卡顿帧（legacy） | 59.7% | 4% |
| APK | 8.35MB | 1.59MB |

### 7.3 扫描成本（设备实测 `find`）
| 范围 | 文件数 | 单次耗时 |
| --- | --- | --- |
| 全树 `files` | 12601 | ~310ms |
| `Assets` | 9104 | ~130ms |
| `Localize` | 7368 | ~90ms |
| `Localize/jp` | 2478 | ~40ms |

---

## 8. 已知问题与潜在优化（按优先级）

### P0 · 稳定性 / 正确性（建议优先处理）

1. **无写入场景下自动监听必然 60s 超时**
   若游戏资源已是最新且从未被修改（全新安装/首次使用），启动时可能不产生文件写入 → 阶段一永远等不到变化 → 60s 后失败。补丁生效后每次冷启动游戏会重下被修改资源，所以“稳态”可用，但首次体验差。
   建议：增加兜底（例如检测游戏进程启动后延迟固定时间盲注入；或监听更多信号：`synchronous-data_product.json`、`notice`、logcat、网络活动），并把失败提示做得更明确。

2. **450ms 静默阈值可能误判**
   若下载过程中出现 >450ms 的停顿（弱网、分片、服务器限速），会提前注入，随后被游戏继续下载覆盖。建议：可配置阈值（3–6 次）、结合文件大小稳定性、或在检测到网络空闲后再注入。

3. **覆盖期间可能产生半写文件**
   `copyRecursively` 直接写目标文件；游戏同时读取时可能读到不完整内容。建议：先写 `*.tmp` 再 `renameTo`（同目录原子替换），逐文件校验长度，失败回滚或重试。

4. **手动点击与自动注入存在竞态**
   `stopAutoPatchWatch()` 只置标志 + interrupt，若监听线程已进入阶段三，可能继续覆盖，与手动覆盖并发执行（两次复制）。建议：服务端加锁（`synchronized`）并让 `stopAutoPatchWatch` 同步等待线程退出（带超时），或在覆盖前检查“代际 token”。

5. **自动监听缺少本地看门狗**
   若 shell 服务进程被杀/回调丢失，OverlayService 会一直处于呼吸状态（60s 服务端超时也随进程消失）。建议：主进程本地计时（timeout + 5s）后主动恢复普通球并提示。

6. **Shizuku 断连恢复不足**
   目前只在 `onServiceDisconnected` 时 refresh，没有 `linkToDeath`；自动监听中途服务死亡会静默失败。建议：对 UserService binder 注册 `linkToDeath`，自动重绑并重启一次监听。

### P1 · 体验 / 正确性

7. **监听轮询的 CPU 开销**
   150ms 周期扫描 2478 文件（≈40ms）意味着单核约 27% 占用，最长持续 60s。建议改用 `java.nio.file.WatchService`（inotify）做事件驱动，或自适应降低轮询频率（如写入阶段 250ms、静默判定阶段 150ms）。
8. **ZIP 解压缺少资源上限**
   没有条目数/总解压大小/单文件大小限制，存在 Zip Bomb 与磁盘写满风险；建议加阈值与剩余空间检查，并拒绝符号链接/重复条目。
9. **下载无校验、无断点、无多镜像回退**
   仅校验文件非空；建议：3 次重试、HTTP Range 断点续传、失败自动切换下一个镜像、ZipFile 打开预校验，并清理临时文件。
10. **GitHub API 限流未处理**
    未认证 60 次/小时；403 时没有提示重置时间，也没有 ETag/本地缓存。建议解析 `X-RateLimit-*`，对 release JSON 做条件请求与离线缓存。
11. **通知文案状态残留**
    自动失败/取消后通知可能仍停留在“正在监听…”。建议统一在失败/取消/销毁时恢复默认文案。
12. **快捷方式细节**
    图标使用 PNG 前景（带深色背景），非专用 shortcut 图标；`requestPinShortcut` 的 `PendingIntent` 回调未处理（无法区分成功/取消）；建议生成专用图标并用回调 Toast 结果。
13. **LaunchGameActivity 等待 Shizuku 的 2.5s 无反馈**
    冷启动时若 Shizuku 较慢，用户会看到透明停顿后跳主界面。建议加一个极简进度（或延长到 4s 并显示“正在连接 Shizuku”）。
14. **路径硬编码**
    `PatchPaths.GAME_FILES_DIR` 固定 `/storage/emulated/0/...`；多用户/工作资料/外置存储可能不同。建议基于 `Environment.getExternalStorageDirectory()` 推导并做存在性回退。
15. **语言/资产匹配的容错**
    资产匹配支持同名/后缀/语言标记，但未校验下载包内确实存在对应语言目录；建议解压后校验 `Localize/<lang>`，不匹配则明确报错。
16. **UI 仅中文、缺少无障碍描述**
    字符串都在 `strings.xml`，但没有英文 values；图标 `Image` 多为 `contentDescription = null`。建议补英文与 contentDescription，Compose 增加语义。

### P2 · 工程化 / 构建 / 发布

17. **CI 细节**
    workflow 名称仍是 “Build Debug APK”；actions 版本有 Node20 弃用提示（checkout v4 / setup-java v4 / upload-artifact v4 / setup-gradle v4）；可升级到 v5/v6，加入 Gradle 缓存、lint、test，并增加 tag 触发自动 Release 上传。
18. **缺少测试**
    没有单元测试（URL 拼接、镜像、资产选择、Zip Slip、resolveEffectiveSource 都适合 JVM 测试）与 instrumentation 测试；建议至少补 JVM 单测 + lint。
19. **Release 使用 debug 签名**
    当前便于自用覆盖安装；正式分发应配置独立 keystore + GitHub Secrets，并在 README 说明。
20. **启动性能仍可提升**
    可生成 app 自己的 Baseline Profile（Macrobenchmark）、启用启动 tracing；目前仅依赖库自带 profile。
21. **依赖升级**
    AGP 8.5.2 / Gradle 8.7 / Kotlin 2.0.21 偏旧；若要 Miuix 0.8.x 需整体升级到 Kotlin 2.1+，并重新验证 R8/Compose 兼容性。
22. **图标**
    未提供 Android 13 themed icon（`<monochrome>`）；快捷方式图标可单独设计。
23. **仓库卫生**
    可增加 issue 模板、Dependabot、CHANGELOG、截图；README 的 CI 产物名与 workflow 名称可对齐。

---

## 9. 风险与注意事项

- **JDK**：只能用 21；Zulu 25 会失败。CI 用 17 也可以（AGP 8.5.2 最低 17），但本地已验证 21。
- **Shizuku 版本号联动**：改 `FileCopyService` 必须 bump `versionCode`，否则用户服务可能仍是旧代码。
- **推送权限**：gh token 缺 `workflow` scope；改 CI 文件前先 `gh auth refresh`。
- **签名**：Release 为 debug 签名，升级安装可覆盖；换签名需卸载重装（会丢 SharedPreferences，但外部补丁目录一般保留）。
- **游戏更新**：包名/目录/资源结构可能变化；需重新验证 `resources` 路径与汉化包兼容性。
- **合规**：不内嵌汉化文本；运行时从第三方仓库下载，注意仓库可用性与授权。

---

## 10. 快速命令

```powershell
# 构建
$env:JAVA_HOME="C:\Users\35646\.jdks\jdk-21.0.13+9"
cd F:\.Vsc\android\lcc
.\gradlew.bat :app:assembleDebug

# 安装
F:\.Dev\platform-tools\adb.exe install -r app\build\outputs\apk\debug\app-debug.apk

# 触发自动监听流程（会拉起游戏）
F:\.Dev\platform-tools\adb.exe shell am start -n com.example.limbuspatcher/.ui.LaunchGameActivity

# 观察监听日志
F:\.Dev\platform-tools\adb.exe logcat -s LimbusAutoWatch

# 帧率
F:\.Dev\platform-tools\adb.exe shell dumpsys gfxinfo com.example.limbuspatcher reset
F:\.Dev\platform-tools\adb.exe shell dumpsys gfxinfo com.example.limbuspatcher

# 发布（示例）
gh release create v1.2.0 --title "Limbus Patcher v1.2.0" --notes-file NOTES.md assets\*.apk
```

---

## 11. 当前状态一句话

> 功能闭环已完整（下载 / 导入 / 自动监听注入 / 手动兜底 / 快捷方式 / 自动隐藏），Release 与 CI 均已发布；下一步重点是把 P0 的时序竞态与“无写入场景”做稳，并把扫描改成事件驱动。

## 12. v1.2.0 改动与度量

| P0 | 实现与边界 | 真机验收命令与场景 |
| --- | --- | --- |
| 无写入 | 保留 60 秒预算，到期提示等游戏检查完成后手动注入。 | 资源最新时用 adb shell am start -n com.example.limbuspatcher/.ui.LaunchGameActivity 启动并观察提示。 |
| 静默判断 | 比较逐文件大小与修改时间，至少连续 6 次稳定且静默 1.8 秒，覆盖前再次确认。更长的下载停顿仍可能触发注入。 | 写入中加入 600ms 暂停，用 adb logcat -s LimbusAutoWatch 核对注入时点。 |
| 文件替换 | 同目录临时文件、长度校验、逐文件原子移动。出错时可能已有部分文件完成替换。 | 用 adb shell 并发读取目标资源，核对只读到完整旧文件或新文件。 |
| 手动优先 | 手动取消监听，服务端限时等待，复制锁串行化，接续中的手动请求可复用刚完成的结果。 | 监听时快速连点，用 adb logcat -s LimbusAutoWatch 核对覆盖计数。 |
| 断连恢复 | Binder 死亡后重绑，最多重新监听一次，悬浮球看门狗限时 65 秒。重连时已有写入成为新基线。 | 在 adb shell 结束 Shizuku 用户服务后，观察日志和悬浮球状态。 |

JDK 21 离线执行 :app:assembleDebug 和 :app:assembleRelease，均通过，含 Release R8。Debug APK 为 8,353,872 字节，Release APK 为 1,608,679 字节，历史 Release 约 1.59 MB。轮询间隔由 150ms 调至 300ms。逐文件快照增加单次扫描的元数据读取，CPU 净变化需实测。ADB 未列出设备，表内真机验收及第 7 节的冷启动、滑动帧时间指标均待复测。

### 12.1 PA2573 真机回归

Release v1.2.0（versionCode 4）覆盖安装成功。PA2573 上 adb getprop 报告 Android 17，游戏版本为 1.120.1。冷启动快捷入口后，游戏 Activity 成为前台，Shizuku 正常连接。

| 事件 | 设备日志时间 |
| --- | --- |
| 开始监听 | 22:46:31.533 |
| 检测到写入，目录内共 2478 个文件 | 22:47:02.336 |
| 静默确认后开始注入 | 22:47:05.940 |
| 自动注入成功，覆盖 2478 个文件 | 22:47:09.380 |

用 adb shell stat 验证 JP_AbDlg_Faust.json 为补丁版的 3750 字节。成功后等待约 3 秒再查询 adb shell dumpsys activity services com.example.limbuspatcher，未找到 OverlayService。快捷中转 Activity 的 am start -W TotalTime 为 172ms，主界面冷启动和滑动帧率仍待单独测量。无写入、模拟 600ms 停顿、连点与断连专项仍待验证。

### 12.2 v1.2.1 注入延迟回归

扫描合并文件属性读取，写入阶段轮询间隔设为 150ms，至少连续两次稳定且静默 850ms 后开始覆盖。用复制流字节计数核对长度，以同目录 rename 原子替换。窗口缩短后，超过 850ms 的下载停顿仍可能触发提前覆盖，600ms 模拟专项待验证。

PA2573 真机检测到写入后 1.38 秒开始覆盖，再用 1.79 秒自动完成 2478 个文件。两阶段总耗时从 v1.2.0 的 7.04 秒降至 3.18 秒。样例文件由游戏写回的 4035 字节恢复到补丁的 3750 字节，悬浮球自动隐藏，游戏主界面显示中文。停在标题页且不产生写入时仍会在 60 秒后提示。Debug、Release 和 Release R8 构建均通过。
