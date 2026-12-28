# Models and sign-in

Claire doesn't come with a model; it uses a model provider you choose. Enter an API key, or sign in with an account. The main model must support tool calling.

## Add a model

Open "Models" in Settings (the app also walks you through this on first launch). Presets for many common providers are built in; the list is under "Supported model providers" in the [README](../README.md). For any other provider pick Custom, which takes any OpenAI-compatible, Anthropic, Gemini or OpenAI Responses endpoint.

Open "Models" in Settings (the app also walks you through this on first launch). Presets for many common providers are built in; the list is under "Supported model providers" in the [README](readme/README.zh-CN.md). For any other provider use "Custom endpoint" above the catalog; OpenAI-compatible, Anthropic, Gemini and OpenAI Responses endpoints can all be connected.

1. Add a provider: tap one in the catalog, or tap "Local models" / "Custom endpoint" (enter the endpoint URL) below the filters, then fill in the API Key on the key page. For local models (Ollama, LM Studio) the address is prefilled with the default port; change it to that machine's address, and the key can be left blank; for Cloudflare Workers AI enter the Account ID instead of the address.
2. Tap "Test and save"; Claire reads and saves the provider's model list. When there is no main model yet (first setup, connecting the first provider), it also has the recommended model (or the one whose model name you typed in) try a tool call once, and only sets it as the main model if it passes; if it fails, the provider is still saved, the reason is explained, and "Choose main model" is offered. When the provider doesn't offer a model list (or the list is empty), Claire uses its built-in list for that provider; if the built-in list doesn't have it either, you can type the model ID from the docs. At the top of the key page are this provider's several addresses (e.g. "Zhipu / Zhipu Coding Plan") and "Custom address" (for local models, Ollama and LM Studio); below, one card lists in order the endpoint URL, API Key, and account note (for a custom endpoint, first choose the endpoint type, and the account note becomes a name); while testing it writes step by step how many models were read and which one is being tried as the main model; after saving, the same page lists all the models obtained (chat-capable ones and other uses listed separately); tap "Done" to return to the page you opened the catalog from (the provider list, or the main model, fallback model and other selection pages, where the new models are immediately selectable); "Save without testing" only appears when the test failed. Later, when choosing a main model, Claire first has the selected model try a tool call once and only switches if it passes; if it fails, the original main model stays; one that is already the main model is not tested again; switching back to main model from "Read aloud only" tests again. Vision, lightweight and fallback models chosen from the list are not test-called; a typed-in model name (for any use, any fallback, including one typed in under "Used as" in the provider details) is test-called once before taking effect, and for a vision model merely replying counts as passing; choosing a fallback for the main model from a provider saved by skipping the test also test-calls first. Setting a model group as the main model, or automatically choosing the main model when signing in with an account, does not test-call.
3. The main model must support tool calling. Optional: vision model (understands the interface, finds buttons in images), lightweight model (a cheap and fast one is enough, handles small jobs such as judging outcomes and extracting memory), speech-to-text (see below).

The model used for reading aloud doesn't need to be marked here: go to "Settings › Models › Read answers aloud" and choose the phone's built-in system text-to-speech, or a model from a connected provider that can read aloud; add the account under "Providers" (see "Speech providers" below). For models that the catalog states can only read aloud and cannot chat, opening "Used as" in the provider details only tells you it cannot chat.

The uses on the Models page are **Main model** (does the work, must support tool calling) and **Vision model** (describes the screen, locates things in images; off by default on a new install, with "Use main model" as an option); **Lightweight model** (judging outcomes, extracting memory, understanding intent and other small jobs, uses the main model by default) works fine without being set, and is grouped under "Advanced settings" on the same page. For how "Test and save" tests exactly, and where the capability tags on the model list come from, see [model configuration details in the contributing guide](../.github/CONTRIBUTING.md#model-configuration-details).

Whether a model can see images: if the provider's model list says so, follow it; if not (many relays and self-hosted services don't say), use the preset default, and custom providers are treated as unable to see images by default. Tap a model in the provider details; at the bottom of the panel there is a "Can see images" switch — your word is final, and you can change it even if the list says otherwise. When the main model can see images, screenshots are attached to it directly, with no separate vision model call; choosing the main model as the vision model (or choosing "Use main model") also counts as saying the main model can see images, and it reverts when you switch away.

