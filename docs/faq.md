# FAQ

The README keeps only the most common questions; this page has all of them. For specific errors at each step of phone-control setup, see [Troubleshooting](setup-guide.md#troubleshooting) in the setup guide.

## Installing and getting started

**Do I need to pair wireless debugging if I only want to chat, browse and work with files?**
No. Pairing wireless debugging is only needed to operate phone apps. Chat, the built-in browser and working with files in the sandbox work as soon as the app is installed and a model is added, on Android 11 as well.

**只想聊天、上网、处理文件，也要配对无线调试吗？**
不用。配对无线调试只是为了操作手机 App；只聊天、用内置浏览器、在沙箱里处理文件，装好、连上模型就能用，安卓 10、11 也行（沙箱要 arm64 的手机）。

**为什么推荐安卓 14？旧系统能用吗？**
Mika 在一块单独的后台屏上操作 App，安卓 12 起可以使用手机操作能力；安卓 12、13 上操作后台屏可能影响主屏焦点。安卓 14 起后台屏有自己的焦点，不会影响你在主屏打字，所以更推荐。只用网页、沙箱和聊天，安卓 10、11 也能用。

**不确定自己的手机行不行？**
设置 › 高级 › 恢复与修复 › 兼容性自检，一分钟跑完，结果可以一键用[设备报告](https://github.com/wangzan101/Mika/issues/new?template=device-report.yml)反馈给我们。

## Phone control

**Wireless debugging turned itself off?**
Stock Android turns off wireless debugging when Wi-Fi disconnects or the phone reboots. "Turn on Wireless debugging automatically" under "Recovery & repair" in Settings is on by default: when needed, Claire turns it on and reconnects (this requires allowing Claire to modify system settings). The first time on a given Wi-Fi network, the system asks for permission; turn it on manually once and check "Always allow on this network". If it still cannot connect, go back to the "Set up phone control" wizard in Settings and pair again.

**无线调试自己关掉了？**
安卓原版在 Wi-Fi 断开、手机重启后会关掉无线调试。设置 › 高级 › 恢复与修复 里的「自动打开无线调试」默认开着：需要时 Mika 会自己打开它再连接（要你允许 Mika 修改系统设置）。第一次在某个 Wi-Fi 上，系统会问是否允许，请手动打开一次并勾选「始终允许使用此网络」。如果还是连不上，回到设置里的「设置手机操作」向导重新配对即可。

**The accessibility service got turned off?**
The system sometimes stops accessibility services (e.g. after the process is cleaned up). "Turn on accessibility for me" is on by default, so Claire turns it back on itself; if that fails, the Settings page prompts you to turn it on manually.

**Some app screens cannot be read or captured?**
Some screens (e.g. payment or password entry) block screenshots, so Claire cannot see them and will not try to read text on them. You need to take over on those screens and hand back to Claire when done.

**锁屏时能自动运行定时任务、远程任务吗？**
安卓 13 起可以：在设置 › 任务运行里打开「锁屏时运行本机任务」（远程任务在「连接电脑」里打开「允许远程亮屏与解锁」），存好锁屏 PIN 或密码，到点 Mika 会亮屏、解锁再操作。安卓 12 上系统不给后台屏「可信」身份，Mika 也没法在锁屏上输入 PIN 或密码，所以设了锁屏密码的手机锁屏时不能自动运行，设置页会直接写明、不让存用不上的凭据；手机步骤会等你手动解锁后再做，提醒、网页、沙箱步骤不受影响。滑动解锁或没设锁屏的手机不受此限。图案锁目前在各版本上都不能自动解锁。

**有的 App 页面读不到、截不到？**
有些页面（比如付款、输密码）禁止截屏，Mika 看不到画面，也不会去识别上面的字。这类页面需要你接管处理，处理好交还给 Mika。

**用 Mika 操作微信，微信提示安全风险？**
微信有自己的风控，检测到自动操作时可能提示安全风险，甚至限制登录。用 Mika 操作微信时控制频率，不要短时间里连续做大量操作；日常用的主账号、重要账号谨慎使用。遇到提示先停下自动操作，按微信页面的提示处理。

**AI 电话只有一方听得到？**
手机自带的通话自动录音、AI 通话助手这类功能会先占住通话音频，Mika 就只能听到或只能说一个方向。关掉它们再试。小米、红米、POCO 手机：在系统「电话」的设置里关掉「通话录音」中的自动录音，以及「小爱通话」（AI 通话助手）。设置 › 电话 › 手机通话音频页和疑似单向的通话记录里也有这条提示。

## 模型

**Can I use Claire without an API key?**
Yes, sign in with a ChatGPT (Plus / Pro), xAI / Grok, OpenCode Go or OpenRouter account; see [Models and sign-in](models.md#sign-in-with-an-account-no-key-needed).

## Using it from a computer

**Can I hand tasks to Claire from my computer?**
Yes. AI tools on your computer can use either CLI + Skill or MCP; normally you pick one. See [Use Claire from a computer](computer.md).

## Language

**Is the app in English?**
Yes. The app UI comes in 13 languages: English, Arabic, Persian, Simplified Chinese, Traditional Chinese, Japanese, Korean, Spanish, Portuguese, Russian, Indonesian, Turkish and Vietnamese. It follows your system language (English when your system language isn't one of them), and can be switched in Settings › Language & appearance › Language. The built-in app and website knowledge is in English, and you can talk to Claire in your own language.

**App 有哪些语言？**
界面有简体中文、繁體中文、英文和其他多种语言，完整列表在 设置 › 语言与外观 › 语言 里；默认跟随系统语言（系统语言不在其中时用英文），也可以在那里切换。内置的 App、网站知识用中文写成，不影响用别的语言和 Mika 说话。

**Where does my data go?**
There is no Claire server: what you say and what's on your screen go only to the model provider you set up. API keys and memories are stored encrypted on the phone; conversations and run records stay on the device. See the [disclaimer and data privacy](disclaimer.md).
