# Novels.db Android

Android 客户端连接 Novels.db 实例，通过「Today」「发现」「排行榜」「书架」「更多」浏览、下载和阅读。适用于 Android 8.0（API 26）及以上，支持 arm64-v8a、armeabi-v7a 和 x86_64 设备。实例登录和高级在线功能使用 Android System WebView。

正式签名的 APK 和 SHA-256 校验文件由 GitHub Actions 构建并发布，可在 [GitHub Releases](https://github.com/uiharuayako/Novels.db/releases) 下载。正式版「Novels.db」和调试版「Novels.db Debug」可以同时安装，实例设置、登录会话、离线书架和本地阅读进度各自独立。

联网启动或回到前台时，客户端每 24 小时自动检查一次 GitHub 上的 Android 正式版，阅读中不会弹窗。也可以随时在「更多」或「更多 → 设置」查看当前版本并点「检查更新」，无需连接文库。发现新版后，点「下载 APK」后，Android 10 及以上会将安装包保存到系统下载目录，Android 8 和 9 会打开浏览器下载。下载完成后，打开 APK 并按系统提示安装。

## 使用

1. 在「更多 → 设置」或欢迎页打开「连接实例」，填写完整地址，例如 `https://example.org/library/`。地址可包含部署前缀。仅在可信局域网使用 HTTP。
2. 在「Today」「发现」或「更多 → 文件」登录实例。选中登录页的「保持登录」可保留会话。登出在「更多 → 实例账号」操作，切换实例地址会清除之前的 Web 会话。
3. 在「Today」浏览每日推荐，从「发现」搜索书籍，或从「更多 → 文件」进入目录。点开支持的小说后，App 下载原件，保存到本机「书架」，然后打开。来自同一实例的同一书目会复用已保存的原件。文件夹只浏览，不能整目录下载。
4. 「书架」同时显示本机下载和当前账号的收藏。标有「已下载」的书直接使用本机原件。标有「在线」的书只加载书目信息，点开才下载并阅读。点开收藏的文件夹可选书，只下载选中的文件。账号收藏需要登录且实例支持 `GET /api/bookshelf`，断网或连接旧版实例时仍可阅读本机下载。
   同一实例的同一本书只显示一次。下载按原文件夹分组，文件名按数字顺序排列，例如卷 2 排在卷 10 前。旧下载在访问书架时从原实例补全目录信息，未取得目录的文件显示在「未归类」。
   长按书卡可查看文件列表或管理原件，包括使用其他应用打开、保存到设备、删除下载和在线阅读。「编辑」只管理本机下载和本地分组。删除下载会保留账号收藏，已收藏的书会重新显示为「在线」。
5. 「更多 → 历史」分为「阅读历史」和「搜索历史」。前者可按最近阅读重开本机原件。后者显示当前实例账号在网页和 App 上的搜索，点一条记录即可带着原来的筛选条件重新搜索。通过「网页管理」可删除记录，旧版实例不支持 `GET /api/search/history` 时也可从这里查看。搜索历史不另存到本机。
6. 「更多 → 阅读分析」展示本机累计阅读时长、阅读次数、书架本数和下载中已打开、未打开的本数。书架按下载和账号收藏去重，收藏文件夹单列。离线时只统计下载。删除下载会移除本机阅读历史中的条目，累计次数和时长会保留。

阅读时长从支持计时的版本开始累计。内置文本和在线阅读器显示正文时开始计时，切到后台、锁屏或退出阅读时暂停。通过其他应用打开原件只计一次打开，外部应用内的时长无法统计。

「Today」汇集随机推荐、个人搜索推荐和小说七日榜。同一本书只出现一次，卡片会列出所有来源。点顶部分类可单独查看各类推荐。随机推荐按北京时间每天更新。切到「随机推荐」后可换一批，同一文库内所有账号当天第 N 次换批看到的书和顺序一致，换批次数按账号在 Web 和 Android 间同步。此页需要实例支持 `/api/today`，旧版实例可通过「网页发现」查看原有推荐。

在「发现」展开「筛选与排序」，可按文件夹和修改日期限定范围，选择排序字段、升降序、每页条数、词形匹配和合并重复文档。只选文件夹或日期也能搜索。「应用并搜索」从第一页开始，临时条件不会改写账号偏好。

App 默认提供较长的命中摘要和至少一级子目录。管理员锁定的设置和已保存的个人偏好优先。若摘要仍然较短或只看到根目录，可在「搜索设置」里调整「上下文词数」「摘要最多字符数」和「文件夹显示层级」。

结果区显示总条数和本页范围。每张卡片默认预览最多 200 字，点「展开摘要」可查看完整摘要。多页时用底部分页栏翻页，点中间的页码可直接跳转。App 每页最多 20 条，并遵守实例限制。基础搜索需服务端 0.2.0 或更新版本。高级筛选需要 `/api/search/options`，总数和跳页需要 `/api/search` 返回 `total` 和 `page_size`。旧实例只显示本页条数，可用上一页、下一页浏览，也可点搜索框下方的「网页发现」打开实例首页。

排行榜由服务端提供，单文件和分章小说一起排名。「点击榜」统计成功打开小说的次数，「收藏榜」统计加入在线书架的次数。本机下载不计入收藏。两榜每天按东八区凌晨 4 点换日。一日榜统计当前阅读日，七日榜统计当前及此前 6 个阅读日，总榜统计全部记录。Today 的排行榜推荐取自七日点击榜。

本机下载、阅读历史、累计次数和时长保存在设备上，账号收藏、搜索历史和在线同步由实例提供。

## 功能与格式

| 功能 | Android 中的入口或处理方式 |
| --- | --- |
| 全文搜索、筛选与排序、分页摘要、文件浏览 | 原生「发现」「更多 → 文件」与实例的 Recoll 索引和文件接口 |
| 小说推荐 | 首个标签「Today」，也可在「发现 → 网页发现」管理个人搜索推荐 |
| 账号书架、分享与管理员操作 | 「书架」可查看账号收藏并按需下载。在「更多 → 在线功能」管理收藏、分享和管理员操作 |
| 字词与角色速查、JSON 词库上传 | 「更多 → 词库」与 Android 系统文件选择器 |
| 在线阅读、目录、书内搜索、排版、同步位置 | 由实例提供的原有阅读器。格式及功能见 [Novels.db 说明](../README.md#工作方式) |
| 下载文档、词库示例、CSV 或 JSON | 下载到本机书架，可另存到设备。容器未提供可下载原件的预览，可从在线搜索使用受支持的下载操作 |
| 内置 TXT、Markdown（MD、MARKDOWN） | 文本分页、同文件夹书目、章节导航、书内搜索与原件分享。Markdown 按原文阅读。支持 UTF-8、带 BOM 的 UTF-16 和 GB18030，单文件最大 32 MiB |
| EPUB、PDF、HTML、漫画及其他原件 | 由设备兼容应用读取原件，或通过连接的原实例在线阅读 |

同名下载可并存。清除应用数据或卸载会删除保存在 App 私有空间的原件。需要保留的文件可先用「保存原件到设备」另存一份。

## 墨水屏

内置阅读器左上角显示当前章节，未识别到章节时显示文件夹名称，右上角显示文件名。在线阅读时，顶部通常显示文件夹名称和文件名，EPUB 则显示书名和当前章节。左下角显示阅读进度，右下角显示本机时间和电量。

轻点正文左侧或向右滑可返回上一页，轻点右侧或向左滑可前往下一页。轻点正文中间可展开或收起菜单。在线阅读时，点「下载原文件」可把当前打开的书保存到本机书架，继续留在阅读页。内置阅读器提供以下工具。

- **目录**面板可在「目录」「书目」「书签」之间切换。点章节或书签可跳到对应的阅读位置。
- **书目**列出当前文件夹内的书。连接支持分页的实例时，列表从当前书附近打开，可向前、向后翻页或切换倒序。点「在线」书目才会下载并打开该书。离线时只列出已下载的书。
- **设置 → 全文搜索**查找当前书的正文，忽略大小写，按字面匹配。选择结果会定位并高亮该处。章节和搜索跳转会更新本机阅读位置。
- **分享此书**可通过 Android 系统分享原件。连接该书的原实例时，也可打开站内分享表单，按实例账号权限创建链接。系统返回可回到原阅读位置。

实体键支持设备映射为 Android Page Up / Page Down 或左右方向键的按键。若设备将翻页键映射成音量键，在「更多 → 设置」打开「阅读时用音量键翻页」。离开阅读器后音量键恢复系统用途。墨水屏模式启用高对比灰阶和即时翻页，普通模式下横向拖动时页面随手指滑动。在线触控翻页需要配套服务端 0.2.0。

在内置 TXT、Markdown 阅读器里，读完末页后再向前翻一次，会打开原文件夹的下一本。联网时会按需下载下一本，离线时按书架顺序续读已下载的书。到文件夹末尾时停在当前书。每本书独立保留阅读位置。

分页和配色参考 [KOReader](https://github.com/koreader/koreader#main-features) 与 [Koodo Reader](https://github.com/koodo-reader/koodo-reader#features)。刷新波形和残影表现由设备固件控制。

## 构建与安装

安装 JDK 17、Python 3、Android SDK Platform 37.0、Android SDK Build Tools 36.0.0、Platform Tools 和 NDK 29.0.14206865。配置 `JAVA_HOME`、`ANDROID_HOME`，或在 Android Studio 中打开 `android/` 并指向对应 SDK。

在 `android/` 下执行。首次构建会下载 Gradle 9.3.1、Android Gradle Plugin 依赖和 [Native Shell v0.8.1](https://github.com/longbridge/nsh/releases/tag/v0.8.1) 的宿主机 CLI 与 Android 嵌入库。Gradle 调用 [prepare_nsh.py](prepare_nsh.py) 校验官方发行包的 SHA-256、缓存至 `.gradle/novels-nsh/`，并将共享界面编译进 APK。Python 在 Windows 上以 `python` 调用，在 macOS 和 Linux 上以 `python3` 调用。设备启动时直接读取 APK 中的界面，不需要连接 NSH 开发服务器。

```powershell
.\gradlew.bat assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

macOS 或 Linux 使用 `./gradlew assembleDebug`。调试版使用本机调试签名和应用 ID `dev.novelsdb.android.debug`，正式版沿用 `dev.novelsdb.android`。同一应用 ID 和签名可直接覆盖升级。早期调试版曾与正式版共用应用 ID，安装新调试版不会自动迁移旧数据。若需要从早期调试版换到正式版，请先备份旧应用内的离线原件。

## 共享界面

[App.tsx](../native-shell/App.tsx) 是共享 Native Shell 入口。新安装默认进入「Today」，之后保留上次选择的标签。「文件」「历史」「阅读分析」和「设置」位于「更多」中。Android
在 `novels.document` 原生组件内挂载保留会话的 WebView 或分页阅读页。在线页面由配置的实例直接提供。
下载、文件选择和导出、外部打开、存储、WebView 会话以及分页测量由 Android 宿主管理。

未来的平台宿主可用同一份 TSX 源码构建界面。启动时通过 `host.params` 提供界面状态，在状态变化时发送
`novels.state` 事件，参见源码中的 `State`。注册 [nsh.json](../native-shell/nsh.json) 列出的导航、设置、书目及阅读操作，
并给 `novels.document` 提供相应的原生文档视图。当前提供 Android 宿主。

## GitHub CI 与发布

Android、共享界面或相关工作流变更时，PR 和 `master` 推送都会运行 Lint、构建 Release APK 并检查包名和版本。

发布时，递增 [`app/build.gradle`](app/build.gradle) 的 `versionName`（通常只改末位），将 `versionCode` 加一，并同步 [`native-shell/nsh.json`](../native-shell/nsh.json) 的 `version` 和 `build`。与 Web 一起发布时，将 [`WEB_VERSION`](../WEB_VERSION) 同步到相同版本。

推送到 `master` 后，只有 `versionName` 比推送前更高且 `versionCode` 同步递增，**Android APK** 才会在检查通过后自动签名并创建 `android-v<versionName>` GitHub Release，附带 `Novels.db-Android-<versionName>.apk` 和 `SHA256SUMS`。只改 `versionCode` 不发布。发布失败可在 Actions 中重跑对应的工作流，已有 Release 不会被覆盖。

发布使用仓库 Actions secrets `ANDROID_RELEASE_KEYSTORE_BASE64` 和 `ANDROID_RELEASE_KEYSTORE_PASSWORD`。签名密钥的别名为 `novels-android`。后续版本继续使用同一签名密钥。

## 许可

`android/` 和 `native-shell/` 下的客户端源码、图标、配置和文档使用 [MIT 许可](LICENSE)。APK 内附 MIT 和 Native Shell 的 Apache 2.0 许可文本。NSH 嵌入库声明网络状态权限和进程内广播所用的应用签名权限。随项目提交的 [Gradle Wrapper](https://github.com/gradle/gradle/tree/v9.3.1) 脚本 `gradlew`、`gradlew.bat` 和 `gradle/wrapper/gradle-wrapper.jar` 使用 [Apache License 2.0](gradle/wrapper/LICENSE)。实例提供的服务端、WebUI 与阅读资源适用各自的[来源与许可](../docs/third-party.md)。
