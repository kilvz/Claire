# FAQ

The README keeps only the most common questions; this page has all of them. For specific errors at each step of phone-control setup, see [Troubleshooting](setup-guide.md#troubleshooting) in the setup guide.

## Installing and getting started

**Do I need to pair wireless debugging if I only want to chat, browse and work with files?**
No. Pairing wireless debugging is only needed to operate phone apps. Chat, the built-in browser and working with files in the sandbox work as soon as the app is installed and a model is added, on Android 11 as well.

**I just want to chat, surf the Internet, and process files. Do I also need to pair for wireless debugging? **
Need not. Paired wireless debugging is only for operating the mobile app; it only chats, uses the built-in browser, and processes files in the sandbox. Once installed and connected to the model, it can be used. Android 10 and 11 are also available (the sandbox requires an arm64 phone).

**Why recommend Android 14? Can the old system be used? **
Claire operates the App on a separate background screen. Starting from Android 12, you can use the mobile phone's operating capabilities; operating the background screen on Android 12 and 13 may affect the focus of the main screen. Starting from Android 14, the background screen has its own focus, which does not affect your typing on the home screen, so it is more recommended. Just use web, sandbox and chat, and it also works on Android 10 and 11.

**Not sure if your mobile phone will work? **
Settings › Phone control › Compatibility self-check; it runs in a minute, and you can send the result back to us with one tap using the [device report](https://github.com/kilvz/Claire/issues/new?template=device-report.yml).

**Blocked by Google Play Protect or Samsung during installation, with a "may be harmful" / "suspected malicious app" warning and only an "OK" button?**
This is the system blocking apps "installed from a web page, chat app or file manager"; it does not mean Claire contains malicious code. Claire needs sensitive permissions such as accessibility and notification reading to operate the phone, and Google's anti-fraud protection in some countries and regions, as well as Samsung's "Auto Blocker", will directly block sideloaded apps that request these permissions, without even offering "Install anyway". You can install it like this:
- First confirm the APK comes from this repository's [GitHub Releases](https://github.com/kilvz/Claire/releases).
- Samsung: Settings › Security and privacy › Auto Blocker; turn it off before installing, and you can turn it back on once installed.
- Install from a computer: enable USB debugging on the phone, connect it to the computer, then run `adb install Claire-xxx.apk`. Installing from a computer is outside this kind of interception (on Samsung you must first turn off "Auto Blocker", which also blocks USB commands).

## Phone control

**Wireless debugging turned itself off?**
Stock Android turns off wireless debugging when Wi-Fi disconnects or the phone reboots. "Turn on Wireless debugging automatically" under "Recovery & repair" in Settings is on by default: when needed, Claire turns it on and reconnects (this requires allowing Claire to modify system settings). The first time on a given Wi-Fi network, the system asks for permission; turn it on manually once and check "Always allow on this network". If it still cannot connect, go back to the "Set up phone control" wizard in Settings and pair again.

**Wireless debugging turned off by itself? **
Stock Android turns off wireless debugging when Wi-Fi disconnects or the phone reboots. When needed, Claire turns it on itself and reconnects (this requires you to allow Claire to modify system settings). The first time on a given Wi-Fi network, the system asks for permission; turn it on manually once and check "Always allow on this network". If it still cannot connect, go back to the "Set up phone control" wizard in Settings and pair again.

**The accessibility service got turned off?**
The system sometimes stops accessibility services (e.g. after the process is cleaned up). "Turn on accessibility for me" is on by default, so Claire turns it back on itself; if that fails, the Settings page prompts you to turn it on manually.

**Some app screens cannot be read or captured?**
The system sometimes stops the accessibility service (e.g. after the process is cleaned up). Claire turns it back on itself; if that fails, the Settings page prompts you to turn it on manually. Turning it off yourself in system settings doesn't count: Claire records that you turned it off and will not turn it back on automatically (so that temporarily using banking or payment apps won't be detected); turn it on once yourself and automatic repair resumes.

**Can scheduled tasks and remote tasks be automatically run when the screen is locked? **
Available from Android 13: in Settings › Phone control, under "When screen is off and locked", turn on "Wake screen and unlock" (on by default; Claire's own tasks, scheduled tasks, chat apps and tasks handed over from a computer all share this one switch), and save the lock screen PIN or password on the same row; when the time comes, Claire wakes the screen, unlocks it and then operates. On Android 12 the system does not give the background screen a "trusted" identity, and Claire cannot enter a PIN or password on the lock screen either, so a phone with a lock screen password cannot run automatically while locked; the Settings page states this directly and does not let you save credentials that won't be used; phone steps wait for you to unlock manually before proceeding, while reminder, web and sandbox steps are unaffected. Phones with swipe unlock or no lock screen are not subject to this limit. Pattern lock cannot be unlocked automatically on any version at present.

**Some App pages cannot be read or intercepted? **
Screenshots are prohibited on some pages (such as payment, password input), Claire cannot see the screen, and will not recognize the words on it. This type of page requires you to take over the processing and return it to Claire after processing.

**When using Claire to operate WeChat, does WeChat prompt a security risk? **
WeChat has its own risk control. When automatic operations are detected, it may prompt security risks or even restrict login. When using Claire to operate WeChat, control the frequency and do not perform a large number of operations continuously in a short period of time; use the main account and important accounts used daily with caution. When prompted, stop the automatic operation and follow the prompts on the WeChat page.

**Only one side of the AI ​​call can hear it? **
Built-in features such as automatic call recording and AI call assistants grab the call audio first, so Claire can only hear or only speak in one direction. Turn them off and try again. On Xiaomi, Redmi and POCO phones: in the system "Phone" settings, turn off automatic recording under "Call recording", and turn off "Xiao Ai Calls" (AI call assistant). When you report abnormal audio after a call, an extra "Phone call audio" step appears in the preparation checklist at the top of the AI call page, and the same hint also appears on that page and in call records suspected to be one-way.

## Model

**Can I use Claire without an API key?**
Yes, sign in with a ChatGPT (Plus / Pro), xAI / Grok, OpenCode Go or OpenRouter account; see [Models and sign-in](models.md#sign-in-with-an-account-no-key-needed).

**Can I use it without an API key?**
You can sign in with a ChatGPT (Go / Plus / Pro / Business), xAI / Grok or OpenRouter account; see [Models and sign-in](models.md#add-a-model).

**Can I hand tasks to Claire from my computer?**
Yes. AI tools on your computer can use either CLI + Skill or MCP; normally you pick one. See [Use Claire from a computer](computer.md).

## Language

**Is the app in English?**
Yes. The app UI comes in 13 languages: English, Arabic, Persian, Simplified Chinese, Traditional Chinese, Japanese, Korean, Spanish, Portuguese, Russian, Indonesian, Turkish and Vietnamese. It follows your system language (English when your system language isn't one of them), and can be switched in Settings › Language & appearance › Language. The built-in app and website knowledge is in English, and you can talk to Claire in your own language.

**What languages is the App available in? **
The interface is available in Simplified Chinese, Traditional Chinese, English and other languages. The complete list is in Settings › Language and Appearance › Language. It follows the system language by default (English is used when the system language is not among them), and you can also switch there. The built-in app and website knowledge are written in Chinese, which does not affect talking to Claire in other languages.

## Privacy

**Where is my data sent?**
There is no Claire server: your words and screen content are sent only to the model provider you configured yourself; the API key is stored encrypted on the phone, and memory, conversations and run records exist only on this device. See [Disclaimer and data privacy](disclaimer.md).