## Providers: add in one place, choose by use

All providers are in "Settings › Models › Providers": chat providers, separately connected speech accounts, and search services with a key filled in are all on this page, one row each, stating what this key can be used for (chat, image generation, video, listening, speaking, realtime, search). At the top is "This phone · Free" (the phone's built-in recognition and reading aloud).

Below the "Providers" page is the "Add provider" catalog: search by name at the top, filter by what it can do below (All, Chat, Image, Video, Speech, Search); ones already connected are marked "Connected", and tapping them opens their details. Tap a provider: chat-capable ones open that provider's key page directly; speech-only ones go to the speech account page, search-only ones to the web search page, and video-only ones (Kling) to their own key page in the video page. Below the filters and above the provider list is a row of three small buttons: sign in with an account, local models (Ollama, LM Studio), custom endpoint; when filtering by "Image" only custom endpoint remains (OpenAI-compatible relays can generate images too), and when filtering by video, speech or search this row doesn't appear. While searching this row collapses, and if nothing is found a "Custom endpoint" row is offered below. The selection pages for main model, vision model, lightweight model and fallback models also have "Add provider" at the bottom, which opens the providers page (with the catalog filtered to "Chat") and returns to the selection page after a successful add; on first setup there is no provider yet, so the "Configure models" page shows this catalog directly (no main model card at this point; once one provider is connected the main model is chosen automatically and the card appears below the providers); if you don't want to configure now, tapping "Later" at the bottom also lets you into the app, and when you send a message the conversation will say a model is still missing, and you can connect one later in "Settings › Models". When there is not a single provider, the providers page says a sentence about why to connect one, with "Add provider" below. Some providers need a separate account for certain things (e.g. Volcengine Ark's speech needs the App ID and Token from the Doubao speech console); the catalog notes "needs a separate connection".

