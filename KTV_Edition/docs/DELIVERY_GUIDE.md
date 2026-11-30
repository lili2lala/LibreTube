# SkyTube KTV Edition — 项目总交付与部署指南

## 一、交付摘要

| 维度 | 最终交付结果 |
| :--- | :--- |
| 应用名称 | `SkyTube KTV Edition` |
| 应用包名 (`applicationId`) | `free.rm.skytube.ktv`（单一构建线，已移除 `oss`/`extra` 多风味与 Chromecast） |
| 主入口 Activity | `free.rm.skytube.ktv.ui.KtvMainActivity`（横屏、常亮、支持 Touch & Leanback 启动器） |
| 版本号 | `1.0.0-ktv` (`versionCode = 60`) |
| 系统兼容配置 | `minSdkVersion 19` / `targetSdkVersion 28` / `compileSdkVersion 34`（核心面向 Android 5–9，API 21–28） |
| 源码结构 | 41 个 Kotlin 文件（主代码 + 测试） + 1 个 Glide Java 注解配置类 (`SkyTubeGlideModule.java`) |
| Debug APK | `app/build/outputs/apk/debug/app-debug.apk`（**14.86 MB**，4 DEX，**0 个 `.so`**） |
| Release APK（R8 压缩） | `app/build/outputs/apk/release/app-release-unsigned.apk`（**4.63 MB**，2 DEX，**0 个 `.so`**） |
| 自动化单元测试 | **21 / 21 项 JUnit 5 全部通过（0 失败，0 跳过）** |

---

## 二、最终架构模块总览

```text
app/src/main/java/free/rm/skytube/
├── app/
│   ├── SkyTubeApp.kt                  # Application 入口、RxJava 全局容错与网络辅助
│   ├── Settings.kt                    # SharedPreferences 轻量化配置（默认 H.264 优先、360p–1080p）
│   ├── StreamSelectionPolicy.kt       # 音视频选流策略（MPEG_4/H.264 优先，兼顾 ARMv7 硬解）
│   └── Utils.kt                       # 通用工具函数
├── businessobjects/
│   ├── Logger.kt                      # 统一日志门面（TAG 前缀 SkyTube_）
│   └── YouTube/
│       ├── POJOs/                     # CardData.kt, YouTubeChannel.kt, YouTubeVideo.kt, VideoDuration.kt
│       ├── VideoStream/               # VideoQuality.kt, VideoResolution.kt
│       └── newpipe/                   # NewPipeService.kt, VideoPager.kt, Pager.kt, PagerBackend.kt,
│                                      # NewPipeUtils.kt, NewPipeException.kt, ChannelId.kt, ContentId.kt, VideoId.kt
├── gui/
│   ├── SkyTubeGlideModule.java        # Glide 4.15.0 低内存 ARMv7 有界缓存 + RGB_565 配置
│   └── businessobjects/
│       └── DatasourceBuilder.kt       # ExoPlayer r2.9.6 渐进流/音视频字幕合流构建器
└── ktv/
    ├── model/
    │   └── KtvVideoItem.kt            # 纯不可变 KTV 视频模型（零上游依赖）
    ├── source/                        # 【唯一上游视频解析适配层】
    │   ├── KtvMediaSourceModels.kt    # 纯 KTV 流/搜索分页/字幕模型（零 NewPipe 暴露）
    │   ├── VideoSourceContract.kt     # VideoSearchService / VideoDetailService / VideoStreamService 清晰接口
    │   ├── SkyTubeVideoMapper.kt      # 上游 POJO → KTV 模型映射器
    │   └── VideoSourceManager.kt      # 唯一封装 NewPipeService / VideoPager / StreamSelectionPolicy 的实现
    ├── playback/
    │   ├── PlaybackState.kt           # 7 态播放状态机枚举
    │   ├── QueueEntry.kt              # 待播/已播不可变数据快照
    │   ├── PlaylistManager.kt         # 纯 Kotlin 线程安全待播/已播队列核心引擎
    │   ├── KtvMediaSourceFactory.kt   # 消费 KtvResolvedStream 的独立 ExoPlayer 媒体源组装器
    │   └── PlaybackManager.kt         # 统一单 SimpleExoPlayer 播放控制（仅依赖 VideoStreamService 接口）
    ├── display/
    │   ├── DisplaySelectionHelper.kt  # 纯 Kotlin 双屏筛选与老旧 ROM 兜底策略
    │   ├── HdmiPresentation.kt        # 纯全屏 HDMI Presentation（API 21–28 沉浸式全屏）
    │   └── DisplayController.kt       # DisplayManager 热插拔监听、API 21–28 分辨率读取与单屏降级
    └── ui/
        ├── ResponsiveGridHelper.kt    # 多分辨率/多 DPI 网格动态列数计算器
        ├── SearchResultAdapter.kt     # 左侧视频卡片适配器
        ├── QueueAdapter.kt            # 右侧待播队列适配器（置顶/删除）
        ├── PlayedAdapter.kt           # 右侧已播列表适配器（重播）
        └── KtvMainActivity.kt         # VGA 主点歌屏 Activity（仅依赖 VideoSearchService / PlaybackManager / DisplayController）
```

