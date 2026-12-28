# Developer docs

For people who want to read or change the code, or add knowledge. For building and opening PRs, read the [contributing guide](../../.github/CONTRIBUTING.md) first. User docs are [one level up](../README.md).

The developer docs are in English.

## Read first

| Doc | What it covers |
| --- | --- |
| [architecture.md](architecture.md) | The overall structure as the code stands, with class names and file paths: main loop, tools, phone control, browser, sandbox, computer access, knowledge and skills |
| [roadmap.md](roadmap.md) | Done, next, known issues and deferred items |
| [capabilities.md](capabilities.md) | Capability modules (split out of section 6 of architecture): phone, web, sandbox, image viewing, video, subtasks, computer connection |
| [ui.md](ui.md) | UI and visibility (split out of section 15): themes, navigation, conversation page, floating capsule, diagnostics, UI language, etc. |
| [voice-input.md](voice-input.md) | Voice input (split out of section 16): voice catalog, engine selection, on-device offline recognition |
| [calls.md](calls.md) | AI phone calls and voice calls (split out of section 19) |

## Writing knowledge and skills

| Doc | What it covers |
| --- | --- |
| [knowledge-format.md](knowledge-format.md) | Format of built-in app knowledge (`APP.md`), website knowledge (`SITE.md`) and skills (`SKILL.md`) |
| [skill-scripts.md](skill-scripts.md) | Where scripts that come with knowledge and skills go, and how they run in the sandbox |

## Topic description

| Doc | What it covers |
| --- | --- |
| [phone-data.md](phone-data.md) | Direct reading and writing of mobile phone data: SMS, calls, contacts, calendar, health, settings, switches, App management, notifications, system sounds |
| [main-screen.md](main-screen.md) | Take over the App on the user's screen and put it back on the user's screen after finishing |
| [app-access.md](app-access.md) | Application access rules, active sharing authorization and restriction boundaries of standard mobile tools |
| [foldables.md](foldables.md) | Folding screen layout rules, hinge avoidance, state continuity and equipment acceptance |
| [persona.md](persona.md) | Personality (nameable custom instructions): prompt word location, storage, dialogue binding and safety boundaries |
| [account-signin.md](account-signin.md) | The design of logging in to the model service provider with an account (without filling in the Key), and the parts that are clearly not to be done |
| [chatgpt-signin-check.md](chatgpt-signin-check.md) | Before using the mobile phone, use the same set of App codes on the computer to go through "Log in with ChatGPT" |
| [remote-mcp.md](remote-mcp.md) | Deployment, phone authentication and disconnection semantics of self-hosted remote CLI/MCP; [English deployment instructions](../../companions/relay/README.md) |
| [teach-mika.md](teach-mika.md) | Manual demonstration on how to harvest the knowledge-based skills to be confirmed |
| [anywhere.md](anywhere.md) | Mobile endpoint for read-only web console: Contracts for conversation and runtime, security boundaries, known limitations, and validation; see [CONSOLE.md](../../companions/relay/CONSOLE.md) for gateway side (English) |
| [assistant.md](assistant.md) | Default digital assistant: long press the power button to call, the screen handed over by the system, the impact of sending and voice recognition shared with the capsule |
| [capsule-controls.md](capsule-controls.md) | Suspended capsule: edge semicircle, quick setting tile, full screen automatic hiding, fan-shaped entrance and small screen zoom of the dialogue page |
| [model-groups.md](model-groups.md) | Model group: multiple models for one purpose, select according to strategy, and replace with the next one if it fails |
| [doubao-asr.md](doubao-asr.md) | Doubao streaming speech recognition: credential configuration, real-time recognition path and cost boundary |
| [live-asr.md](live-asr.md) | Qianwen real-time speech recognition: how to deploy self-built recognition services and connect to Alibaba Cloud Bailian |
| [wechat-images.md](wechat-images.md) | Send and receive pictures in personal WeChat private chat channel |
| [adb-logs.md](adb-logs.md) | Use the Claire Logs inspection package to read the complete run log on a USB-connected phone |
| [release.md](release.md) | Release: change version number, issue signature package, publish to GitHub; release key, key replacement certificate and backup |

## Record

A one-time record left by date, which describes the situation at that time and is not updated with the code.

| Documentation | What to say |
| --- | --- |
| [remote-device-access-check.md](remote-device-access-check.md) | Verification record of remote screen lighting and unlocking (2026-10-31) |
| [flashphone-v1.1.6-v1.1.12.md](flashphone-v1.1.6-v1.1.12.md) | Transplanted FlashPhone v1.1.6–v1.1.13 call change record (English) |
| [triage-2026-11-18.md](triage-2026-11-18.md) | Remote issue analysis (2026-11-18) |
| [triage-2026-11-29.md](triage-2026-11-29.md) | open issue triage (2026-11-29) |
| [miniapps-acceptance-2026-12-01.md](miniapps-acceptance-2026-12-01.md) | Small application acceptance (2026-12-01) |

## Developer docs elsewhere in the repo

- [QX0ZQ](../../eval/README.md): real phone review.
- [QX0ZQ](../experience/README.md): Project experience, what are the signals, mechanisms, and verification levels for each of the types of problems that have been investigated.
- [QX0ZQ](../../tools/sandbox/README.md): Reconstruction of sandbox native programs and built-in running environment.

Development documents are currently only available in Chinese except for knowledge format.
