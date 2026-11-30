# SkyTube KTV Edition — 上游代码同步与长期维护规范

> **核心目标**：保持 **SkyTube 官方视频解析与基础播放链路** 与 **KTV 独立业务系统** 之间的清晰隔离边界，使未来同步 SkyTube 官方 `NewPipeExtractor` / 播放器 / 网络更新时，**无需重写 KTV 点歌界面、歌单状态机与双屏显示系统**。

---

## 一、仓库与分支治理（保留上游来源）

建议采用 **双远端 + 隔离分支** 模式维护独立仓库：

```bash
# 1. 配置自己的 SkyTube KTV Edition 独立仓库（origin）与官方上游（upstream）
git remote add origin <你的 SkyTube-KTV-Edition 仓库地址>
git remote add upstream https://github.com/SkyTubeTeam/SkyTube.git
git remote set-url --push upstream DISABLED   # 防止误推送至官方仓库

# 2. 日常拉取官方上游（只拉取，不直接覆盖主干）
git fetch upstream --tags

# 3. 每次同步上游版本时新建独立升级分支
git checkout -b chore/sync-upstream-<官方版本号或日期>
```

---

## 二、代码分层与修改红线（三大隔离区）

全项目按“**上游核心区 → 唯一适配层 → KTV 独立系统区**”三层严格划分，避免将 KTV 业务逻辑混入上游类：

| 分层区域 | 包路径 | 维护与修改红线 |
| :--- | :--- | :--- |
| **A. 上游核心区**<br>（随官方同步） | `free.rm.skytube.businessobjects.YouTube.newpipe.*`<br>`free.rm.skytube.businessobjects.YouTube.POJOs.*`<br>`free.rm.skytube.businessobjects.YouTube.VideoStream.*`<br>`free.rm.skytube.app.StreamSelectionPolicy`<br>`free.rm.skytube.gui.businessobjects.DatasourceBuilder` | **尽量不改动**；仅保留极少量 KTV 必需改动（例如 `StreamSelectionPolicy` 中将 `MPEG_4` 排在 `WEBM` 之前以优先 ARMv7 硬解）。每次上游更新时重点比对本区变更。 |
| **B. 唯一视频解析适配层**<br>（隔离防火墙） | `free.rm.skytube.ktv.source.*`<br>• `VideoSourceContract.kt`（三接口：`VideoSearchService` / `VideoDetailService` / `VideoStreamService`）<br>• `KtvMediaSourceModels.kt`（纯 KTV 模型）<br>• `SkyTubeVideoMapper.kt`（POJO 转换器）<br>• `VideoSourceManager.kt`（唯一实现类） | **全 KTV 系统中唯一允许引用 `NewPipeService`、`VideoPager`、`StreamSelectionPolicy` 及 `org.schabi.newpipe.*` 的包**。当上游 NewPipeExtractor API 变化时，只需在此层做适配修改。 |
| **C. KTV 独立系统区**<br>（零上游解析依赖） | • **KTV UI**：`free.rm.skytube.ktv.ui.*`<br>• **纯模型**：`free.rm.skytube.ktv.model.*`<br>• **队列管理**：`free.rm.skytube.ktv.playback.PlaylistManager`<br>• **播放调度**：`free.rm.skytube.ktv.playback.PlaybackManager`、`KtvMediaSourceFactory`<br>• **双屏显示**：`free.rm.skytube.ktv.display.DisplayController`、`HdmiPresentation`、`DisplaySelectionHelper` | **严禁直接 import `org.schabi.newpipe.*` 或 `NewPipeService` / `VideoPager`**。<br>• KTV UI 仅通过 `VideoSearchService` 接口发起搜索与翻页。<br>• `PlaybackManager` 仅通过 `VideoStreamService` 接口获取 `KtvResolvedStream`，**绝不承担搜索或 NewPipe 解析工作**。 |

### 架构隔离自动化自检命令
每次提交代码或合并上游更新前，执行以下命令，确认 `ktv/ui`、`ktv/model`、`ktv/playback`、`ktv/display` 对 `NewPipeExtractor` 的直接引用数为 **0**：

```bash
grep -rnE "org\.schabi\.newpipe|NewPipeService|VideoPager|StreamSelectionPolicy" \
  app/src/main/java/free/rm/skytube/ktv/ui \
  app/src/main/java/free/rm/skytube/ktv/model \
  app/src/main/java/free/rm/skytube/ktv/playback \
  app/src/main/java/free/rm/skytube/ktv/display
# 预期输出：空（退出码 1，表示 0 违规引用）
```

---

## 三、SkyTube 官方版本标准十步升级流程

每次 SkyTube 官方发布新版本（特别是修复 YouTube 解析失效的 `NewPipeExtractor` 版本）时，严格按以下 10 步执行：

