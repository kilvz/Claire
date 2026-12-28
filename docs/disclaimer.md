# Disclaimer, data and privacy

## Beta notes

- This is an early public beta. Features and UI are still changing quickly, and upgrades may include breaking changes.
- So far it has mainly been tested on one Android 14 phone. Other Android versions and other phones may hit problems we have not seen yet; [reports are welcome](../.github/CONTRIBUTING.md#reporting-issues).
- Claire operates third-party apps and websites on your behalf. Please read the disclaimer below first.

## Disclaimer

- Operating third-party apps and websites through automation may violate their terms of service and carries a risk of restricted features or account bans. Use your own judgment, at your own risk.
- You are responsible for actions you approve (and for actions Claire takes on your behalf in Autonomous mode). For anything important, use Ask mode and check the results (see [Ask and Autonomous](modes.md)).
- This is beta software, provided "as is", without warranty of any kind (see [LICENSE](../LICENSE)).

- Operating third-party apps and websites through automation may violate their user agreements and carries a risk of restricted features or account bans. Please use your own judgment and proceed at your own risk.
- You are responsible for the actions you approve (and for the actions Claire takes on your behalf in Autonomous mode). For anything important, turn off Autonomous mode and check the results (see [Ask and Autonomous](modes.md)).
- This is Beta software, provided "as is", without warranty of any kind (see [LICENSE](../LICENSE) for details).

- **There is no Claire server.** What you say, screen contents and screenshots go only to the model provider you configure.
- API keys, memories and your user profile are encrypted with the Android Keystore and stored on the phone. Conversations, run records and token usage stay on the device.
- Update checks only contact GitHub.
- The built-in browser visits only the sites you send it to; the sandbox is online by default, and you can turn it off in Settings.

- **There is no server for Claire. ** Your words, screen content, and screenshots will only be sent to the model service provider you configured yourself.
- API keys and other secrets are encrypted with the Android Keystore and stored on the phone. Memories, your user profile, conversations, run records and token usage exist only on the device; if Android system backup or device migration is enabled, they (excluding keys) are carried along to your backup or new phone.
- Update checks and update downloads access GitHub and the mirrors listed under "About › Download mirrors" by default (a few common GitHub download mirrors are preset; you can add or remove them, and you can also turn off mirrors to use GitHub only). Before installing, the package name, version and signature are still verified as usual.
- The built-in browser visits only the sites you send it to; the sandbox is online by default, and you can turn it off in Settings when you don't need it.

Claire is released under the [Apache License 2.0](../LICENSE); see [NOTICE](../NOTICE) for the copyright notice.

Third-party components keep their own licenses; see [THIRD_PARTY_NOTICES.md](../licenses/THIRD_PARTY_NOTICES.md). In particular, the APK contains standalone executables `libproot.so` and `libproot_loader.so` built from PRoot (GPL-2.0-or-later, statically linked with talloc, LGPL-3.0-or-later); Claire only runs them as child processes. Source locations and checksums are in [`tools/sandbox/sources.lock`](../tools/sandbox/sources.lock), patches are in `tools/sandbox/patches/`, and they can be rebuilt with `tools/sandbox/build-native.sh`. The sandbox runtime (a minimal Alpine Linux 3.22 root filesystem and packages) ships with the APK, and the matching source packages are attached to each release; see [`tools/sandbox/README.md`](../tools/sandbox/README.md) for how.
