# SkyTube KTV Edition — 五款 ARMv7 机顶盒物理真机测试方案与验收清单

> **应用包名**：`free.rm.skytube.ktv`  
> **主入口 Activity**：`free.rm.skytube.ktv/free.rm.skytube.ktv.ui.KtvMainActivity`  
> **Debug APK 产物**：`app/build/outputs/apk/debug/app-debug.apk`  
> **目标系统范围**：Android 5.0 (API 21) – Android 9.0 (API 28)  
> **目标架构**：ARMv7 32-bit（`armeabi-v7a`），APK 当前含 0 个 `.so` 原生库（纯 DEX 字节码）

---

## 一、诚实边界说明（云端已验证 vs 必须真机实测）

| 项目 | 当前状态 | 说明 |
| :--- | :--- | :--- |
| 代码编译、资源打包、Dex 产物与 ABI 核查 | **已完成并验证** | 云端 Gradle 构建成功，APK 含 0 个 `.so` 文件 |
| 队列管理、响应式列数计算、流格式策略、双屏发现兜底逻辑 | **已完成并验证** | 21/21 项 JVM JUnit 5 单元测试全部通过 |
| 实网 YouTube 搜索、NewPipe 提取、ExoPlayer 硬解帧率与音画同步 | **尚未在真机硬件验证** | 必须在五款目标物理机顶盒上实测 |
| VGA 触摸屏多分辨率触控体验与 HDMI 异显 `Presentation` 热插拔 | **尚未在真机硬件验证** | 强依赖各芯片厂 BSP/ROM 的双屏异显驱动 |
| 连续 2 小时以上 KTV 点歌播放内存与稳定性压力测试 | **尚未在真机硬件验证** | 需在 1GB / 2GB 真实机顶盒上采集 `meminfo` |

---

## 二、真机测试前必做环境采集（每台机顶盒执行一次）

在 PC 通过网络 ADB（`adb connect <盒子IP>:5555`）或 USB ADB 连接机顶盒后，先执行以下命令确认真实系统参数（**不可仅凭芯片型号臆测 ABI 与双屏模式**）：

```bash
# 1. 核查真实系统 ABI 与 Android 版本
adb shell getprop ro.product.cpu.abilist
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk

# 2. 核查物理内存与可用堆大小
adb shell cat /proc/meminfo | head -n 5
adb shell getprop dalvik.vm.heapsize

# 3. 核查当前 VGA 主屏分辨率与密度（DPI）
adb shell wm size
adb shell wm density

# 4. 关键：核查系统当前上报的逻辑显示屏数量与 FLAG_PRESENTATION 标志
adb shell dumpsys display | grep -E "DisplayDeviceInfo|DisplayInfo|mDisplayId|FLAG_PRESENTATION|real "

# 5. 核查硬件视频解码器（确认 H.264 / AVC 硬解存在）
adb shell dumpsys media.codec | grep -iE "avc|h264|vp9|omx\." | head -n 30
```

### 双屏前置判定标准（极其重要）
- 若 `dumpsys display` 中**出现 2 个及以上 `DisplayInfo`**（例如 `displayId=0` 为 VGA、`displayId=1` 或 `2` 为 HDMI）：
  - 若第二屏含 `FLAG_PRESENTATION`：`DisplayController` 直接走标准 Presentation 路径。
  - 若第二屏缺少 `FLAG_PRESENTATION` 但非 `FLAG_PRIVATE` 且未熄屏：`DisplaySelectionHelper` 自动触发老旧 ROM 兜底路径接管该副屏。
- 若 `dumpsys display` 中**仅出现 1 个 `DisplayInfo`**（说明固件处于 VGA+HDMI 硬件克隆同显模式）：
  - 本应用将安全运行在 **VGA 单屏模式**（不闪退），但系统未暴露独立第二屏；需先在机顶盒系统设置或联系方案商切换至“双屏异显（Dual Display / Presentation）”固件后，再测 HDMI 独立播放。

---

## 三、安装与日志抓取命令

```bash
# 安装 APK（支持覆盖安装）
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 启动应用
adb shell am start -n free.rm.skytube.ktv/free.rm.skytube.ktv.ui.KtvMainActivity

# 实时抓取 KTV 关键模块、ExoPlayer 与崩溃日志
adb logcat -c
adb logcat -v time | grep -E "SkyTube_|SkyTubeKtvApp|NewPipeService|ExoPlayer|AndroidRuntime|Presentation|DisplayManager"
```

---

## 四、五款目标硬件平台专项风险与检查重点

