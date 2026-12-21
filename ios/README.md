# CatTV iOS 移植开发版

本分支仍在移植和验收，不能作为与 Android 全功能等价的正式版发布。Android/TV 源码、签名及原有更新流程保持独立。

## 已写入的实际功能

- SwiftUI 首页、记录、追剧、我的；复用 Android 导航矢量路径和猫咪图案。
- HTTP(S) 配置导入、手动 JSON 编辑、多配置切换/删除、站点切换与选择持久化；保留原始 JSON。
- XML type=0、JSON type=1、扩展 API type=4 的分类/搜索/详情接线；筛选、分页、请求头、扩展 GET/POST。
- 线路、选集、历史、追剧、续播位置、上下集、自动下一集和定时停止。
- 直播内联频道、M3U/TXT 列表、分组搜索、频道/线路切换；XMLTV/JSON 节目单与用户自定义地址（验证状态见功能表）。
- AVPlayer 播放、系统全屏/PiP/AirPlay 接线；应用级会话、后台音频声明、锁屏命令及音频中断处理。
- 请求头媒体代理、HLS 主/子列表、分片、KEY/MAP 地址重写和 Range 流式转发。
- WKWebView 的 playUrl / type=4 parse/jx 网页媒体发现；保留媒体 cookie/Referer 后进入播放链路。
- 内置媒体徽章、徽章包导入/选择/删除与持久化，配置二维码生成/分享/扫描，网络缓存查看和清理。

“已写入”不等于已完成真实源、UI 或真机验收。受控测试配置通过普通导入入口加载，网页解析后的测试视频已在模拟器显示实际画面；测试媒体没有打包进 App。详细范围及未完成项见 [功能对照表](docs/FEATURE_MATRIX.md) 和 [审计与构建证据](docs/AUDIT.md)。

## Build 14 多内核播放

在「我的 → 偏好设置 → 播放内核」或全屏「播放参数」中切换 AVPlayer、IJK、VLC 与 mpv。默认使用 AVPlayer。第三方组件的版本、许可、构建步骤和限制见[播放器说明](docs/PLAYERS.md)。生成工程前在仓库根目录运行 `bash ios/scripts/prepare-engines.sh`。

## Build 11 接口识别与播放

通过“我的 → 配置中心”导入原来的地址。点首页左上角可筛选“无需助手”。豆瓣和仅含资料的模块片单会按标题查找当前配置中允许搜索的兼容点播入口，遇到年份不同或多个无法区分的结果会跳过。点选匹配项可查看对应来源的详情与选集。

