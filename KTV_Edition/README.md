# SkyTube KTV Edition

一款基于开源 **SkyTube**（GPLv3）深度重构的轻量级 **Android 机顶盒双屏 KTV 点歌播放器**，面向 ARMv7 32-bit 平台（Android 5–9），支持 VGA 触摸点歌屏与 HDMI 电视纯全屏独立输出。

---

## 核心特性

- **YouTube 点歌搜索与分页加载**：复用 NewPipeExtractor 核心解析链路，支持中文/粤语/英文关键词搜索、快捷 KTV 分类标签、缩略图展示与滚动自动翻页。
- **VGA 横屏响应式点歌界面**：自适应 `1280×720`、`1280×800`、`1920×1080` 及不同 DPI（mdpi / tvdpi / hdpi / xhdpi），左侧搜索网格与右侧歌单独立滚动，触控热区 ≥ 48dp。
- **待播 / 已播歌单与统一播放状态机**：
  - 空闲点歌立即播放，忙时点歌追加待播不打断当前播放。
  - 支持置顶（排除正在播放及队首）、删除、切歌、上一首、重播、清空已播与自然播完自动连播。
  - 仅在真正起播进入 `PLAYING` 时按唯一 `entryId` 记录已播历史（不重复记录、失败歌曲绝不入账、队列播完回落空闲绝不回填）。
- **VGA + HDMI 双屏独立显示**：
  - HDMI 副屏通过 `android.app.Presentation` 输出纯全屏视频（无菜单、无列表、无控制栏），绝不强制修改系统分辨率。
  - 支持 HDMI 热插拔无感切换与单屏自动安全降级；兼容部分缺少 `FLAG_PRESENTATION` 标志的老旧 Android 5–7 机顶盒固件。
- **低内存 ARMv7 优化**：
  - 优先选择 H.264（`MPEG_4`）硬件解码流。
  - Glide 启用 `RGB_565` 解码与有界内存/磁盘缓存（16–24 MB 内存缓存 / 40 MB 磁盘缓存），适配 1GB–2GB 机顶盒。
  - 全项目已演进为 **41 个 Kotlin 文件 + 1 个 Glide Java 注解模块**，产物含 **0 个 `.so` 原生库**，原生兼容 `armeabi-v7a`。

---

## 目标硬件平台（Android 5–9 / ARMv7）

- 海思 HiSilicon Hi3798MV200（Android 7）
- 晶晨 Amlogic S905D3（Android 9）
- 瑞芯微 Rockchip RK3288（Android 5 / Android 7）
- 全志 Allwinner A40（Android 7）
- 全志 Allwinner H6（Android 7）

---

## 构建与测试

```bash
# 运行全部 JVM 单元测试（JUnit 5）
gradle :app:testDebugUnitTest

# 构建 Debug APK（app/build/outputs/apk/debug/app-debug.apk）
gradle :app:assembleDebug

# 构建 Release 未签名 APK（app/build/outputs/apk/release/app-release-unsigned.apk，含 R8 压缩）
gradle :app:assembleRelease
```

---

## 项目文档

- [上游代码同步与长期维护规范](docs/UPSTREAM_MAINTENANCE_GUIDE.md)
- [第三方依赖完整清单与升级审核规范](docs/DEPENDENCY_MANIFEST.md)
- [五款 ARMv7 机顶盒物理真机测试方案与验收清单](docs/HARDWARE_TEST_PROTOCOL.md)
- [项目总交付与部署指南](docs/DELIVERY_GUIDE.md)

---

## 开源许可

本项目基于 [SkyTube](https://github.com/SkyTubeTeam/SkyTube) 二次开发，遵循 **GNU General Public License v3.0 (GPLv3)**，详见 [LICENSE](LICENSE)。
