# CatTV 手机端 1.4.2（构建 195）音频检查

## 解码路径

Exo 使用 Media3 1.11.1 和 Jellyfin 的 FFmpeg 扩展 1.9.0+1。通过本地 AAR 的 `javap` 检查，Media3 的反射入口与扩展提供的 `FfmpegAudioRenderer(Handler, AudioRendererEventListener, AudioSink)` 构造函数一致。应用保留了该构造函数，`EngineRenderersFactory` 调用父类创建音频渲染器。默认启用扩展，偏好软解时将扩展排在前面。

用 `scripts/check_ffmpeg_registry.py` 复核构建 195 的三个 ARM64 测试包与 ARMv7 测试包，`libffmpegJNI.so` 注册了 AAC、AC-3、E-AC-3、ALAC、DCA、FLAC、MLP、MP3、TrueHD、A-law、μ-law 共 11 个解码器。这一清单描述 Exo 扩展，MPV 自带的 libavcodec 有独立的能力范围。库内存在解码器仍需 MIME 映射、轨道支持和可用输出设备才能选用。

Media3 能在选轨时为系统无法处理的受支持格式选择 FFmpeg。另有 `setEnableDecoderFallback(true)` 处理 MediaCodec 候选初始化失败。播放过程中发生的任意错误并不保证自动切换到 FFmpeg。

## 输出与换轨

- Exo 默认自动输出。程序让 Media3 依据系统报告的设备能力选格式，保留声道约束，新增在渲染器报告能力变化时重新选轨。HDMI 插拔是否触发回调取决于 Android 设备。
- 仅 PCM 在创建 Exo 时生效。它禁用隧道播放，让音频接收端拒绝压缩直通及硬件卸载，仍可用系统解码器或 FFmpeg 解码。PCM 不保证固定声道数或采样率。该开关不控制 MPV。
- 音轨切换用按媒体类型唯一的覆盖项，避免 MediaCodec 和 FFmpeg 分属两个渲染器时旧选择残留。重置时也清理音频覆盖项。视频和字幕维持原选择方式。
- Exo 诊断区区分原始轨道和 Android AudioTrack 的实际输入。FFmpeg 解码器事件优先于旧的 MediaCodec 探测结果。音频格式标记按 MIME 显示 EAC3 JOC，仅有声道数量时显示 6ch 或 8ch，避免推测 Atmos 或具体音箱布局。
- MPV 没有指定固定 ao。现有 ARM64 库含 `current-ao`、`audio-out-params` 与 `hr-channels` 属性名。诊断区读取运行时驱动、输出采样格式、声道和采样率，缺失时省略。驱动名称和 AudioTrack 输入均无法证明功放最终收到的信号或实际点亮的标识。

## 验证边界

已检查上述本地 AAR、ARM64 及 ARMv7 包，相关文件通过 `git diff --check`。本次新增单测覆盖跨音轨组切换和重置、MPV 属性缺失及输出格式、JOC 与声道数标记。四种构建的 `PlaybackOutputTest` 各 5 项，`MediaBadgeFormatTest` 各 4 项，均通过。

尚未使用实体 HDMI 功放验证热插拔、直通和声道布局，也未在真机确认 MPV 选用的驱动。实机回归应分别在自动与仅 PCM 下切换 AAC、AC-3、DTS，记录解码器、输出格式与声音连续性，再断开 HDMI 检查扬声器接管。MPV 需单独查看播放时报告的驱动。
