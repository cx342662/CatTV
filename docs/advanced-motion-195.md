# CatTV 1.4.2（构建 195）实验性运动补帧

## 测试入口

1. 使用 ARM64 Motion 测试包，选择 MPV 内核。解码方式使用「兼容硬解码」或「软件解码」。直连硬解模式不开放补帧。
2. 在「设置 → 播放器 → 高级播放」展开「画面、音频与组件」，点「MPV 运动补帧性能检测」。限 Android 10 及以上、64 位进程、至少 4 个可用处理器、非低内存设备且应用内存等级至少 192 MB。
3. 检测清空上次选择，在后台使用本机 FFmpeg 实际处理合成帧。屏幕刷新率、温度、省电状态、耗时、输出时间戳与中间帧内容符合条件时才提供对应的 48 或 60 FPS 选项。默认关闭。自动模式优先为 24 帧选择 48，其次考虑 60。25 和 30 帧自动匹配 60。
4. 以一倍速重新打开 24 或 30 帧的短片。对比关闭与开启时的快速平移、遮挡边界、字幕和场景切换。再试拖动、暂停恢复、切换倍速、切集和切后台。达到条件仅代表允许尝试，需观察真机实际输出帧率。
5. 如设备发热、画质降低或边缘出现重影，请关闭补帧并重新播放。高分辨率电影和 HDR 影片保持原路径。

## 工作范围

播放器读取容器帧率和解码格式，限可定位、有时长、最高 1920×1080 的 8 位 SDR 点播，输入格式只接受 YUV420P 和 NV12，容许 23.976 和 29.97 等邻近帧率。检测时用 640×360 和 960×540 两档测量。每档向原生库输入 14 帧平移纹理，要求至少 21 帧连续输出，至少 5 个半帧位置的中心像素区别于两端原帧，每秒输出对应处理耗时不超过 680 毫秒。短测试无法预测持续性能。

通过后，应用按比例缩小到通过检测的分辨率上限，不放大。经 [mpv 视频滤镜接口](https://mpv.io/manual/stable/#video-filters) 添加带独立标签的滤镜链。使用 [FFmpeg minterpolate 的运动补偿模式](https://ffmpeg.org/ffmpeg-filters.html#minterpolate)，由滤镜生成中间帧和时间戳，保留原播放速度。场景切换时允许滤镜避开跨镜头运动估计。

~~~text
@catmotion:lavfi=[format=pix_fmts=yuv420p,minterpolate=fps=48:mi_mode=mci:mc_mode=obmc:me_mode=bilat:me=epzs:mb_size=16:search_param=16:scd=fdiff]
~~~

需要缩小时先加入 scale。正常播放每秒检查一次，温度到中等、开启省电、刷新率不足、变速或格式不兼容时退出。连续两个有效窗口出现每秒丢帧至少 4、音画偏差至少 130 毫秒、时钟走慢或估计帧率低于目标的 78% 时移除本应用的滤镜。连续五次无法确认帧率或时钟也退出。不会主动改变别的滤镜或切换到直连硬解。处理过程可能增加延迟、降低清晰度，或在快速运动中产生伪影。

## 原生库和复现

以 Maven 的 `dev.jdtech.mpv:libmpv:1.1.0` 为基础，保留 mpv 0.42.0 与其 FFmpeg 9.0.2 其他库。从 [FFmpeg 9.0.2 源码](https://ffmpeg.org/releases/ffmpeg-9.0.2.tar.xz) 单独构建 ARM64 的 libavfilter 与本机检测桥。构建脚本固定输入文件摘要，生成所需配置头、对象清单和滤镜表，使用 NDK 27.2.12479018 的 Clang，目标 aarch64-linux-android24，C17、-O3、-fPIC、pthread、GPLv3、16 KiB 链接对齐。保留 LIBAVFILTER_12 版本和原导出符号。代码使用可移植 C，未对所有机型做汇编优化。

在 Windows 工程根目录运行，路径参数按本地环境填写。使用已核验的 AAR 和 FFmpeg 源码，工作目录单独指定。

~~~powershell
python scripts/build_motion.py --aar $mpvAar --source $ffmpegArchive --ndk $ndk --work $out
./gradlew.bat :app:assembleDebug :app:testDebugUnitTest "-PCATTV_PLAY_ABI=arm64-v8a" "-PCATTV_FULL=true" "-PCATTV_MOTION_AAR=$out/mpv-motion.aar"
python scripts/check_ffmpeg_registry.py $apk
python scripts/check_motion_interpolation.py --ffmpeg $ffmpeg --benchmark
~~~

主工程仅接受 SHA-256 为 `2517f84df6c30faf43ff34ef51277a0500210c9411748d8a28b9beb52259349a` 的实验 AAR。无此参数时沿用原 Maven 依赖。此检查约束构建输入，运行时随签名 APK 安装，无单独下载或动态替换这些库的入口。公开分发前仍需复核整个应用和第三方依赖的许可证及对应源码交付。

## 验证结果

- Motion APK 的 libavfilter 表含原有四个缓冲端点以及 minterpolate、scale、colorspace、format、tonemap、yadif、bwdif。补帧使用其中的 minterpolate、format 和按需 scale。其余新增滤镜未开放独立画质开关。Media3 去隔行使用独立的 [OpenGL ES 实验实现](advanced-filters-195.md)。
- 检查打包后两个新增或重建的动态库的 ELF 对齐、JNI 导出、相关导入符号和 DEX 中的调用信息。四个构建各通过 5 项 MotionPlanTest。Android 的 JNI 实测、MPV 滤镜实际挂接和屏幕输出仍待设备验证。
- Windows FFmpeg 9.0.2 单滤镜线程，四组平移纹理均输出 25 帧，其中 11 个半帧采样点区别于相邻原帧。移动方块 24→48 与 30→60 的亮度均方误差分别为 5.096、3.920，复制帧对照为 364.273，线性混合对照为 211.933。结果仅适用于合成样本。
- 一秒 testsrc2 素材三次运行的中位速度，640×360 为 1.89 倍和 1.54 倍实时速度，1280×720 为 0.48 倍和 0.38 倍。桌面程序仅用于独立对照，未在 Windows 上执行 Android 库。
