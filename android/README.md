# Novels.db Android

Android 客户端连接已有的 Novels.db 实例，提供在线搜索、账号书架、原件下载和离线阅读。适用于 Android 8.0（API 26）及以上。在线功能需要设备上的 Android System WebView 能正常加载实例页面。

正式签名的 APK 和 SHA-256 校验文件由 GitHub Actions 构建并发布，可在 [GitHub Releases](https://github.com/uiharuayako/Novels.db/releases) 下载。此前安装调试版的设备需要先备份离线原件，再卸载调试版并安装正式版。

## 使用

1. 打开「连接实例」，输入平时打开 Novels.db 所用的完整地址，例如 `https://example.org/library/`，并保存。地址可包含反向代理的部署路径。仅在可信局域网使用 HTTP。
2. 使用实例账号登录。选中登录页的「保持登录」可按服务端规定保留会话。登出可在实例的账号页操作。切换实例地址时，App 会清除之前的 Web 会话。
3. 在搜索结果菜单中点「下载文档」，或从阅读页点底部的「下载原件」。文件夹阅读时，从弹出的清单选择要下载的文件。容器内条目请使用搜索结果的「下载文档」。
4. 点「离线书库」打开已下载文本。每份下载保存自己的阅读位置。在线阅读仍按账号同步；离线位置保存在本机，登出后仍可打开下载。通过书库「管理」可打开、保存到设备或删除原件。

## 功能与格式

| 功能 | Android 中的入口或处理方式 |
| --- | --- |
| 搜索、筛选、结果摘要、小说推荐 | 实例的原有页面和 Recoll 索引 |
| 文件浏览、书架、历史、分享、账号与管理员操作 | 实例的原有页面，遵循账号与服务端权限 |
| 字词与角色速查、JSON 词库上传 | 实例的词库页面与 Android 系统文件选择器 |
| 在线阅读、目录、书内搜索、排版、同步位置 | 由实例提供的原有阅读器。格式及功能见 [Novels.db 说明](../README.md#工作方式) |
| 下载文档、词库示例、CSV 或 JSON | 下载到离线书库，可另存到设备 |
| 离线 TXT、Markdown（MD、MARKDOWN） | App 内置文本分页。Markdown 按原文阅读。支持 UTF-8、带 BOM 的 UTF-16 和 GB18030，单文件最大 32 MiB |
| 离线 EPUB、PDF、HTML、漫画以及其他原件 | 用设备已安装的兼容阅读器打开，或先保存到设备。可继续通过在线阅读器阅读实例支持的格式 |

同名下载可并存。原件保存在 App 的私有空间，清除应用数据或卸载会删除它们。需要保留的文件可先用「保存原件到设备」另存一份。

## 墨水屏

在「设置」启用「墨水屏模式 · 高对比灰阶」。App 启用灰阶高对比显示并减少网页过渡，在线阅读页底部会出现「上一页」和「下一页」。在线和离线阅读均支持映射为 Android Page Up / Page Down 的硬件键。离线文本始终可用底部按钮分页。关闭模式即可恢复常规色彩。

分页和配色参考 [KOReader](https://github.com/koreader/koreader#main-features) 与 [Koodo Reader](https://github.com/koodo-reader/koodo-reader#features)。刷新波形和残影表现由设备固件控制。

## 构建与安装

安装 JDK 17、Android SDK Platform 37.0、Android SDK Build Tools 36.0.0 和 Platform Tools。配置 `JAVA_HOME`、`ANDROID_HOME`，或在 Android Studio 中打开 `android/` 并指向对应 SDK。

在 `android/` 下执行。首次构建会下载 Gradle 9.3.1 和 Android Gradle Plugin 依赖。

```powershell
.\gradlew.bat assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

macOS 或 Linux 使用 `./gradlew assembleDebug`。调试 APK 使用本机调试签名。同一应用 ID 更换签名需要使用原签名重新构建，或先备份原件再卸载旧应用。

## GitHub CI 与发布

Android 目录及工作流的 PR 和主分支变更会触发 APK 构建与 Lint。在正式发布新版本时，提高 `app/build.gradle` 的 `versionCode`，更新 `versionName`，合入主分支后在 GitHub Actions 中手动运行 **Android APK**。工作流使用 `android-v<versionName>` 标签发布签名 APK 和 `SHA256SUMS`，已有版本的文件不覆盖。

发布使用仓库 Actions secrets `ANDROID_RELEASE_KEYSTORE_BASE64` 和 `ANDROID_RELEASE_KEYSTORE_PASSWORD`。签名密钥的别名为 `novels-android`。后续版本继续使用同一签名密钥。

## 许可

`android/` 下的 Novels.db Android 源码、图标、配置和文档使用 [MIT 许可](LICENSE)，APK 内附同一份许可文本。随项目提交的 [Gradle Wrapper](https://github.com/gradle/gradle/tree/v9.3.1) 脚本 `gradlew`、`gradlew.bat` 和 `gradle/wrapper/gradle-wrapper.jar` 使用 [Apache License 2.0](gradle/wrapper/LICENSE)。实例提供的服务端、WebUI 与阅读资源适用各自的[来源与许可](../docs/third-party.md)。
