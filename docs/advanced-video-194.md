# 移动端 1.4.2（构建 194） 视频滤镜与 FFmpeg 核验

**本轮改动**给用户手动开启的 Anime4K 增加了纹理预算和高温保护。现有 Android 包缺少运动补偿和去隔行滤镜，暂缓提供 FFmpeg 插帧及去隔行开关。桌面程序只用于离线验证，没有打包进应用。

## Android 原生库

检查了 `arm64-v8a` 和 `armeabi-v7a`，两种 ABI 的三个注册表逐项相同。

| 播放路径 | 依赖与版本 | 注册内容 |
| --- | --- | --- |
| MPV | `dev.jdtech.mpv:libmpv:1.1.0`，mpv v0.42.0，FFmpeg n9.0.2，libavcodec 63.1.102 | 275 个视频、223 个音频、22 个字幕编解码器条目 |
| MPV 的 libavfilter | ARM64 138,296 字节，ARM32 119,076 字节 | 仅有 `abuffer`、`buffer`、`abuffersink`、`buffersink` |
| Media3 1.11.1 | `org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1`，libffmpegJNI 含 Lavc60.3.100 | 11 个音频解码器，没有视频滤镜接口 |

MPV 所带 FFmpeg 配置包含 `--enable-jni --enable-mediacodec --enable-libdav1d --enable-libxml2 --enable-mbedtls --enable-shared --enable-gpl --enable-version3 --disable-vulkan --disable-programs --disable-muxers --disable-encoders --disable-devices --disable-filters`。四个缓冲端点不能进行图像处理。向该版本 MPV 发送 `lavfi` 参数无法调用 `minterpolate`、`yadif`、`bwdif`、`scale`、`colorspace` 或 `tonemap`。

### 音频解码器对照

| 音频 | MPV 的 libavcodec | Media3 的 libffmpegJNI |
| --- | --- | --- |
| AAC | aac、aac_fixed、aac_latm、aac_mediacodec | aac |
| AC-3 | ac3、ac3_fixed | ac3 |
| E-AC-3 | eac3 | eac3 |
| DTS | dca | dca |
| TrueHD、MLP | truehd、mlp | truehd、mlp |
| FLAC | flac | flac |
| Opus | opus | 未注册 |
| MPEG-H、AVS3 音频 | 未注册 | 未注册 |

Media3 的 11 个条目还包括 alac、mp3、pcm_alaw、pcm_mulaw。MPV 视频表也没有 AVS3 解码器。Media3 保留系统 MediaCodec 音频渲染器，设备实际支持情况还取决于系统、封装、音轨选择和输出设备。注册表不能证明 DTS:X、Atmos、HDMI 透传或特定声道配置能正常工作。

### 复核方法

从仓库根目录运行下列命令。可传入多个 APK，脚本仅读取原生库。

```sh
python scripts/check_ffmpeg_registry.py app/build/outputs/apk/debug/AVBox_debug.apk
```

脚本用 SHA-256 前缀识别本次核验的库版本。更新依赖后，用 NDK 的 `llvm-objdump -d --disassemble-symbols=av_codec_iterate` 检查两个解码库，使用 `av_filter_iterate` 检查滤镜库。从迭代上限和数组寻址指令取得条目数与表地址，再复核脚本中的版本和常量。ARM64 的滤镜迭代器位于 `0xa988`，比较上限为 4，表位于 `0x235b8`。脚本解析 ELF 重定位，将每项的名称和媒体类型从结构体中读出，避免把日志字符串或容器格式名计为解码器。

## 滤镜运行策略

