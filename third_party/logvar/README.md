# LogVar 1.23.0

Android 包中的 app/src/main/assets/logvar.zip 含可直接阅读的 AGPL-3.0 上游源文件、LICENSE、依赖与 CatTV 的 start.cjs。上游 danmu_api 来自 https://github.com/huangxd-/danmu_api/tree/81c7bb17c7fb27c6f58a8236e7b0a8bd771fc719 。两个 dan-any 包均使用 3.6.7，另有 @bufbuild/protobuf 2.17.0 和 undici 7.30.5。以上运行依赖来自 npm，校验值见包内 NOTICE.txt。其余依赖取自 https://github.com/lilixu3/danmu-api-android/tree/7d7f3136f643acdce878dfdb4c42b1c553a72674 的 app/src/main/assets/nodejs-project/node_modules 目录。未采用 Arcane 的运行包更新程序。

使用 Node 24，在空目录展开 logvar.zip 后，以该目录为工作目录运行 node 加上 smoke.cjs 的绝对路径。测试会访问公开弹幕服务查询《三体》第 1 集，验证管理路径和未授权请求被拒绝，并读取实际弹幕。上游返回条数随时间变化。

Android 端通过 :logvar 进程运行，监听 127.0.0.1 随机端口，只允许文件名匹配、剧集搜索、番剧详情、弹幕读取。应用内开关位于播放器弹幕设置。自定义来源优先，内置接口先用本地聚合，自动匹配未命中或超时再尝试远端。最后一次请求十分钟后释放进程。服务重启后按原查询和唯一同名结果恢复，无法确认时提示重新搜索。自动匹配会将符合条件的媒体文件名交给聚合服务，可能用于联网查询，不包含路径及查询参数。只有聚合服务在本机，查询和下载需要联网。

构建全量 ARM64 版本使用 -PCATTV_FULL=true，精简构建需要安装 CatTV Node 运行组件。

## Android 模块构建

在 Android 的 ARM64 转译环境中，Node 可能无法正确解析多层 package.json 的 exports。这里使用 esbuild 0.25.10 预解析导入并按需拆分 ESM 模块。CatTV 的 start.cjs 加载 danmu_api/worker.mjs，保留原版 danmu_api 源码及第三方声明。入口本身仅监听本机回环地址并检查会话。

1. 以仓库中上一个 1.21.3 压缩包的依赖目录为基础，替换为上文固定的四个 npm 包。校验 NOTICE.txt 里的 tarball 摘要。将对应提交的 danmu_api 源码和 package.json 放入输入目录。测试目录只用于开发。
2. 在构建脚本旁安装 esbuild 0.25.10，以 Node 24 运行 node build-android.cjs 输入目录 空输出目录。每次使用全新的输出目录，避免残留旧分块。
3. 将所有输出的 mjs 放在 danmu_api 下，将 @ani-uni/dan-any 的 moonbit-dist 放在压缩包根目录。保留上游包描述为 danmu-source-package.json。根目录 package.json 仅声明模块类型为 module。保留 NOTICE.txt、LICENSE、notices、原始源码及 CatTV 启动脚本。
4. 重新打包后同步更新 LogVarService 的版本或目录修订号，检查文件数不超过 2000、总解压大小不超过 32,000,000 字节。运行 LogVarPackageTest 和 smoke.cjs，再在 Android 上核验本地服务。
