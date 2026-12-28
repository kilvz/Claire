# Disclaimer, data and privacy

## Beta notes

- This is an early public beta. Features and UI are still changing quickly, and upgrades may include breaking changes.
- So far it has mainly been tested on one Android 14 phone. Other Android versions and other phones may hit problems we have not seen yet; [reports are welcome](../.github/CONTRIBUTING.md#reporting-issues).
- Claire operates third-party apps and websites on your behalf. Please read the disclaimer below first.

## Disclaimer

- Operating third-party apps and websites through automation may violate their terms of service and carries a risk of restricted features or account bans. Use your own judgment, at your own risk.
- You are responsible for actions you approve (and for actions Claire takes on your behalf in Autonomous mode). For anything important, use Ask mode and check the results (see [Ask and Autonomous](modes.md)).
- This is beta software, provided "as is", without warranty of any kind (see [LICENSE](../LICENSE)).

- 用自动化方式操作第三方 App 和网站，可能违反它们的用户协议，有被限制功能、封号的风险。请自行判断、自担风险。
- 你同意的动作（以及自主模式下 Mika 替你做的动作）由你负责。重要的事请关掉自主模式，并检查结果（见[自主与询问](modes.md)）。
- 这是 Beta 软件，按「原样」提供，不做任何担保（详见 [LICENSE](../LICENSE)）。

- **There is no Claire server.** What you say, screen contents and screenshots go only to the model provider you configure.
- API keys, memories and your user profile are encrypted with the Android Keystore and stored on the phone. Conversations, run records and token usage stay on the device.
- Update checks only contact GitHub.
- The built-in browser visits only the sites you send it to; the sandbox is online by default, and you can turn it off in Settings.

- **There is no server for Mika. ** Your words, screen content, and screenshots will only be sent to the model service provider you configured yourself.
- API Key 等密钥用安卓密钥库加密，保存在手机上。记忆、用户画像、对话、运行记录、Token 用量都只存在本机；打开了安卓的系统备份或换机迁移时，它们（不含密钥）随之带到你的备份或新手机。
- 检查更新和下载更新默认访问 GitHub 和「关于 › 下载线路」里列出的镜像（预设几个常用的 GitHub 下载镜像，可以增删，也可以关掉镜像只走 GitHub）。安装前照样校验包名、版本和签名。
- 内置浏览器访问的是你让它去的网站；沙箱默认联网，不需要时可在设置里关闭。

Claire is released under the [Apache License 2.0](../LICENSE); see [NOTICE](../NOTICE) for the copyright notice.

Third-party components keep their own licenses; see [THIRD_PARTY_NOTICES.md](../licenses/THIRD_PARTY_NOTICES.md). In particular, the APK contains standalone executables `libproot.so` and `libproot_loader.so` built from PRoot (GPL-2.0-or-later, statically linked with talloc, LGPL-3.0-or-later); Claire only runs them as child processes. Source locations and checksums are in [`tools/sandbox/sources.lock`](../tools/sandbox/sources.lock), patches are in `tools/sandbox/patches/`, and they can be rebuilt with `tools/sandbox/build-native.sh`. The sandbox runtime (a minimal Alpine Linux 3.22 root filesystem and packages) ships with the APK, and the matching source packages are attached to each release; see [`tools/sandbox/README.md`](../tools/sandbox/README.md) for how.
