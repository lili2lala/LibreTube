# SkyTube KTV Edition — 第三方依赖完整清单与升级审核规范

> **生效原则**：**不得随意升级任何第三方依赖**。本项目需严格保证 **Android 5–9（API 21–28）** 与 **ARMv7 32-bit（`armeabi-v7a`）** 兼容，任何依赖升级均须通过本清单第六节规定的五项强制核查。

---

## 一、核心业务与网络/播放依赖清单（需求必核 10 项全量覆盖）

| 依赖模块 | 当前版本 / Maven 坐标 | 状态 | 用途说明 | Android 5–9 & ARMv7 兼容性说明 |
| :--- | :--- | :---: | :--- | :--- |
| **NewPipeExtractor** | `com.github.SkyTubeTeam:NewPipeExtractor:skytube-2026-10-24` | **保留（核心）** | YouTube 视频搜索、分页、详情与音视频流地址解析 | 配合 `coreLibraryDesugaring` 兼容 API 21+；传递引入 `jsoup:1.23.2`、`protobuf-javalite:4.36.2`、`rhino:1.7.15`；纯 Java/DEX，**0 `.so`**；仅通过 `VideoSourceManager` 适配层对外暴露 |
| **ExoPlayer** | `com.github.google.ExoPlayer:exoplayer-core:r2.9.6`<br>`com.github.google.ExoPlayer:exoplayer-ui:r2.9.6` | **保留（核心）** | 单实例视频播放、音视频合流（`MergingMediaSource`）、`PlayerView` 渲染与 VGA↔HDMI 表面切换 | r2.9.6 对 Android 5–9 及老旧 ARMv7 芯片（海思/全志/瑞芯微）硬解稳定；纯 DEX，**0 `.so`**；**严禁盲目升至 Media3** |
| **Glide** | `com.github.bumptech.glide:glide:4.15.0`<br>`annotationProcessor: compiler:4.15.0` | **保留（核心）** | 视频缩略图异步加载与磁盘/内存缓存 | 在 `SkyTubeGlideModule.java` 中已配置 `RGB_565` + 禁用 Hardware Bitmap + 16–24MB 内存上限，适配 1–2GB 低内存盒子；**0 `.so`** |
| **OkHttp** | `com.github.SkyTubeTeam.components:okhttp-client:0.0.10`（传递引入 OkHttp） | **保留（核心）** | NewPipeExtractor 底层 HTTP/HTTPS 网络请求客户端 | 兼容 Android 5+ TLS 连接；升级时须特别验证 RK3288 Android 5 握手与证书链 |
| **Google YouTube API Client** | `google-api-services-youtube` / `YouTubeAndroidPlayerApi.jar` | **已分析并移除** | 原版 SkyTube 用于旧版 YouTube Data API v3 与官方内嵌播放器（extra 风味） | KTV 版全程通过 NewPipeExtractor 完成合规搜索与解析，无需 Google Play Services / 官方播放器依赖；移除后大幅减小 APK 体积并避免低端机顶盒缺 GMS 崩溃 |
| **Gson** | `com.google.code.gson:gson:2.10.1` | **保留** | SkyTube 组件 / 网络数据 JSON 序列化支持 | 纯 Java，兼容 Android 5+，**0 `.so`** |
| **NanoJSON** | `com.github.TeamNewPipe:nanojson:e9d656ddb49a412a5a0a5d5ef20ca7ef09549996` | **保留（核心）** | NewPipeExtractor 内部轻量级 JSON 解析引擎 | NewPipeExtractor 强依赖，须随上游 NewPipeExtractor 版本同步核对，**0 `.so`** |
| **Jsoup** | `org.jsoup:jsoup:1.22.1`（由 NewPipeExtractor 传递解析至 `1.23.2`） | **保留** | `NewPipeUtils` 与 NewPipeExtractor HTML 解析与清理 | 纯 Java，兼容 Android 5+，**0 `.so`** |
| **RxJava** | `io.reactivex.rxjava3:rxjava:3.0.13` | **保留（核心）** | 异步搜索、分页与流解析线程调度（`Schedulers.io()`） | **锁定 3.0.13**（最后明确支持 Android 5 / API 21 的 RxJava 3 分支，升级 3.1.x+ 需重点核查 API 21 兼容性） |
| **RxAndroid** | `com.github.SkyTubeTeam:RxAndroid:3.0.1.SkyTubeTeam` | **保留（核心）** | 将后台网络结果安全切回 Android 主线程（`AndroidSchedulers.mainThread()`） | 兼容 API 21+，与 RxJava 3.0.13 配套 |

---

## 二、基础设施、AndroidX、构建与测试依赖清单