The image and video model pages list only providers that can really do that job: whether they can generate images or video comes from the built-in provider table, not guessed from the endpoint type (DeepSeek, which can only chat, won't appear on the image page). Connected providers are grouped one per provider, merging built-in recommendations with the provider's fetched (and refreshable) model catalog for direct selection; when there are many candidates you can search by model name or expand to see the provider's remaining models, and typing a model name manually is demoted to a backup entry (expanded directly when the provider has no selectable list); to the right of the selected row is "Try drawing" (on the video page "Try generating", which really generates a shortest video and is billed by the provider), and the result is written on that button: works, or didn't succeed, with the failure reason written below that row. When none of the providers that can do it are connected, the ones that "can do it but aren't connected yet" are listed, and tapping one goes straight to filling in the key; at the very bottom there is always an "Add provider" row, which opens the catalog filtered to image or video.

| Provider | Image generation (models offered first) | Video |
| --- | --- | --- |
| Qwen · Alibaba Cloud Model Studio | Wan 2.7, Qwen-Image (wan2.7-image, qwen-image-2.0, etc.) | Wan text-to-video, image-to-video (wan2.7-t2v, wan2.7-i2v, etc.) |
| Volcengine Ark | Seedream (doubao-seedream-5-5-261028) | Seedance |
| Zhipu | glm-image, cogview-4, cogview-3-flash | CogVideoX (cogvideox-3, cogvideox-flash) |
| SiliconFlow | Qwen-Image, Kolors, Qwen-Image-Edit | Wan (Wan-AI/Wan2.2-T2V-A14B, etc., 720P) |
| MiniMax | image-01 | Hailuo (MiniMax-Hailuo-2.3, etc., 6 or 10 seconds) |
| OpenAI | gpt-image-1 | Sora |
| Google Gemini | gemini-2.5-flash-image | — |
| xAI | grok-imagine-image-2.0 | — |
| Kling | — | kling-4.0, kling-4.0-flash (enter the address `https://api-singapore.klingai.com` and the API Key from the Kling console on the video page) |

Image and video generation both use the chat key, and only official addresses are accepted: plan addresses (Bailian Token Plan, Volcengine Ark Coding / Agent Plan, Zhipu Coding Plan) can only chat and are not listed under image or video. Relays and self-hosted image services are connected with "Custom endpoint" above the catalog (OpenAI-compatible relays can generate images too). Kling, which only does video, has its own key page in the video page (tap it in the catalog, or in "can do it but not connected yet" on the video page); once saved, its first model is selected. Services added separately on the image or video page before are still listed as a group, selectable and deletable.

## Check task cost

With the official DeepSeek API, after a task ends open its task details and you can see "Cost" under "More details" — an estimate in RMB, without opening anything else. Other providers can't be priced, so this row isn't shown. Claire calculates from the official price list and the model usage recorded for this run, and shows a peak/off-peak price range for possible peak hours on weekdays. When some requests can't be estimated, "Partial" is marked next to the amount. Actual charges are subject to the DeepSeek bill.

## Jev decision model (optional)

Configure separately in "Settings › Models › Advanced settings › Decision model · Jev"; off by default, and it doesn't change the choice of main model, vision model or lightweight model.

| Provider | Complete request URL | Default model ID |
|---|---|---|
| TypeSafe | `https://api.typesafe.ai/v1/systemone` | `jev-1.14.0` |
| OpenRouter | `https://openrouter.ai/api/v1/systemone` | `typesafe/jev-1.14` |
| Alibaba Cloud Model Studio Token Plan | `https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1/systemone` | `decision-model` |
| Custom | Enter the full System One-compatible endpoint URL | Fill in per provider |

When the phone has no usable built-in recognition and you do not want a provider's speech model, download an offline voice pack: recognition runs on the phone, push-to-talk works without a network, the audio never leaves the phone, and it uses no quota.

Once enabled, Jev is used for historical route selection when experience replay is on, and sends the request, candidate route templates, and parameters extracted from the original words. The API Key and configuration are stored encrypted on the phone. The main model still handles planning, text generation and tool calling; Jev doesn't operate the phone directly and doesn't replace the confirmation gate.

When there is no suitable candidate, parameters can't be uniquely extracted, probability is insufficient, or the endpoint errors or times out, it falls back to the original model flow. When Jev explicitly chooses not to reuse a route, replay is skipped and the main model continues planning. After turning it off and saving, new tasks no longer call Jev; tasks already started use the configuration at startup. The usage page records these requests by model name; `jev_route` in the run record indicates whether the decision was adopted, replay was skipped, or it fell back. This version doesn't hook into images, Box localization, step-by-step UI action selection, or memory generation.

At the top of "Add provider" is the group "Sign in with an account · no key needed". Tap one to read what happens, sign in in the browser, and come back to Claire to see the account and its models; you can set one as the main model right there.

The recognition model for push-to-talk is chosen in "Settings › Models › Speech › Speech input". By default it uses the phone's built-in speech recognition, which shows text as you speak and costs nothing. If the phone doesn't have it or doesn't recognize accurately, you can choose a provider's speech model: it converts to text after you finish speaking and uses your quota; the list only includes names that look like speech models; there is no place to type a model name on this page — for ones not listed, connect them in "Speech services" (see "Speech providers" below). When you choose one, it first tries transcribing a short piece of silence and only selects it if that works; if not, it says why on the spot. If the phone's built-in recognition never responds after you hold the button, Claire prompts you to choose one here, and won't switch to a paid model on its own.

This page looks the same as the image and video model pages: at the top "None"; the "This phone" group is system recognition and downloaded voice packs, each stating whether it shows text as you speak or after you finish, whether it needs a network, and which languages it can hear, with a final "Voice packs" row to download and delete; connected providers with speech-to-text models are grouped one per provider; to the right of the selected row is "Say something", and after speaking the button says "Works" or "Didn't work", with what was heard or the failure reason written below that row; at the bottom "Add provider" opens the catalog filtered to speech. Which one to switch to on error (the fallback chain) is in "Settings › Models › Advanced settings › Fallback models".

Signing out only clears the sign-in on this phone.

## Check current allowance

- **Where**: "Settings › Models › Speech › Speech input › Voice packs". One row per voice pack, stating the languages it can recognize and its size (downloaded ones say "Downloaded"), with one button on the right: download, cancel (with progress), delete; when there is a new version it's "Update" and "Delete", and when the file is corrupt it's "Download again". The one recommended for your UI language is listed first and marked "Recommended". Only 64-bit ARM (arm64) phones are supported; other phones don't show this row. Only downloaded voice packs appear under "This phone" in speech input.
- **Download**: tap "Download". Sources in order are the GitHub mirror you set in "About" (when enabled), Claire's release page, and the model's original repository (HuggingFace, pinned version); it goes through "Settings › Advanced › Network proxy". On mobile data or hotspot it asks first and states the size. You can cancel at any time and download later. If the download fails the button becomes "Retry"; if GitHub is unreachable, open "Download via mirror" at the bottom of the page and try again.
- **Every file must match the size and checksum built into the app** before it is installed.
- **How much space**: SenseVoice Small about 240 MB, Dolphin Base about 104 MB, Whisper Base about 161 MB, Whisper Small about 375 MB; leave about 50 MB of extra free space before downloading. Voice packs are not included in backups; after switching phones or restoring from a backup you need to download them again — your previous choice is kept and marked "Needs download", and works as soon as it's downloaded.
- **How it gets used**: when speech-to-text is set to "Auto", the phone's built-in recognition is still used if it works; only when it can't be used does it use an installed voice pack, first the one recommended for this recognition language, and if none, any installed one. You can also select it directly under "This phone", or put it last in the speech input fallback chain under "Fallback models", so it takes over when a cloud model can't be reached. Offline recognition shows text after you finish speaking, not as you speak.
- **How it's used in calls**: in-app calls and the "listening" side of AI phone calls can also use voice packs, but only ones that keep up with a call (ones that output a whole sentence at a time like SenseVoice and Dolphin); word-by-word ones like Whisper are too slow, can't be used for calls, and aren't in the call list. When a voice pack is at the head of the chain, the cloud recognition selected in speech input comes after it: if loading on the device fails, or a sentence doesn't produce text in time, that sentence goes to the cloud instead and the call isn't dropped.
- **Traditional Chinese**: when Traditional Chinese is selected, the recognized characters are currently Simplified.
- Deleting a voice pack asks first; if speech input currently has it selected, it goes back to "Auto" (use system recognition if it works, otherwise another voice pack).

## Speech providers

Accounts for the models used by speech input, reading answers aloud, and voice calls are all added in "Settings › Models › Providers" (tapping a separately connected speech account opens the original speech services page). Fill in the key once per provider, and its recognition, synthesis and realtime models all become selectable.

- **This phone · Free**: the phone's built-in speech recognition and system reading aloud (TTS); nothing to fill in.
- **From chat accounts**: chat providers already added under "Models" whose key is the same as a speech provider's automatically have their speech models listed in this group, marked "Automatic"; selecting one borrows the chat account's key directly, with nothing to fill in again. Ones whose keys aren't shared aren't listed: Volcengine Ark (text) keys and Doubao speech console keys are two different sets, Zhipu Coding Plan keys don't include speech, and Alibaba Cloud Model Studio Token Plan can only be used for one-shot recognition.
- **Built in, works once you fill in the key**:

| Provider | What it can do | What to fill in |
| --- | --- | --- |
| Alibaba Cloud Model Studio | Recognition (including text as you speak), reading aloud | API Key, region (Beijing / Singapore), workspace (optional) |
| Volcengine | Doubao recognition (text as you speak), Doubao reading aloud, Doubao realtime calls | API Key, or App ID plus Access Token |
| MiniMax | Reading aloud | API Key, region |
| SiliconFlow | Recognition, reading aloud | API Key |
| Zhipu | Recognition, reading aloud | API Key |
| Xiaomi MiMo | Reading aloud | API Key |
| Tencent Cloud | Recognition (including 8k phone-call audio), reading aloud | SecretId, SecretKey |
| iFlytek | Recognition, reading aloud | App ID, API Key, APISecret |
| OpenAI | Recognition, reading aloud, realtime calls | API Key |
| Google Gemini | Recognition, reading aloud, realtime calls | API Key |
| Azure Speech | Recognition, reading aloud | API Key, region (e.g. eastasia) |
| ElevenLabs | Recognition, reading aloud | API Key |
| Deepgram | Recognition, reading aloud | API Key |
| Groq | Recognition, reading aloud | API Key |

- Most providers can fetch a full model list; for those that can't, the built-in models are used, and you can also type a model name.
- **Advanced**: "OpenAI-compatible service" takes an address and key and can be used for recognition, reading aloud and realtime speech; "Self-hosted recognition service" is a streaming recognition service deployed in your own network — just an address, no account needed; there is also "Custom".

DeepSeek, Kimi, and SiliconFlow show the account balance. OpenRouter shows how much the current key can still spend. Tap the row to see the account balance on OpenRouter. For providers such as ChatGPT, **Manage usage** opens the official site. Tap **Refresh** to check current allowances again.

Tap "Sign in with an account" above the "Add provider" catalog; the panel that pops up shows the three that support sign-in. Tap one to read the explanation first, then sign in in the browser; after signing in, come back to Claire to see the account and available models, and you can set one as the main model directly.

- **ChatGPT** (Go, Plus, Pro or Business, using your plan's quota; for Business, a workspace admin must allow using the plan in other apps under Admin console › External access. To switch accounts or workspaces, sign out first and then sign in): tap "Continue with ChatGPT" and sign in in the browser.
- **xAI / Grok** (SuperGrok or X Premium+ subscription): the browser opens xAI's confirmation page; check the short code shown on the phone and approve. This sign-in borrows the public login entry of xAI's official command-line tool; it isn't opened by xAI specifically for Claire, and xAI may restrict this usage; some subscription tiers still can't make calls after signing in (403), in which case use an xAI API Key instead.
- **OpenRouter**: OpenRouter's official authorization for third-party apps. After you approve, OpenRouter gives Claire a key that belongs to you (named Claire), and usage is deducted from your OpenRouter balance; if you don't want it anymore, delete it on OpenRouter's Keys page.

If you just want to change the intensity of a certain conversation, click "+" > "Thinking Level" in the conversation (only available if the current main model has a gear). It only affects the next mission of this conversation; selecting "Default" will follow the thinking intensity of the main model in the settings. "Change Model" on the same panel allows you to select the main model separately for this dialogue.

## Check balance and usage

Open this conversation's usage panel in the conversation; the "Current model" section shows the main model used by this conversation and its provider's balance: DeepSeek, Kimi and SiliconFlow show the account balance, OpenRouter shows how much the current key can still spend; other providers' balances can't be checked, so look on their official sites. For those signed in with ChatGPT or xAI accounts, tap "Manage usage" in the provider details to open the official page.

Historical token usage recorded on this phone is in **Settings › Models › Token usage**, viewable by date.

Open **Context and compaction** under a role in **Settings › Models**. Leave the window blank to use the selected model’s window. Leave the trigger blank for automatic compaction, or enter an absolute token count. The trigger counts the whole request, including the system prompt, tools, and messages. A window of 1,000,000 tokens has an automatic trigger of 967,000. Enter 600,000 to compact earlier. Use digits only in the fields. The dialog shows the allowed range and effective values. After compaction, the request can grow by a margin before it triggers again.

Models using ChatGPT sign-in, xAI sign-in or the Responses endpoint can have their "Thinking level" adjusted per use in "Settings › Models › Advanced settings"; models on OpenAI-compatible, Anthropic Messages or Gemini endpoints can also be adjusted when the provider states this model's levels in its model list. By default the provider's default is used; choosing "Use main model" also follows its level, while explicitly choosing the same model allows setting it separately. Levels prefer the list reported by the provider (Anthropic's model list states which levels each model supports; models that can only think by budget have no levels); when nothing is reported, only the Responses family offers manual options, and actual support is subject to the server — OpenAI-compatible, Anthropic and Gemini are not guessed. Higher levels are usually slower and consume more tokens.

## Models on your own computer or LAN

When adding a provider choose "Custom"; the base URL may start with `http://`, e.g. `http://192.168.1.10:11434/v1` (with the phone on the same Wi-Fi). Local and LAN addresses show no warning; an unencrypted address outside your LAN shows a short warning, since your API key and chats could be seen by others on the network. Use `https://` when you can.

## Network proxy

If you do not want to use a global VPN and need a proxy to reach the model service, enter an address under "Settings › Advanced › Network Proxy": `http://host:port` or `socks5://host:port` (`socks5h` is also accepted, with the domain resolved by the proxy). When the proxy needs an account, write `http://user:password@host:port`. The address is stored encrypted on the phone; the settings page shows only the protocol, host and port.

In "Settings › Models › Advanced settings", turn on "Context and compression" per use. When the window is left blank, the selected model's window is used; when the compression trigger point is left blank, it is calculated automatically; you can also fill in the token counts separately. The trigger point is counted against the whole request, including the system prompt, tool definitions and messages. For example, with the window set to 1,000,000, the automatic trigger point is 967,000, or you can enter 600,000 manually to compress earlier. Enter digits only. The interface shows the allowed range and the actual effective value; after compression, a margin is left before it triggers again.

## Automatic rotation of multiple API Keys

The same service provider can fill in multiple Keys: separate them with commas, semicolons or newlines in the API Key input box, or click "Add API Key" in the service provider details.

When adding a provider, choose "Local models" or "Custom endpoint"; the endpoint URL may also start with `http://`, for example `http://192.168.1.10:11434/v1` (the phone and that computer are on the same Wi-Fi). Local and LAN addresses get no warning; an address that is neither encrypted nor on the LAN gets a reminder: the API Key and conversation content may be seen by others on the same network, so use `https://` if you can.

## Backup model

Under the usage card of "Settings › Model", you can add backup models for the main model and other purposes, arrange them in order, and take over when the main model cannot be used.

- Goes through this proxy: model calls (conversation, speech-to-text, connection test), listing models, querying provider quota, exchanging tokens when signing in with an account, downloading updates in the app, the built-in browser, and commands in the "Runtime environment" (when networking is allowed there).
- Always direct: this phone and addresses on the LAN (localhost, 127.x, 10.x, 172.16–31.x, 192.168.x, 100.64–127.x, names ending in `.local` or `.lan`, machine names without dots), so local models such as Ollama and LM Studio are unaffected.
- If the proxy cannot be reached, or the proxy rejects the username and password, the error says directly that the problem is the proxy, not that the key or model is wrong.
- A proxy starting with `https://` (which first establishes an encrypted connection to the proxy itself) is only used by commands in the "Runtime environment"; Claire's own connections still go direct. To route everything through the proxy, use `http://` or `socks5://`.
- The built-in browser only goes through the proxy if the phone's WebView supports setting a proxy separately; the browser cannot use a SOCKS proxy with a username and password. In both cases the line in the settings page states that the browser connects directly.

## ChatGPT prompts that the workspace does not have permission to access after changing accounts

You can add multiple API keys for any provider by separating them with newlines, commas, or semicolons in the API key field, or using the "Add API Key" button under the provider's details page.

- **Round-robin load balancing**: When multiple healthy keys are active, Claire rotates requests evenly across the pool, multiplying your rate limit and token throughput.
- When a key is rejected, this request is resent with the next key, trying each key at most once. A key that gets `429` (rate limited) cools down for a while (following the provider's `Retry-After`, or 60 seconds if none is given) and automatically returns to rotation when the cooldown ends; a key that gets `401` or `403` (invalid or blocked key) is marked unavailable and shows as "Rejected" in the provider details. Once the problem is resolved, tap "Re-enable" to bring it back into rotation, or remove it and add it again. When no key is available, subsequent requests are all sent with the first key; as soon as one of them succeeds, that key automatically becomes available again and returns to rotation; other rejected keys still need a manual tap on "Re-enable".
- **Auto-unfreeze**: Once a key's cooldown period ends, it automatically returns to active rotation.

## Multi-model waterfall and fallback

In "Settings › Models › Advanced settings › Backup models" you can add backup models for the main model and other purposes, arrange them in order, and have them take over when the main model cannot be used.

- Claire supports configuring secondary and tertiary fallback models under each role.
- Once a task switches to a fallback, all remaining steps of that task use it; the next task starts again from the primary model. When the primary model is still in rate-limit cooldown, it does not necessarily wait for it first: if the wait would be more than 5 seconds while the later fallbacks would wait at most 5 seconds, it asks the fallback first; if the fallback does not answer, it goes back and waits for the primary model's cooldown to finish, then asks it.
- Once primary keys recover from their cooldown, subsequent tasks automatically ascend back to your primary model.

## Model groups

Put several models (which may come from different providers) into one group; wherever you choose the main model, vision model or light model, the group is listed alongside individual models, so you can select the group directly.

- **Where to create it**: "Model groups" under "Settings › Models › Advanced settings". When creating one, enter a name (for example "Primary + Backup"), choose a strategy and add members; members can be moved up or down to set priority, disabled individually, given their own context setting, or removed.
- **Strategies**:
  - Switch in order (default): use the next one only when the previous one fails.
  - Rotate per conversation: each new conversation is assigned to one member and then stays on it.
  - Fastest recently: prefer the member with better recent success rate and latency.
- **Pin one model per conversation**: on by default; switch only on failure, to avoid changing the prefix frequently and to protect the cache.
- **How it switches on failure**: when a member hits rate limiting, a server error, a network error, an invalid key, exhausted quota, an unavailable model, unsupported tools or an expired sign-in, the request is first retried on the same model, then moved to the next member in the group; content rejection, an over-long context or a malformed request does not trigger a switch. The group only sends the request to another provider after a failure; it never sends the same request to several providers in parallel. If every member fails and this role also has backup models configured, the request is handed to the backup models.
- **Requirements**: the main model group may contain only models that support tool calling; a vision group must contain at least one model that can see images.
- **Privacy**: when a member fails, this request (including screenshots) may be sent to another provider in the group.
- After a group is deleted, roles that used it fall back to unselected, none, or the main model.

## ChatGPT reports a workspace access error after switching accounts

If the browser says the app is only available to members of its workspace and shows `3p_login_workspace_scope_denied`, first check that you selected the ChatGPT account and workspace originally used to authorize it. The error means the current sign-in does not meet the app registration's workspace scope; it does not by itself establish a wrong password or exhausted plan usage.

Signing out of ChatGPT in Claire forgets the registered `client_id` and registers again on the next sign-in, so you can switch accounts or workspaces. If you see this message, first sign out in Claire, then sign in again with the account/workspace you want to use; if you are still rejected, you can re-establish the connection:

1. Return to Claire and cancel any pending sign-in.
2. Note your main, vision and light model selections.
3. Open **Settings › Models › ChatGPT** and confirm **Delete this provider** at the bottom. This removes that provider's local credentials, model configurations and registration ID; roles using it need to be selected again. Conversations stay on the phone. You do not need to uninstall Claire or clear all app data.
4. Add ChatGPT again, tap **Continue with ChatGPT**, choose the intended account and workspace in the browser, complete authorization, and return to Claire.
5. Select the models for your roles again and send a short request to verify inference. A model list confirms sign-in and model listing, not a successful inference request.

This is for switching accounts or workspaces, not bypassing workspace access controls. If a fresh connection is still denied, check that the account has access to the workspace or contact its administrator. Include the error code and Claire version when reporting it, and redact email addresses, authorization codes and tokens.
