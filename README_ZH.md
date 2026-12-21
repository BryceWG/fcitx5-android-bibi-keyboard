# fcitx5-android

[Fcitx5](https://github.com/fcitx/fcitx5) 输入法框架与引擎的 Android 移植版本。

[English](README.md) | 简体中文

## BibiKeyboard 分支 — 这个分支解决了哪些痛点？（含 0.4.0 官方上游同步）

本分支（[Iksutuy/fcitx5-android-bibi-keyboard](https://github.com/Iksutuy/fcitx5-android-bibi-keyboard)）基于上游 Fcitx5-Android，补充了在 Android/MIUI 上将 Fcitx 与 BiBi Keyboard 搭配使用时所需的语音/AIDL 行为。它针对三个真机痛点：

1. **后台麦克风被 Android/MIUI AppOps 静音**：当 BiBi 退到后台并进入空闲状态时，系统可能依据“仅在使用时允许”的 `RECORD_AUDIO` AppOps 策略静音它的 `AudioRecord`（日志中会出现 `App op 27 missing`、`AudioRecordImpl mute`）。此时 SpeechRecognizer 会话拿不到任何可听见的音频，因此在 Fcitx 中按住空格时不显示波形，也不会输入文字。0.2.2 的修复会检测出“已就绪但无声音”的 SpeechRecognizer 会话，并回退到 AIDL 语音引擎（按键仍按住时在当前会话内就地回退，否则在下次按下时回退）；配套的 BiBi 分支在启用 Background/Enhanced 保活期间，会让其麦克风前台服务保持存活。
2. **SpeechRecognizer/AIDL 生命周期竞态**：快速按下/松开/再次按下、已取消却永不终止的会话、过期的终态回调错误释放了新的 waiter、始终无法连接的 AIDL pending bind、迟到的 partial/final/error 回调修改或解绑新会话，以及路由切换后由已失效的会话继续占用按键手势。0.3.0 版本新增了带 token 的 250 ms 抢占排空（preempt drain）与 fail-closed 超时、带生命周期清理的 5 s pending-bind 超时、回调的 generation/SID/editor/connection 校验，以及按当前活动引擎限定范围的 holding/路由清理。
3. **语音回退与拼音回归风险**：本分支保留已在真机上确认的 0.2.2 行为（SpeechRecognizer 复用、音频静音时回退 AIDL、拼音输入正常），并抽取纯门控（pure gates）与测试，防止错误取消策略、过期回调、drain waiter 归属和路由清理发生回归。

范围与验证：0.3.0 的验证包括 65 个针对性的 JVM 测试（0 failures / 0 errors）、PR #8 的全部 CI 检查，以及仅由 CI 产出的 arm64-v8a APK（versionName 0.3.0、测试签名、全部 24 个原生库与 CI 0.2.2 相同）。请**不要**使用本地构建的 release APK：此前 0.2.2 在本地重新编译原生库后启动即崩溃，因此发布产物必须来自 CI。P2 加固中的设备时序/生命周期路径仍需在真机上手动验证；参见 [docs/releases/v0.3.0.md](docs/releases/v0.3.0.md)、[CHANGELOG.md](CHANGELOG.md)、[PR #8](https://github.com/Iksutuy/fcitx5-android-bibi-keyboard/pull/8) 和 [PR #9](https://github.com/Iksutuy/fcitx5-android-bibi-keyboard/pull/9)。

0.4.0 额外全量同步官方 `fcitx5-android/fcitx5-android` master `43ce62a6`（PR #11）：全部应用层修复/小特性、fcitx5/libime/chinese-addons/prebuilt 子模块更新，以及 AGP 9.5.3 / Kotlin 2.4.21 / Gradle 9.9.3 工具链升级；fork 的语音/AIDL/P2 定制全部保留。详见 [docs/releases/v0.4.0.md](docs/releases/v0.4.0.md)。

上游同步：本 fork 现在同时跟踪官方 `fcitx5-android/fcitx5-android` 与 `BryceWG/fcitx5-android-bibi-keyboard`；当前审计、fork 定制不变量、冲突热点与合并流程见 [UPSTREAM_SYNC.md](UPSTREAM_SYNC.md)。

开发交接/知识库：[FORK_KNOWLEDGE_BASE.md](FORK_KNOWLEDGE_BASE.md)（当前状态、代码地图、防回归红线、测试、发布与多终端约定）。

## 青简本地模型 — 代码来源与项目声明

本仓库是 [Iksutuy/fcitx5-android-bibi-keyboard](https://github.com/Iksutuy/fcitx5-android-bibi-keyboard)（BibiKeyboard 分支），基于上游 [fcitx5-android/fcitx5-android](https://github.com/fcitx5-android/fcitx5-android)。本分支新增的本地输入引擎与模型来自青简项目：

- **引擎/核心源码**：[qingjian-team/qingjian](https://github.com/qingjian-team/qingjian)，固定在提交 `e5467ebc`（0.4.2-dev），放置在 `third_party/qingjian/`。仅应用 `docs/qingjian/UPSTREAM.md` 记录的小补丁（`rustls` 构建补丁与只读的模型参与/状态补丁）；不包含青简自绘 UI、键盘或其他额外输入功能。
- **Android bridge/addon**：`lib/qingjian/rust/`（封装青简 Linux Router 的 C ABI）与 `lib/qingjian/src/main/cpp/`（fcitx5 薄插件移植），均为 GPL-3.0-or-later。
- **模型**：含章·通变与知意（`zhiyi-feather`、`zhiyi-flash`、`zhiyi-pumpkin`）由用户从 [qingjian-team/qingjian-models](https://github.com/qingjian-team/qingjian-models) 按需下载，模型权重不随 APK 分发；通变为 GPL-3.0-or-later，知意为 Apache-2.0。
- **固定数据**：词典与语言模型由 `tools/fetch-qingjian-data.sh` 从青简 v0.4.1 Android 发布包获取，并校验固定 SHA-256。
- **本分支原有的语音/AIDL 与剪贴板改动**仍来自本 fork；参见 [UPSTREAM_SYNC.md](UPSTREAM_SYNC.md)。

构建说明、许可证细节及名称/logo 待确认项：[docs/qingjian/README.md](docs/qingjian/README.md)、[docs/qingjian/UPSTREAM.md](docs/qingjian/UPSTREAM.md)、[docs/qingjian/LICENSES.md](docs/qingjian/LICENSES.md)。

## 下载

[<img src="https://github.com/rubenpgrady/get-it-on-github/raw/refs/heads/main/get-it-on-github.png" alt="Git it on GitHub" width="207" height="80">](https://github.com/fcitx5-android/fcitx5-android/releases/latest)
[<img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" alt="Get it on F-Droid" width="207" height="80">](https://f-droid.org/packages/org.fcitx.fcitx5.android)
[<img alt="Get it on Google Play" src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" width="207" height="80">](https://play.google.com/store/apps/details?id=org.fcitx.fcitx5.android)

你也可以在我们的 Jenkins 服务器上下载**最新的 CI 构建**：[![build status](https://img.shields.io/jenkins/build.svg?jobUrl=https://jenkins.fcitx-im.org/job/android/job/fcitx5-android/)](https://jenkins.fcitx-im.org/job/android/job/fcitx5-android/)

> [!NOTE]
> 从 GitHub Release、F-Droid 或 Jenkins 下载的 APK 具有相同的签名，因此可以互相覆盖升级；Google Play 版本的签名则不同。
> <details>
> <summary>（点击查看详细签名信息）</summary>
> <ul>
> <li>包名：<code>org.fcitx.fcitx5.android</code></li>
> <li>证书 SHA-256 指纹：</li>
> <ul>
> <li>GitHub Release/Jenkins/F-Droid</li>
> <code>E4:DB:1E:9E:DF:F1:36:29:D0:7D:E4:BB:F8:16:5F:E9:BD:85:57:AB:55:09:26:72:DA:8E:40:DB:E4:84:EC:D7</code>
> <li>Google Play</li>
> <code>06:53:6F:F6:E8:76:C0:14:E1:4B:44:6F:61:FA:2B:80:9E:06:67:39:A1:D1:17:0D:0A:7A:89:88:4C:48:00:33</code>
> </ul>
> </ul>
> </details>

如果你想在其他平台上使用 Fcitx5：[macOS](https://github.com/fcitx-contrib/fcitx5-macos)、[iOS](https://github.com/fcitx-contrib/fcitx5-ios)、[HarmonyOS](https://github.com/fcitx-contrib/fcitx5-harmony)、[ChromeOS](https://github.com/fcitx-contrib/fcitx5-chrome)、[Windows](https://github.com/fcitx-contrib/fcitx5-windows)；或者[在浏览器中试用 Fcitx5](https://fcitx-contrib.github.io/online/index.html)。

## BibiKeyboard 分支 — P2 语音/AIDL 加固（0.3.0）

本分支针对 BiBi 的语音 `RecognitionService` / AIDL 引擎。`0.3.0` 版本
在真机已确认的 0.2.2 行为（SpeechRecognizer 复用、音频静音时回退 AIDL、
拼音输入正常）之上加入 P2 加固：

- **SpeechRecognizer 生命周期**：启动新会话前先执行 250 ms 的抢占排空
  （preempt drain）；drain waiter 绑定 token/requestId 并带 fail-closed 超时；
  同一目标启动失败时复用同一个 recognizer；并只针对
  BUSY/server-disconnected/audio 错误执行取消（绝不递归触发
  `ERROR_CLIENT`）。
- **外部 AIDL 生命周期**：5 s 的 pending-bind 超时；在
  editor/input-view/service 生命周期事件中执行清理；对 bind 与
  result/error 回调执行 generation 校验；并提供专门的启动失败提示文案。
- **路由**：按当前活动引擎限定 holding 范围；在路由切换 / 无可用路由 /
  input view 隐藏时清理 pending 的主 AIDL bind，同时保留终态后的
  纠错观察（post-final correction observation）。

发布说明：[docs/releases/v0.3.0.md](docs/releases/v0.3.0.md) ·
[CHANGELOG.md](CHANGELOG.md) · [PR #8](https://github.com/Iksutuy/fcitx5-android-bibi-keyboard/pull/8)。
发布用 APK 仅由 CI 构建。P2 的时序/生命周期路径仍需在真机上手动验证；
已知限制请参阅发布说明。

## 项目状态

### 支持的语言

- 英语（支持拼写检查）
- 中文
  - 拼音、双拼、五笔、仓颉以及自定义码表（内置，由 [fcitx5-chinese-addons](https://github.com/fcitx/fcitx5-chinese-addons) 提供支持）
  - 注音/ㄅㄆㄇㄈ（Zhuyin/Bopomofo，通过 [Chewing 插件](./plugin/chewing)）
  - 粤拼（通过 [Jyutping 插件](./plugin/jyutping/)，由 [libime-jyutping](https://github.com/fcitx/libime-jyutping) 提供支持）
- 越南语（通过 [UniKey 插件](./plugin/unikey)，支持 Telex、VNI 和 VIQR）
- 日语（通过 [Anthy 插件](./plugin/anthy)）
- 韩语（通过 [Hangul 插件](./plugin/hangul)）
- 僧伽罗语（通过 [Sayura 插件](./plugin/sayura)）
- 泰语（通过 [Thai 插件](./plugin/thai)）
- 通用（通过 [RIME 插件](./plugin/rime)，支持导入自定义方案）

### 已实现的功能

- 虚拟键盘（布局暂不可自定义）
- 可展开的候选词视图
- 剪贴板管理（仅支持纯文本）
- 主题（自定义配色、背景图片，以及 Android 12 之后的动态取色，即 Monet 配色）
- 按键弹出预览
- 长按弹出键盘，方便输入符号
- 符号与 Emoji 选择器
- 插件系统，可从其他已安装的 APK 加载附加组件
- 使用物理键盘时显示悬浮候选词面板
- 内置青简本地引擎与含章·通变 / 知意模型，支持全拼与双拼（参见 [docs/qingjian/README.md](docs/qingjian/README.md)）

### 计划中的功能

- 可自定义的键盘布局
- 更多输入法（通过插件）

## 截图

|拼音，Material Light 主题，启用按键边框|自然码双拼，Pixel Dark 主题，禁用按键边框|
|:-:|:-:|
|<img src="https://github.com/fcitx5-android/fcitx5-android/assets/13914967/bd429247-62d9-4c78-bab8-70ef3ce47588" width="360px">|<img src="https://github.com/fcitx5-android/fcitx5-android/assets/13914967/3ae969c1-7ed0-4f92-a5df-19dc8c90a8c3" width="360px">|

|Emoji 选择器，Pixel Light 主题，启用按键边框|符号选择器，Material Dark 主题，禁用按键边框|
|:-:|:-:|
|<img src="https://user-images.githubusercontent.com/13914967/202181845-6a5f6bb2-a877-468c-851a-fd7e66e64ed4.png" width="360px">|<img src="https://user-images.githubusercontent.com/13914967/202181861-dd253439-1d5e-4f5f-9535-934f28796a6b.png" width="360px">|

## 参与贡献

Trello 看板：https://trello.com/b/gftk6ZdV/kanban

Matrix 房间：https://matrix.to/#/#fcitx5-android:mozilla.org

在 Telegram 上讨论：[@fcitx5_android_group](https://t.me/fcitx5_android_group)（原为 [@fcitx5_android](https://t.me/fcitx5_android)）

## 构建

### 依赖

- Android SDK Platform 与 Build-Tools 35。
- Android NDK（Side by side）25 与 CMake 3.22.1，可通过 Android Studio 中的 SDK Manager 或 `sdkmanager` 命令行安装。
- [KDE/extra-cmake-modules](https://github.com/KDE/extra-cmake-modules)
- GNU Gettext >= 0.20（用于提供 `msgfmt` 可执行文件；如果确实只能使用 gettext <= 0.19，请安装 `appstream`。）

### 如何搭建开发环境

<details>
<summary>Windows 前置条件</summary>

- 启用[开发者模式](https://learn.microsoft.com/en-us/windows/apps/get-started/enable-your-device-for-development)，以便无需管理员权限即可创建符号链接。

- 为 `git` 启用符号链接支持：

    ```shell
    git config --global core.symlinks true
    ```

</details>

首先，克隆本仓库并拉取所有子模块：

```shell
git clone git@github.com:fcitx5-android/fcitx5-android.git
git submodule update --init --recursive
```

使用系统包管理器安装 `extra-cmake-modules` 和 `gettext`：

```shell
# Arch Linux（Arch 的 base 元包已包含 gettext）
sudo pacman -S extra-cmake-modules

# Debian/Ubuntu
sudo apt install extra-cmake-modules gettext

# macOS
brew install extra-cmake-modules gettext

# Windows：安装 MSYS2，并在其 UCRT64 shell 中执行
pacman -S mingw-w64-ucrt-x86_64-extra-cmake-modules mingw-w64-ucrt-x86_64-gettext
# 然后将 C:\msys64\ucrt64\bin 加入 PATH
```

在 Android Studio 的 SDK Manager 中安装 Android SDK Platform、Android SDK Build-Tools、Android NDK 和 cmake：

<details>
<summary>详细步骤（含截图）</summary>

**注意：** 这些截图仅供参考，其中的版本可能已经过时。
当前推荐的版本记录在 [Versions.kt](build-logic/convention/src/main/kotlin/Versions.kt) 文件中。

![打开 SDK Manager](https://user-images.githubusercontent.com/13914967/202184493-3ee1546b-0a83-4cc9-9e41-d20b0904a0cf.png)

![安装 SDK Platform](https://user-images.githubusercontent.com/13914967/202184534-340a9e7c-7c42-49bd-9cf5-1ec9dcafcf32.png)

![安装 SDK Build-Tools](https://user-images.githubusercontent.com/13914967/202185945-0c7a9f39-1fcc-4018-9c81-b3d2bf1c2d3f.png)

![安装 NDK](https://user-images.githubusercontent.com/13914967/202185601-0cf877ea-e148-4b88-bd2f-70533189b3d4.png)

![安装 CMake](https://user-images.githubusercontent.com/13914967/202184655-3c1ab47c-432f-4bd7-a508-92096482de50.png)

</details>

### 故障排查

- Android Studio 建立索引耗时极长，并占用大量内存。

    在“Project”工具窗口（即文件树侧边栏）中切换到“Project”视图，右键点击 `lib/fcitx5/src/main/cpp/prebuilt` 目录，然后选择“Mark Directory as > Excluded”。你可能还需要重启 IDE 来中断正在进行的索引过程。

- Gradle 报错："No variants found for ':app'. Check build files to ensure at least one variant exists." 或 "[CXX1210] <whatever>/CMakeLists.txt debug|arm64-v8a : No compatible library found"

    检查是否设置了 `_JAVA_OPTIONS` 或 `JAVA_TOOL_OPTIONS` 之类的环境变量。建议清除它们（可能位于 Android Studio 的启动脚本 `studio.sh` 中），因为某些 Gradle 插件会把 stderr 中的任何输出都当作错误并中止构建。

## Nix

开发 shell 中已提供合适的 Android SDK 及 NDK。`gradlew` 应当可以开箱即用，因此在应用上文提到的补丁后，你可以用 `./gradlew installDebug` 将应用安装到手机。开发时，你可能需要安装 Android Studio 的不稳定版本，并将项目 SDK 路径指向 shell 中定义的 `$ANDROID_SDK_ROOT`。注意，Android Studio 可能会生成错误的 `local.properties`，将 SDK 位置设置为 `~/Android/SDK`（由 SDK Manager 安装的位置）。这种情况下，你需要在该文件中手动将 `sdk.dir` 指定为项目 SDK，以免 Android Studio 一直沿用错误的全局 SDK。
