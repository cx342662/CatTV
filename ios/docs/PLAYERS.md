# CatTV iOS 播放内核

## 全屏播放与操作

在「我的 → 偏好设置 → 播放与手势」或全屏的「播放参数 → 播放与手势」调整。下表适用于 CatTV 播放器，平台网页保留各自操作。

| 操作 | 结果 |
| --- | --- |
| 单击、双击 | 显示或隐藏控件、暂停或继续。可开启双击左右两侧快退或快进 10 秒 |
| 长按画面 | 临时加速，松手恢复。临时倍速不会低于当前速度 |
| 横滑 | 预览目标时间和移动秒数，松手跳转 |
| 左右两侧竖滑 | 调亮度和播放器音量，可交换左右。可记住每部影片的亮度，退出全屏恢复原亮度 |
| 中间竖滑 | 有相邻集时上滑下一集，下滑上一集，短距离松开会取消 |
| 画面上方中央下拉 | AVPlayer 在画中画可用时提示松手进入小窗，也可点右侧小窗按钮。AirPlay 入口需要当前媒体允许外放 |
| 选集 | 正序或倒序仅改变显示顺序。切换线路后，支持同集时可点「切换线路并续播」。通过「其他站点续播同一集」按当前配置查找 |
| 进度条 | 隐藏控件时可保留细进度条。AVPlayer 另显示当前连续缓冲区间 |
| 片头、片尾 | 可把当前进度设为片头长度，或按剩余时长设置片尾。每项最长 600 秒 |
| 退出与关闭 | 返回箭头退出全屏，关闭按钮停止播放并取消正在进行的解析和换站 |

## 播放失败和连续播放

媒体打开失败时尝试其他内核。地址解析失败时直接检查其他线路。符合条件的点播可在当前配置中按片名、可用年份及选集查找其他站点。三项开关各自独立。自动切换最多尝试 12 次，新的一集恢复用户选择的内核。直播、本地文件不跨站查找。平台授权与网页仍由平台处理。

换线或换站只匹配唯一同集，排除预告、片花、无效地址和网盘分享。不同片源的剪辑和时长可能不同，换站后应确认播放位置。可关闭自动连播。默认关闭提前准备，开启后 AVPlayer 可提前 30、60 或 120 秒读取普通直连下一集的媒体信息。只用于没有自定义请求头或额外解析步骤的受支持视频地址，不缓存整集。

## 网盘

能识别详情和播放接口返回的夸克、115 和阿里分享。打开官方页面后仍须按网盘要求登录或选文件。在同一分享目录识别到唯一可见的常规网页视频时，会提供暂停、拖动、十秒快进快退与倍速按钮。播放器被网盘隔离、隐藏、限制控制或跳转到应用时使用网页和网盘自己的操作。关闭页面会停止网页播放。未接通的安卓插件不会因更新播放控件而获得片单。

## 选择和切换

进入「我的 → 偏好设置 → 播放内核」，也可在全屏「播放参数」中选择。应用记住上次选择。切换时重新打开同一个媒体地址。点播有可用时长且支持定位时，会尝试恢复进度。直播从当前直播位置开始。平台网页仍使用平台自己的播放器。更换内核无法获得仅存在于第三方安卓插件内的片源或访问权限。

- AVPlayer 由 iOS 提供。系统画中画、AirPlay 视频、手动切换内嵌音轨和向前缓冲设置使用此内核。
- IJK 使用 IJKFFMoviePlayerController，开启 VideoToolbox 选项。通过 IJKSDLGLViewProtocol 接收视频帧，由 Core Image 在独立队列完成色彩转换，主线程显示画面。硬解帧保留原始像素缓冲区，软件解码的 I420 帧转换为 NV12。
- VLC 使用 MobileVLCKit。
- mpv 使用 libmpv，优先尝试 VideoToolbox 复制模式。使用软件渲染输出，限制输出画面长边 1920、短边 1080。高分辨率或高帧率可能增加耗电或掉帧。

新版控制层提供播放、暂停、切集、定位、倍速、退出与进度保存。不同内核对直播、倍速、定位和容器的支持因流而异。外部字幕、弹幕由应用绘制。多内核锁屏、音频中断、长期运行、投屏、硬解与耗电仍需真机验证。

## 本地构建

在仓库根目录运行 `bash ios/scripts/prepare-engines.sh`，再按 iOS 构建说明准备图标、测试资源与 XcodeGen 工程。脚本只下载下列上游公开发行件，逐个核对 SHA-256，将动态框架及许可放入 ios/build，支持替换兼容的本地框架后重新生成工程。测试签名需要逐一签署嵌入的动态框架，再签署应用本体。构建脚本不保存证书或私钥。

## 第三方组件及来源

独立的在线测试从 [W3C 视频示例](https://www.w3.org/2010/05/video/mediaevents.html)读取 [Big Buck Bunny](https://peach.blender.org/about/) 的地址，并从 [Apple HLS 示例](https://developer.apple.com/streaming/examples/) 读取 Bip Bop 测试流。Big Buck Bunny © 2008 Blender Foundation / www.bigbuckbunny.org，CC BY 3.0。测试配置只进入模拟器测试目标。外部测试结果单独保存至 CatTV-iOS-online，第三方服务可用性不作为本地测试通过的依据。

CatTV 的源码和本地修改按仓库的 GPL 第 3 版提供。各第三方组件保留其原许可证、版权及替换和调试权利。应用未分发参考 IPA 的文件或内容。

- [IJKMediaFramework](https://github.com/debugly/ijkplayer/releases/tag/k0.8.9-beta-260910182439) 基于 [Bilibili ijkplayer](https://github.com/bilibili/ijkplayer)。版本 k0.8.9-beta-260910182439，包内附 LGPL 第 3 版。使用[对应源码和构建脚本](https://github.com/debugly/ijkplayer/tree/k0.8.9-beta-260910182439)。
- [MobileVLCKit 3.7.5](https://download.videolan.org/cocoapods/prod/MobileVLCKit-3.7.5-a213fd11-6de05adc.tar.xz) 由 VideoLAN 提供，附 LGPL 2.1。[VLCKit 源码](https://code.videolan.org/videolan/VLCKit) 与 [libVLC](https://code.videolan.org/videolan/vlc) 的构建标识分别为 a213fd11 与 6de05adc。
- [libmpv-darwin-build v0.7.3](https://github.com/media-kit/libmpv-darwin-build/releases/tag/v0.7.3) 使用 iOS universal video-full。上游提供[构建配方及源码版本](https://github.com/media-kit/libmpv-darwin-build/tree/v0.7.3)，包含 [mpv](https://github.com/mpv-player/mpv)、[FFmpeg](https://ffmpeg.org/)、libass、FreeType、FriBidi、HarfBuzz、dav1d、Mbed TLS、libpng、uchardet 和 libxml2。各库按对应构建的许可提供。
- 依赖版本与校验值记录在 [prepare-engines.sh](../scripts/prepare-engines.sh)。重新构建或分发前应核对依赖源码、构建参数、所有第三方声明和提供对应源码的要求。当前为未签名开发测试版。
