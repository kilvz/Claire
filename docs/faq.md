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
Settings › Advanced › Recovery and Repair › Compatibility self-check, it runs in one minute, and the results can be fed back to us with [Device Report](https://github.com/wangzan101/Mika/issues/new?template=device-report.yml) with one click.

## Phone control

**Wireless debugging turned itself off?**
Stock Android turns off wireless debugging when Wi-Fi disconnects or the phone reboots. "Turn on Wireless debugging automatically" under "Recovery & repair" in Settings is on by default: when needed, Claire turns it on and reconnects (this requires allowing Claire to modify system settings). The first time on a given Wi-Fi network, the system asks for permission; turn it on manually once and check "Always allow on this network". If it still cannot connect, go back to the "Set up phone control" wizard in Settings and pair again.

**Wireless debugging turned off by itself? **
The original version of Android will turn off wireless debugging after Wi-Fi is disconnected and the phone is restarted. "Automatically turn on wireless debugging" in Settings › Advanced › Recovery and Repair is turned on by default: Mika will turn it on and then connect when needed (you must allow Mika to modify system settings). The first time you are on a certain Wi-Fi, the system will ask whether to allow it. Please open it manually and check "Always allow this network". If you still can't connect, go back to the "Set up phone operations" wizard in settings and re-pair.

**The accessibility service got turned off?**
The system sometimes stops accessibility services (e.g. after the process is cleaned up). "Turn on accessibility for me" is on by default, so Claire turns it back on itself; if that fails, the Settings page prompts you to turn it on manually.

**Some app screens cannot be read or captured?**
Some screens (e.g. payment or password entry) block screenshots, so Claire cannot see them and will not try to read text on them. You need to take over on those screens and hand back to Claire when done.

**Can scheduled tasks and remote tasks be automatically run when the screen is locked? **
Starting from Android 13, you can: Turn on "Run local tasks when the screen is locked" in Settings > Task Run (for remote tasks, turn on "Allow remote screen lighting and unlocking" in "Connect to Computer"), save the lock screen PIN or password, and Mika will turn on the screen, unlock and operate again. The system on Android 12 does not give the background screen a "trusted" identity, and Mika cannot enter a PIN or password on the lock screen, so a phone with a lock screen password cannot run automatically when the screen is locked. The settings page will directly state that it will not allow you to save unused credentials; the phone steps will wait until you manually unlock them, and reminders, web pages, and sandbox steps will not be affected. Mobile phones that slide to unlock or do not have a lock screen are not subject to this restriction. Pattern lock currently cannot be automatically unlocked on all versions.

**Some App pages cannot be read or intercepted? **
Screenshots are prohibited on some pages (such as payment, password input), Mika cannot see the screen, and will not recognize the words on it. This type of page requires you to take over the processing and return it to Mika after processing.

**When using Mika to operate WeChat, does WeChat prompt a security risk? **
WeChat has its own risk control. When automatic operations are detected, it may prompt security risks or even restrict login. When using Mika to operate WeChat, control the frequency and do not perform a large number of operations continuously in a short period of time; use the main account and important accounts used daily with caution. When prompted, stop the automatic operation and follow the prompts on the WeChat page.

**Only one side of the AI ​​call can hear it? **
Functions such as automatic call recording and AI call assistant that come with the phone will first occupy the call audio, so Mika can only hear or speak in one direction. Turn them off and try again. Xiaomi, Redmi, and POCO mobile phones: Turn off automatic recording in "Call Recording" and "Xiaoai Call" (AI call assistant) in the system "Phone" settings. There is also this prompt in Settings › Phone › Mobile phone call audio page and suspected one-way call history.

## Model

**Can I use Claire without an API key?**
Yes, sign in with a ChatGPT (Plus / Pro), xAI / Grok, OpenCode Go or OpenRouter account; see [Models and sign-in](models.md#sign-in-with-an-account-no-key-needed).

## Using it from a computer

**Can I hand tasks to Claire from my computer?**
Yes. AI tools on your computer can use either CLI + Skill or MCP; normally you pick one. See [Use Claire from a computer](computer.md).

## Language

**Is the app in English?**
Yes. The app UI comes in 13 languages: English, Arabic, Persian, Simplified Chinese, Traditional Chinese, Japanese, Korean, Spanish, Portuguese, Russian, Indonesian, Turkish and Vietnamese. It follows your system language (English when your system language isn't one of them), and can be switched in Settings › Language & appearance › Language. The built-in app and website knowledge is in English, and you can talk to Claire in your own language.

**What languages is the App available in? **
The interface is available in Simplified Chinese, Traditional Chinese, English and other languages. The complete list is in Settings › Language and Appearance › Language. It follows the system language by default (English is used when the system language is not among them), and you can also switch there. The built-in app and website knowledge are written in Chinese, which does not affect talking to Mika in other languages.

**Where does my data go?**
There is no Claire server: what you say and what's on your screen go only to the model provider you set up. API keys and memories are stored encrypted on the phone; conversations and run records stay on the device. See the [disclaimer and data privacy](disclaimer.md).
