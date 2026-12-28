# FAQ

The README keeps only the most common questions; this page has all of them. For specific errors at each step of phone-control setup, see [Troubleshooting](setup-guide.md#troubleshooting) in the setup guide.

## Installing and getting started

**Do I need to pair wireless debugging if I only want to chat, browse and work with files?**
No. Pairing wireless debugging is only needed to operate phone apps. Chat, the built-in browser and working with files in the sandbox work as soon as the app is installed and a model is added, on Android 11 as well.

**I just want to chat, surf the Internet, and process files. Do I also need to pair for wireless debugging? **
Need not. Paired wireless debugging is only for operating the mobile app; it only chats, uses the built-in browser, and processes files in the sandbox. Once installed and connected to the model, it can be used. Android 10 and 11 are also available (the sandbox requires an arm64 phone).

**Why recommend Android 14? Can the old system be used? **
Mika operates the App on a separate background screen. Starting from Android 12, you can use the mobile phone's operating capabilities; operating the background screen on Android 12 and 13 may affect the focus of the main screen. Starting from Android 14, the background screen has its own focus, which does not affect your typing on the home screen, so it is more recommended. Just use web, sandbox and chat, and it also works on Android 10 and 11.

**Not sure if your mobile phone will work? **
设置 › 手机操作 › 兼容性自检，一分钟跑完，结果可以一键用[设备报告](https://github.com/wangzan101/Mika/issues/new?template=device-report.yml)反馈给我们。

**安装时被 Google Play Protect 或三星拦下，提示「可能有害」「疑似恶意应用」，只有一个「确定」？**
这是系统对「从网页、聊天软件、文件管理器装的 App」的拦截，不代表 Mika 里有恶意代码。Mika 要用无障碍、通知读取这类敏感权限来操作手机，部分国家和地区的 Google 防诈骗保护，以及三星的「自动拦截」，会直接拦下申请这些权限的侧载 App，而且不给「仍要安装」。可以这样装：
- 先确认 APK 来自本仓库的 [GitHub Releases](https://github.com/wangzan101/Mika/releases)。
- 三星：设置 › 安全和隐私 › 自动拦截，关掉后再装，装好可以再打开。
- 用电脑装：手机开 USB 调试，连上电脑后运行 `adb install Mika-xxx.apk`。电脑安装不在这类拦截的范围内（三星需先关掉「自动拦截」，它也会拦 USB 命令）。

## Phone control

**Wireless debugging turned itself off?**
Stock Android turns off wireless debugging when Wi-Fi disconnects or the phone reboots. "Turn on Wireless debugging automatically" under "Recovery & repair" in Settings is on by default: when needed, Claire turns it on and reconnects (this requires allowing Claire to modify system settings). The first time on a given Wi-Fi network, the system asks for permission; turn it on manually once and check "Always allow on this network". If it still cannot connect, go back to the "Set up phone control" wizard in Settings and pair again.

**Wireless debugging turned off by itself? **
安卓原版在 Wi-Fi 断开、手机重启后会关掉无线调试。需要时 Mika 会自己打开它再连接（要你允许 Mika 修改系统设置）。第一次在某个 Wi-Fi 上，系统会问是否允许，请手动打开一次并勾选「始终允许使用此网络」。如果还是连不上，回到设置里的「设置手机操作」向导重新配对即可。

**The accessibility service got turned off?**
The system sometimes stops accessibility services (e.g. after the process is cleaned up). "Turn on accessibility for me" is on by default, so Claire turns it back on itself; if that fails, the Settings page prompts you to turn it on manually.

**Some app screens cannot be read or captured?**
系统有时会停掉无障碍服务（比如进程被清理后）。Mika 会自己把它重新打开；修不好时设置页会提示你手动打开。你自己在系统设置里关掉的不算：Mika 会记下是你关的，不再自动打开（这样临时用银行、支付类 App 就不会被检测到）；你自己再打开一次，就恢复自动修复。

**Can scheduled tasks and remote tasks be automatically run when the screen is locked? **
安卓 13 起可以：在 设置 › 手机操作 的「熄屏和锁屏时」里打开「亮屏和解锁」（默认打开，Mika 自己的任务、定时任务、聊天软件和电脑交来的任务共用这一个开关），在同一行存好锁屏 PIN 或密码，到点 Mika 会亮屏、解锁再操作。安卓 12 上系统不给后台屏「可信」身份，Mika 也没法在锁屏上输入 PIN 或密码，所以设了锁屏密码的手机锁屏时不能自动运行，设置页会直接写明、不让存用不上的凭据；手机步骤会等你手动解锁后再做，提醒、网页、沙箱步骤不受影响。滑动解锁或没设锁屏的手机不受此限。图案锁目前在各版本上都不能自动解锁。

**Some App pages cannot be read or intercepted? **
Screenshots are prohibited on some pages (such as payment, password input), Mika cannot see the screen, and will not recognize the words on it. This type of page requires you to take over the processing and return it to Mika after processing.

**When using Mika to operate WeChat, does WeChat prompt a security risk? **
WeChat has its own risk control. When automatic operations are detected, it may prompt security risks or even restrict login. When using Mika to operate WeChat, control the frequency and do not perform a large number of operations continuously in a short period of time; use the main account and important accounts used daily with caution. When prompted, stop the automatic operation and follow the prompts on the WeChat page.

**Only one side of the AI ​​call can hear it? **
手机自带的通话自动录音、AI 通话助手这类功能会先占住通话音频，Mika 就只能听到或只能说一个方向。关掉它们再试。小米、红米、POCO 手机：在系统「电话」的设置里关掉「通话录音」中的自动录音，以及「小爱通话」（AI 通话助手）。通话后说声音不正常时，AI 电话页顶上的准备清单里会多出「手机通话音频」一步，那一页和疑似单向的通话记录里也有这条提示。

## Model

**Can I use Claire without an API key?**
Yes, sign in with a ChatGPT (Plus / Pro), xAI / Grok, OpenCode Go or OpenRouter account; see [Models and sign-in](models.md#sign-in-with-an-account-no-key-needed).

**没有 API Key 能用吗？**
可以用 ChatGPT（Go / Plus / Pro / Business）、xAI / Grok、OpenRouter 账号登录，见[模型与登录](models.md#用账号登录不用填-key)。

**Can I hand tasks to Claire from my computer?**
Yes. AI tools on your computer can use either CLI + Skill or MCP; normally you pick one. See [Use Claire from a computer](computer.md).

## Language

**Is the app in English?**
Yes. The app UI comes in 13 languages: English, Arabic, Persian, Simplified Chinese, Traditional Chinese, Japanese, Korean, Spanish, Portuguese, Russian, Indonesian, Turkish and Vietnamese. It follows your system language (English when your system language isn't one of them), and can be switched in Settings › Language & appearance › Language. The built-in app and website knowledge is in English, and you can talk to Claire in your own language.

**What languages is the App available in? **
The interface is available in Simplified Chinese, Traditional Chinese, English and other languages. The complete list is in Settings › Language and Appearance › Language. It follows the system language by default (English is used when the system language is not among them), and you can also switch there. The built-in app and website knowledge are written in Chinese, which does not affect talking to Mika in other languages.

## 隐私

**我的数据发到哪？**
没有 Mika 服务器：你的话、屏幕内容只发给你自己配置的模型服务商；API Key 加密保存在手机上，记忆、对话、运行记录只存在本机。详见[免责声明与数据隐私](disclaimer.md)。