---

## 三、八阶段实施总览

1. **第一阶段**：完成原始 SkyTube 源码、依赖、ABI 与 Android 5–9 兼容性全量审计。
2. **第二阶段**：清理 16 项非 KTV 依赖及下载/书签/订阅/评论/SponsorBlock/Chromecast 等冗余功能；收敛至单一构建线并启用 Kotlin；调整 `StreamSelectionPolicy` 优先 H.264/MPEG-4。
3. **第三阶段**：实现 VGA 横屏四区响应式主界面（`values` / `values-w960dp` / `values-w1200dp` + `ResponsiveGridHelper`）与 `KtvSearchRepository` 分页搜索。
4. **第四阶段**：实现 `PlaylistManager` 与单 `SimpleExoPlayer` `PlaybackManager` 状态机，完善待播/已播队列管理、音频焦点兼容与错误自动跳歌。
5. **第五阶段**：实现 `DisplayController` + `HdmiPresentation` 双屏独立显示、热插拔无缝切换、单屏安全降级及 `SkyTubeGlideModule` 低内存缓存限制。
6. **第六阶段**：清理 8 个无引用旧版遗留文件，分三批将剩余 23 个核心 Java 模块与测试全部迁移为 Kotlin（仅有意保留 1 个 67 行 Glide 注解配置类）。
7. **第七阶段**：输出五款目标 ARMv7 机顶盒物理真机测试方案、ADB 诊断命令与验收签署清单（`docs/HARDWARE_TEST_PROTOCOL.md`）。
8. **第八阶段**：完成 Debug 与 Release（R8 压缩）双构建线全量核验、21/21 单元测试回归与项目总交付文档归档。

---

## 四、正式量产签名部署建议

`app/build/outputs/apk/release/app-release-unsigned.apk`（4.63 MB）已通过 R8 代码压缩与资源优化。量产或装机分发前，请使用贵司自有正式签名密钥签名并做 zipalign：

```bash
# 1. 对齐优化
zipalign -v -p 4 app/build/outputs/apk/release/app-release-unsigned.apk skytube-ktv-aligned.apk

# 2. 使用正式 keystore 签名（兼容 Android 5–9，启用 v1 + v2 签名）
apksigner sign \
  --ks /path/to/your-release.jks \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --out skytube-ktv-v1.0.0-release.apk \
  skytube-ktv-aligned.apk

# 3. 核验签名
apksigner verify --verbose skytube-ktv-v1.0.0-release.apk
```

> **重要提示**：由于需兼容 Android 5（API 21）与 Android 6（API 23），签发 Release APK 时务必保留 `--v1-signing-enabled true`（JAR 签名），不可仅启用 v2/v3 签名。

---

## 五、最终状态边界声明

- **已完成并验证**：全部源码改造、功能精简、Kotlin 迁移、21/21 项 JVM 单元测试、Debug APK（14.86 MB / 0 `.so`）与 Release APK（4.63 MB / 0 `.so`）编译通过。
- **仍须真机验证后方可量产**：在五款目标物理机顶盒（Hi3798MV200 / S905D3 / RK3288 / Allwinner A40 / Allwinner H6）上按 `docs/HARDWARE_TEST_PROTOCOL.md` 完成实网 YouTube 播放、硬件 H.264 解码、VGA 触摸与 HDMI 异显热插拔实测签收。