- **普通播放**保留 Media3 原有颜色处理与缩放。没有新增 YUV 与 RGB 往返拷贝。画面风格、Anime4K 和去模糊默认关闭。HDR 输出沿用 `ReplayableCacheVideoRenderer` 和 `HdrOutput`。在 Android 12 及以上的非电视设备上，自动模式只在已确认单屏缺少相应 PQ 或 HLG 能力时请求平台映射到 SDR。跳过安全解码、Dolby Vision 和已有转换请求。平台是否执行需要实机检查。
- **手动开启 Anime4K** 时，`Anime4kBudget` 按 `GL_MAX_TEXTURE_SIZE` 和分配计划检查每级尺寸。RGBA8 中间纹理按首次创建计费，并计入三张输出纹理。低内存设备或应用内存等级不超过 128 MB 时上限为 32 MiB，其他设备按内存等级不超过 256 MB 和大于 256 MB 分别采用 64、128 MiB。这是针对单个效果的估算，未测量驱动可用显存。两次放大超限时先尝试一次，仍超限则跳过处理。
- **温度与资源**方面，Android 10 及以上至多每 3 秒读取一次系统热状态。达到严重级别即释放效果专用程序和中间纹理，本次效果实例内改用原图拷贝，保留原有输出尺寸和帧时间戳。此处不会立即回收 Media3 管理的输出池。关闭去模糊时不读取对应着色器。固定尺寸参数只在配置阶段设置，绘制阶段复用数组，并在分配帧缓冲时检查完整性。
- **验证范围**包括 `Anime4kBudgetTest` 的 3 项 JVM 测试，覆盖纹理复用、输出池、越界、整数溢出和放大降级。当前没有连接 Android 真机，尚未实测温控触发、厂商驱动和 HDR 显示效果。

## 运动补偿离线实验

使用 Windows x64 的 FFmpeg 9.0.2 和 i5-13600KF，限制滤镜线程数为 1。脚本仅需要 Python 标准库和带 `minterpolate`、`testsrc2` 的桌面 FFmpeg。

```sh
python scripts/check_motion_interpolation.py --ffmpeg ffmpeg --benchmark
```

生成 1 秒 320×180 YUV420P 画面，让 64×64 纹理块每帧水平移动 8 像素。中间帧的预期位移为 4 像素。排除首尾边界后，逐像素比较奇数输出帧与预期位置的亮度均方误差，数值越低越好。运动补偿采用 `mi_mode=mci:mc_mode=obmc:me_mode=bilat:me=epzs:mb_size=16:search_param=16:scd=fdiff`。

| 输入 → 目标 fps | 输出帧数 | 比较帧数 | 运动补偿 | 重复帧 | 简单混合 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 24 → 48 | 45 | 20 | 5.096 | 364.273 | 211.933 |
| 30 → 60 | 57 | 26 | 3.920 | 364.273 | 211.933 |

这个测试确认了合成平移样本中的真实运动补偿。短流比对应的目标帧数少 3 帧，测试中没有音轨，不能据此推算音画延迟。复杂遮挡、快速切镜和字幕边缘的伪影仍需另测。

下表为两轮 `testsrc2` 测量。每轮处理 1 秒输入，三次取耗时中位数。耗时包含启动和生成测试图，未计入屏幕显示及音频处理。

| 输入 | 目标 fps | 首轮耗时 | 复测耗时 | 处理速度范围 |
| --- | ---: | ---: | ---: | ---: |
| 640×360 24 fps | 48 | 0.524 s | 1.051 s | 0.95–1.91 倍实时 |
| 640×360 30 fps | 60 | 0.656 s | 0.747 s | 1.34–1.52 倍实时 |
| 1280×720 24 fps | 48 | 2.057 s | 2.126 s | 0.47–0.49 倍实时 |
| 1280×720 30 fps | 60 | 2.605 s | 2.654 s | 0.38 倍实时 |

桌面 720p 两轮均低于实时，无法证明手机能稳定插帧。现有 Anime4K 的绘制回调仅按输入帧时间戳输出单帧，单改片段着色器也无法调度额外输出帧。本版没有插帧设置或改变播放倍速的替代逻辑。

后续若引入支持运动补偿的合规原生构建，需要先验证多帧缓存和独立时间戳调度。按输入帧时间戳识别稳定帧率，结合屏幕刷新率与实测吞吐选择分辨率和 48 或 60 fps。应在变速、持续掉帧、过热、音画偏移过大或内存不足时退出，跳转和切源时清空历史帧。只有通过真机长时间播放、场景切换、音画同步和能耗测试后才考虑开放选项，默认关闭。