| 硬件平台 | 系统版本 | 专项风险点 | 必须重点核查项 |
| :--- | :--- | :--- | :--- |
| **海思 Hi3798MV200** | Android 7 (API 24) | 海思专有 `OMX.hisi.*` 解码器对高码率 VP9 偶发花屏或掉帧；部分运营商/KTV 固件默认关闭双屏异显 | 1. 核查 ExoPlayer 实际优先选中 `MPEG_4` (H.264) 流<br>2. 核查 `dumpsys display` 双屏上报与 `SurfaceView` 在 HDMI 上不黑屏 |
| **晶晨 Amlogic S905D3** | Android 9 (API 28) | Android 9 音频焦点采用 `AudioFocusRequest`；`Presentation` 沉浸式导航栏偶发闪现；高配常配 4K HDMI | 1. 验证 `Display.getMode()` 正确识别 1080p/4K HDMI 而不强改分辨率<br>2. 验证插拔系统通知/其它音源时音频焦点正确暂停与恢复<br>3. 验证 Glide 禁用 Hardware Bitmap 后无渲染报错 |
| **瑞芯微 RK3288** | Android 5 (API 21) & Android 7 (API 24) | **Android 5 重点难点**：无 `Display.getMode()`（须走 `getRealSize`）；老系统 CA 根证书可能过期导致 HTTPS 报错；部分 RK3288 ROM 缺少 `FLAG_PRESENTATION`；常为 1GB/2GB RAM | 1. Android 5 上验证无 `NoSuchMethodError`（确认 `DisplayController` / `AudioFocus` API 分支正常）<br>2. 若 HTTPS 访问 YouTube 报 SSL 证书过期，核查系统时间与系统根证书<br>3. 核查 1GB/2GB 内存下连续滑页缩略图无 OOM |
| **全志 Allwinner A40** | Android 7 (API 24) | 低功耗四核 Cortex-A7 算力偏弱，1080p 软解会卡顿；VGA 常见 1280×800 / 1280×720；部分固件热插拔 HDMI 广播有 1–3 秒延迟 | 1. 验证 H.264 硬解流畅度及 UI 触控响应不卡顿<br>2. 验证点击顶部状态胶囊手动重扫 HDMI 生效<br>3. 验证 1280×800 屏下网格与底部控制栏无遮挡 |
| **全志 Allwinner H6** | Android 7 (API 24) | 常见 VGA+HDMI 异显 KTV 方案，HDMI 拔插时 `Surface` 销毁重连易触发 `InvalidDisplayException` 或 ExoPlayer 黑屏有声 | 1. 播放中途连续 5 次拔插 HDMI 线，确认无崩溃、无黑屏有声<br>2. 核查 `PlayerView` 从 HDMI 切回 VGA 预览再切回 HDMI 均能正常出画 |

---

## 五、八大核心测试场景与验收标准

### T1. 安装、冷启动与基础运行
- [ ] 在目标机顶盒执行 `adb install -r` 成功，无 `INSTALL_FAILED_NO_MATCHING_ABIS` 或 `INSTALL_PARSE_FAILED`。
- [ ] 冷启动自动进入横屏主界面，默认触发首屏“KTV 伴奏”搜索并展示视频卡片。
- [ ] 屏幕保持常亮（`keepScreenOn`），静置 15 分钟点歌屏与电视屏不自动熄屏休眠。

### T2. VGA 点歌屏多分辨率适配（1280×720 / 1280×800 / 1920×1080）
- [ ] **1280×720**：顶部搜索栏、快捷分类芯片、左侧视频网格（自动 2–3 列）、右侧待播/已播面板、底部控制栏全部清晰完整，无文字重叠或按钮被裁切。
- [ ] **1280×800**：同上，纵向卡片间距均匀，触摸点击热区舒适。
- [ ] **1920×1080**：左侧网格自动扩展至 3–4 列，字体与图标比例协调不发虚。
- [ ] 左侧视频列表与右侧待播/已播列表可完全独立上下滚动，互不干扰。

### T3. YouTube 搜索、缩略图与分页加载
- [ ] 输入中文（如“周杰伦 KTV”）、粤语、英文关键词搜索，结果正常返回。
- [ ] 视频缩略图加载清晰、快速滑动不卡顿不闪退；时长徽标与直播 `LIVE` 徽标正确显示。
- [ ] 向下滚动到底部自动加载下一页（显示“正在加载更多歌曲…”），无重复条目。
- [ ] 播放过程中切换搜索关键词，当前播放歌曲不中断、队列不丢失。