| 内容 | 应用内处理 | 边界 |
| --- | --- | --- |
| 哔哩影视与普通视频 | 读取剧集或分 P。对平台允许公开访问的单段 MP4 校验时长和文件头，通过后交给 AVPlayer。平台拒绝、预览、受限或不兼容时使用[平台播放器](https://player.bilibili.com/) | 不保存临时视频地址，不提供会员、地区或版权授权。内嵌播放控件和播放进度由平台管理。 |
| 网页规则 | 支持 csp_XBPQ 的部分内联 JSON、同源分类和搜索、远程 JSON 规则、详情、线路与选集。支持以双与号分隔的固定标记 | 不支持任意脚本、动态加密、复杂替换、登录交互和跨站目录跳转。 |
| 采集与扩展接口 | 支持站点数组、部分可推断类型、相对地址、嵌套片单、按线路分组的选集，以及 T4 的嵌套响应和字符串请求头 | 不会从无服务地址和无规则的插件名推断出正片地址。 |

目录、播放器就绪、实际播放进度是三个独立的测试结果。模拟器内置服务器仅用于测试，不会打入设备包。

## 单机入口

首页左上角打开影视源选择器，选“无需助手”可筛出直连接口、平台目录和个人媒体入口。原始配置中未适配的条目仍保留在“全部站点”。表中能力按接口区分，不能用入口数量推算可播放正片数量。

| 入口 | 使用条件与限制 |
| --- | --- |
| 哔哩影视、斗鱼、虎牙 | 使用原生目录。哔哩影视支持应用内选集，两个直播平台打开官方直播间。 |
| 豆瓣、哔哩分类 | 豆瓣提供资料与预告，详情可搜索已配置的其他点播源。哔哩分类依赖平台响应。 |
| AList、WebDAV | 使用自己的服务。支持浏览、过滤、选取文件播放。带凭据的连接需要 HTTPS。 |
| Emby | 在两个 Emby 类型入口中使用自己的 HTTPS 服务器和账号。域名根路径默认补 /emby/，有反向代理时请填完整 API 根路径。支持用户视图、目录、剧集与原文件直放。断开会清除本地会话并尝试通知服务器退出。未接入服务器转码和远程播放进度同步。 |
| 本机播放、添加采集接口 | 选择有权访问的本地文件、媒体直链或兼容的 HTTP 采集接口。 |
| 模块片单 | 通过地址导入 JSON 数组或 items 列表。按标题在片单内搜索，支持海报、评分、年份和简介。只有显式 videoUrl 可以生成播放线路。普通页面链接和第三方自定义请求头不作为播放凭据使用。 |

目录适配依据 [AList 文件接口](https://alistgo.com/guide/api/fs.html)、[WebDAV](https://www.rfc-editor.org/rfc/rfc4918)、[Emby 登录](https://dev.emby.media/doc/restapi/User-Authentication.html)、[媒体库浏览](https://dev.emby.media/doc/restapi/Browsing-the-Library.html) 和 [视频传输](https://dev.emby.media/doc/restapi/Video-Streaming.html)。模块片单仅处理返回数据，不执行外部脚本。未分发第三方应用的二进制、资源或用户订阅。

## 主要缺口

JAR、QuickJS、Python 爬虫运行时及宿主桥未移植。root parses 已实现 type=0 网页和 type=1 JSON 解析、cat_ext 头、并发尝试及手动选择。type=2/3 聚合解析和特定站点规则尚未移植。安卓播放器控件位置、手势、方向策略和整体主题尚未完全对齐。直播回看、弹幕、字幕管理、视频预缓存、音乐和其他 Android 专属入口仍有缺项。

请求头代理默认仅监听 loopback，此模式不向 AirPlay 接收器提供代理地址。用户可主动开启局域网媒体代理，绑定局域网接口并使用临时不透明路由；关闭会停止当前局域网代理播放。此路径仅选用 Wi-Fi/有线 IPv4，网络权限和真实接收器尚未验证。直接媒体地址保留系统 AirPlay。没有真机时，不把后台、PiP、锁屏、相机、AirPlay 和重签安装标为验证通过。

## 构建与测试

macOS 安装 Xcode、命令行工具和 XcodeGen 后，从仓库根执行：

```sh
swift ios/scripts/prepare-app-icon.swift
swift ios/scripts/generate-test-video.swift
bash ios/scripts/prepare-engines.sh
cd ios
swift test
xcodegen generate
xcodebuild -project CatTV.xcodeproj -scheme CatTV -configuration Release -sdk iphoneos -destination 'generic/platform=iOS' -derivedDataPath build/device CODE_SIGNING_ALLOWED=NO build
```

独立工作流 `.github/workflows/ios-build.yml` 执行核心测试、模拟器编译、应用导航 UI 测试、无签名设备 Release 编译及 IPA 打包。每个提交以自己的 Actions 结果为准，不能沿用旧提交的成功状态。

## IPA 签名和安装

成功构建会上传 `CatTV-iOS-unsigned` artifact，包含 `CatTV-unsigned.ipa` 和对应 SHA256 文件。下载外层 ZIP 后解压取得 IPA。

1. 先验证 IPA 的 SHA256 与随附文件相符；外层 artifact ZIP 和内层 IPA 的摘要不同。
2. 这个 IPA 未签名，不能直接安装。通过用户选择的兼容工具，为 App 与任何嵌套代码重新签名，并加入与签名账号、bundle ID、设备和权限相匹配的有效描述文件。
3. 签名账号、有效期与设备限制由所选签名方式决定。此仓库不集成商业签名服务，也不需要提交私钥、证书密码或账号口令。
4. 真机重签安装尚未完成验证；Windows 操作路径见 [自行签名说明](docs/SIGNING_WINDOWS.md)，根据工具官方文档整理，未冒充本 IPA 实测。模拟器编译通过也不能证明 IPA 可安装。

## 数据与许可

不内置影视源、影视资源、私人配置或签名凭据。用户配置、历史和徽章包仅在运行后存入应用私有目录；网页解析使用非持久 WK 数据存储。清理网络缓存不会删除配置或历史。

新增代码与派生图标遵循根目录 AGPL-3.0。运行期目前只使用 Apple 系统框架，没有加入第三方播放器/爬虫二进制。构建工具 XcodeGen 使用 [MIT 许可](https://github.com/yonaskolb/XcodeGen/blob/master/LICENSE)，不打入 App。原 Android 的全部传递依赖及本地二进制许可审计仍未完成，不能标为已全面审查。

## 虎斑与网盘分享

CatTV 可读取虎斑网页的片单、分类、搜索和详情，识别其中的夸克、115 和阿里网盘分享。配置可通过站点 ext 指定主页。只有插件名的站点需要在“全部站点 → 虎斑 → 虎斑网页入口”中提供实际首页。验证站点标记和片单后，绑定仅对当前订阅生效，重新导入相同订阅会保留未变更站点的绑定。应用不执行安卓插件。

豆瓣详情可匹配带网盘分享的同名站点。点击“网盘线路”后，在网盘官方页面选择文件并按要求登录。页面关闭时停止媒体并丢弃临时会话。访问权限、可在线预览的文件及清晰度取决于网盘。也可选择已保存到“文件”的授权视频用 CatTV 播放。当前没有在原生选集栏列出网盘文件或直接串流网盘私有文件的能力。