1. **获取新版本源代码**：
   ```bash
   git fetch upstream --tags
   git log --oneline <上次同步基线>..upstream/master -- \
     app/build.gradle \
     app/src/main/java/free/rm/skytube/businessobjects/YouTube/newpipe/ \
     app/src/main/java/free/rm/skytube/app/StreamSelectionPolicy* \
     app/src/main/java/free/rm/skytube/gui/businessobjects/DatasourceBuilder*
   ```
2. **比较上游修改**：仅聚焦视频解析、网络请求、选流策略与播放器相关 diff，**忽略**已被 KTV 版精简移除的模块（下载、书签、订阅、评论、SponsorBlock、Chromecast、旧 UI）。
3. **检查 NewPipeExtractor 更新**：核对上游 `app/build.gradle` 中 `NewPipeExtractor` 与 `nanojson` 的版本号变化，以及 `NewPipeService` / `VideoPager` / `NewPipeUtils` 的 API 改动。
4. **检查播放器更新**：若上游更新 ExoPlayer 版本，**先按 `docs/DEPENDENCY_MANIFEST.md` 五项准入标准评估 Android 5–9 与 ARMv7 硬解兼容性**；除非必要，保持 r2.9.6 稳定基线。
5. **检查网络模块更新**：检查 `okhttp-client`、`User-Agent`、`OkHttpDownloader` 及 TLS 配置变化，确认不破坏 Android 5 HTTPS 连接。
6. **合并必要修改**：仅将上游核心解析/网络/选流修复移植到 A 区（上游核心区），保持 KTV 版精简策略（例如维持 `StreamSelectionPolicy` 中 `MPEG_4` 优先）。
7. **解决代码冲突并适配 B 区**：若 `NewPipeExtractor` 接口签名变更，仅在 `free.rm.skytube.ktv.source`（`VideoSourceManager.kt` / `SkyTubeVideoMapper.kt`）完成适配，C 区零修改或极小修改。
8. **编译与单元测试回归**：
   ```bash
   gradle :app:testDebugUnitTest --rerun-tasks
   gradle :app:assembleDebug
   gradle :app:assembleRelease
   ```
   同时执行本文第二节“架构隔离自动化自检命令”与 APK `.so` 数量检查（保持 `0` 个 `.so` 或完整含 `armeabi-v7a`）。
9. **执行五款硬件平台兼容性测试**：严格按 `docs/HARDWARE_TEST_PROTOCOL.md` 在以下 5 款机顶盒完成 T1–T8 回归签收：
   - 海思 Hi3798MV200（Android 7）
   - 晶晨 Amlogic S905D3（Android 9）
   - 瑞芯微 Rockchip RK3288（Android 5 / 7）
   - 全志 Allwinner A40（Android 7）
   - 全志 Allwinner H6（Android 7）
10. **发布新的 KTV 版本并记录升级台账**：更新 `app/build.gradle` 中的 `versionName` / `versionCode`，按 `docs/DELIVERY_GUIDE.md` 完成 v1+v2 签名打包，并在下方“第四节 上游同步台账”登记变更记录。

---

## 四、上游同步与版本升级台账（每次升级必须填写）

| KTV 版本 | 同步日期 | 上游 SkyTube 基线 | NewPipeExtractor 版本 | 核心合并内容 | 适配层/冲突处理 | 依赖变更 | 5 平台真机验收 |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `1.0.0-ktv` (code 60) | 2026-11-24 | `cuseai/SkyTube` (2.999 基线) | `skytube-2026-09-12` | 初始双屏 KTV 架构落地：精简非 KTV 功能、建立 `VideoSourceManager` 独立解析适配层、H.264 优先选流、全量 Kotlin 化（41 `.kt` + 1 Glide `.java`） | 全新建立 `ktv.source` 隔离层，C 区零直接引用 `NewPipeExtractor` | 移除 16 项冗余依赖（含 YouTube API Client / Chromecast / Preference 等）；保留核心依赖清单见 `docs/DEPENDENCY_MANIFEST.md` | 待实机签收（见 `docs/HARDWARE_TEST_PROTOCOL.md`） |
| `1.0.0-ktv` (code 60) | 2026-11-26 | `SkyTubeTeam/SkyTube` (`v3.004`) | `skytube-2026-10-24` | 同步 `SkyTubeTeam/NewPipeExtractor` 至 `skytube-2026-10-24`（仅更新解析器依赖，未引入非 KTV 模块改动） | 零代码冲突，`ktv.source` 与业务层无任何修改；架构隔离自检 `0 leaks` | `NewPipeExtractor`: `skytube-2026-09-12` → `skytube-2026-10-24`（传递：`jsoup` `1.23.1→1.23.2`、`protobuf-javalite` `4.36.1→4.36.2`；其余依赖冻结不动） | 待 5 平台实机签收（重点验证 Android 5 RK3288 搜索/播放） |