| 分类 | Maven 坐标与版本 | 用途说明 |
| :--- | :--- | :--- |
| 构建插件 | `com.android.tools.build:gradle:8.13.2` | Android Gradle Plugin（当前环境已验证） |
| Kotlin 工具链 | `org.jetbrains.kotlin:kotlin-gradle-plugin:2.1.10`<br>`org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.1.10` | Kotlin 编译与标准库（`jvmTarget = 17`） |
| Java 8+ 脱糖 | `com.android.tools:desugar_jdk_libs:2.0.2` | 为 Android 5–7 提供 `java.time.Instant` 等 Java 8+ API |
| SkyTube 公共组件 | `com.github.SkyTubeTeam.components:android-utils:0.0.10` | 上游 SkyTube 配套轻量工具库 |
| AndroidX 基础 UI | `androidx.appcompat:appcompat:1.6.1`<br>`androidx.core:core:1.9.0`<br>`androidx.cardview:cardview:1.0.0`<br>`androidx.constraintlayout:constraintlayout:2.1.1`<br>`androidx.recyclerview:recyclerview:1.2.1`<br>`androidx.media:media:1.7.0`<br>`androidx.multidex:multidex:2.0.1`<br>`com.google.android.material:material:1.12.0` | 兼容 API 21–28 的横屏点歌 UI、Media 兼容及 Android 5 MultiDex |
| Debug 诊断 | `debugImplementation com.squareup.leakcanary:leakcanary-android:2.10` | 仅 Debug 包生效的内存泄漏检测（Release 包自动排除） |
| 单元测试 | `org.junit:junit-bom:5.14.1`（`junit-jupiter-api` / `params` / `engine`）<br>`org.junit.platform:junit-platform-launcher` | 通过 Gradle 原生 `useJUnitPlatform()` 运行（已移除引发 Kotlin 2.1.10 冲突的 `android-junit5` 插件） |

---

## 三、经依赖关联分析后已安全移除的原版 SkyTube 依赖

以下模块在第二阶段均经全库引用分析确认与 KTV 点歌播放无关，已从 `app/build.gradle` 中移除（Debug APK 从 22.01 MB 降至 14.86 MB，Release APK 仅 **4.63 MB**）：
- `YouTubeAndroidPlayerApi.jar`（原 `extra` 风味闭源播放器）
- Google Play Services Cast / Chromecast 相关库（机顶盒直接走本地 VGA+HDMI 输出）
- Google YouTube Data API Client（已由 NewPipeExtractor 完整替代）
- `androidx.preference`（已移除原版复杂设置页，改用原生轻量 `SharedPreferences`）
- `SponsorBlock`、下载管理、书签/订阅/评论/观看历史 SQLite 数据库相关辅助依赖
- `de.mannodermaus.android-junit5` 插件（与 Kotlin 2.1.10 存在 `kotlin-stdlib` 版本冲突，已切换至 Gradle 原生 JUnit Platform）

---

## 四、APK 原生库（`.so`）与 ABI 审计结论

经脚本逐项扫描打包产物：
- `app/build/outputs/apk/debug/app-debug.apk`：**14.86 MB，0 个 `.so` 文件**
- `app/build/outputs/apk/release/app-release-unsigned.apk`：**4.63 MB，0 个 `.so` 文件**

**结论**：当前依赖集完全为纯 DEX 字节码，不存在 `arm64-v8a`-only 导致 ARMv7（`armeabi-v7a`）机顶盒闪退的风险。未来引入任何新依赖若携带 `.so` 文件，必须强制校验是否包含 `armeabi-v7a` 目录！

---

## 五、强制依赖升级五项准入检查表

**任何依赖版本升级（包括 NewPipeExtractor / ExoPlayer / OkHttp / Glide / RxJava / AndroidX）在合入主干前，必须全部勾选通过**：

1. **Android 5 至 Android 9 兼容性检查**：
   - 核查新版本库 `minSdkVersion <= 21`（或 `<= 19`）；
   - 核查未调用 API 23+/26+/29+ 无保护系统方法；
   - 在 RK3288（Android 5）与 S905D3（Android 9）分别启动验证无 `NoSuchMethodError` / `VerifyError`。
2. **ARMv7 ABI 兼容性检查**：
   - 扫描新生成的 APK 内所有 `lib/**/*.so`，若出现 `.so` 文件必须包含完整的 `lib/armeabi-v7a/`，绝不允许仅含 `arm64-v8a`。
3. **原有视频播放功能回归**：
   - 核查 H.264（`MPEG_4`）优先选流、音视频合流（`MergingMediaSource`）、硬解帧率、音频焦点、以及 VGA↔HDMI `attachPlayerView()` 切换均无退化。
4. **网络请求功能回归**：
   - 核查 YouTube 搜索、翻页、缩略图加载、流提取在 Android 5（TLS 1.2）与 Android 7/9 上均正常，弱网报错可优雅提示并自动跳歌。
5. **Kotlin 与 Java 互操作性检查**：
   - 确认 `gradle :app:testDebugUnitTest`、`gradle :app:assembleDebug`、`gradle :app:assembleRelease`（含 R8 压缩）全部通过；
   - 核查 `SkyTubeGlideModule.java` 注解处理及 Kotlin 空安全边界无编译警告或运行时 `NullPointerException`。