### T4. 待播 / 已播队列管理与状态机
- [ ] **空闲点歌**：空闲时点击卡片 A → 立即开始解析并播放，右侧待播高亮“播放”。
- [ ] **忙时点歌**：播放 A 时连续点击 B、C、D → 不打断 A，待播队列按 `[A(播放), B(#1), C(#2), D(#3)]` 排列。
- [ ] **置顶规则**：A（播放中）和 B（等待第 1 位）无置顶按钮；点击 D 的置顶 → 待播变为 `[A(播放), D(#1), B(#2), C(#3)]`。
- [ ] **删除规则**：删除等待中的 B → 不打断 A；删除正在播放的 A → 自动切至 D。
- [ ] **已播记录**：仅在歌曲真正起播后写入“已播”，按时间顺序排列；播放中多次暂停/恢复/拖动进度条，已播中不产生重复条目。
- [ ] **自动连播与结束边界**：自然播完当前歌曲自动切下一首；播完最后一首后进入空闲态，绝不自动把“已播”重新塞回“待播”。
- [ ] **重播与清空已播**：点击已播歌曲的“重播”加入播放/待播；点击“清空已播”仅清空已播记录，不影响当前播放与待播列表。

### T5. 播放控制、音视频解码与音频焦点
- [ ] 底部控制栏“上一首 / 播放暂停 / 下一首 / 进度条拖动 / 系统音量滑块”全部响应准确，进度时间与实际播放同步。
- [ ] 播放 720p / 1080p 歌曲连续 10 分钟音画同步，无明显掉帧、花屏或爆音。
- [ ] 确认流选型优先命中 H.264 (`MPEG_4`)，在 Android 5–7 老芯片上硬解流畅。

### T6. VGA + HDMI 双屏独立显示与热插拔容错
- [ ] **双屏开机**：VGA 仅显示点歌界面（底部不显示多余小视频窗），顶部显示绿色 `HDMI 双屏 <分辨率>`；HDMI 电视仅显示纯全屏视频画面（无菜单、无队列、无搜索框、无控制按钮）；空闲时 HDMI 显示极简待机页。
- [ ] **播放中拔掉 HDMI 线**：应用不闪退，队列与播放状态保留，视频自动回落 VGA 底部预览窗，顶部状态切为 `VGA 单屏模式`。
- [ ] **播放中重新插入 HDMI 线**（或点击顶部状态胶囊手动重扫）：视频自动切回 HDMI 纯全屏输出，VGA 隐藏底部预览窗。
- [ ] **单屏开机（未接 HDMI）**：应用正常启动并在 VGA 底部预览窗播放，顶部显示 `VGA 单屏模式`。

### T7. 长时间稳定性与内存压力测试（连续 2 小时）
每 30 分钟执行一次内存采集，记录 `TOTAL PSS` 与 `Native/Dalvik Heap`：

```bash
adb shell dumpsys meminfo free.rm.skytube.ktv | grep -E "TOTAL|Native Heap|Dalvik Heap|Graphics"
```

- [ ] 连续播放并切歌 30+ 首、搜索翻页 20+ 次后，无 OOM 崩溃、无 ANR、无画面卡死。
- [ ] `TOTAL PSS` 稳定在平台可接受范围内（Glide 内存缓存已限制在 16MB–24MB 且采用 `RGB_565`），无持续线性泄漏。
- [ ] 按 Home 退至后台再返回前台，HDMI `Presentation` 正确销毁与重建，日志中无 `WindowLeaked` 异常。

### T8. 弱网与异常视频流容错
- [ ] 断网状态下点击搜索，界面展示明确无网络提示与“重试”按钮，不闪退。
- [ ] 遇到受限/解析失败视频时，队列顶部弹出失败提示，且**绝不将该失败歌曲写入“已播”**；若待播队列仍有后续歌曲，2 秒后自动跳过播放下一首，不卡死整个点歌队列。

---

## 六、五款平台验收签署记录表

| 芯片平台 | 测试系统 | 实际 ABI | 双屏模式 | T1 | T2 | T3 | T4 | T5 | T6 | T7 | T8 | 备注 / 问题单号 |
| :--- | :--- | :--- | :--- | :-: | :-: | :-: | :-: | :-: | :-: | :-: | :-: | :--- |
| 海思 Hi3798MV200 | Android 7 | | | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | |
| 晶晨 S905D3 | Android 9 | | | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | |
| 瑞芯微 RK3288 | Android 5 | | | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | |
| 瑞芯微 RK3288 | Android 7 | | | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | |
| 全志 A40 | Android 7 | | | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | |
| 全志 H6 | Android 7 | | | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | [ ] | |
