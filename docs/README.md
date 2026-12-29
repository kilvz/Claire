# Claire documentation

All of Claire's documentation lives here. If you're new, reading the "Getting started" docs in order is enough; look up the rest when you need it.

## Getting started (in order)

| Doc | What it covers | When to read it |
| --- | --- | --- |
| [Models and sign-in](models.md) | Adding a model provider, signing in with an account, reasoning effort, models on your own computer or LAN | First thing after installing |
| [Setting up phone control](setup-guide.md) | Pairing wireless debugging, accessibility, starting from a computer over USB, step by step | When you want Claire to operate phone apps; skip it if you only chat, browse and work with files |
| [Autonomy and asking](modes.md) | Autonomous mode (on by default) and which steps ask you first once it is turned off | Before you start giving it real work |

## Using it

| Doc | What it covers |
| --- | --- |
| [Feature details](features.md) | Details of each item of "what can be done" in the README: background screen, browser, current screen, timing, interruption, memory, sandbox, etc. |
| [FAQ](faq.md) | Questions and answers about installation, mobile phone operation, models, computers, languages, and privacy |
| [For AI assistants: Help users write personality](persona-writing.md) | Personality writing requirements for AI assistants: what can be changed in personality, how to choose options, how to write instructions, and how to deliver them |
| [Disclaimer and Data Privacy](disclaimer.md) | Beta description, use risks, where the data is stored, and who to send it to |
| [Use system-authorized phone folders](granted-folders.md) | After authorizing the folder on the phone, let Claire find, import, read and write files in it |
| [Backup and data](backup-export-import.md) | Export all data to a ZIP, import it on a new install: what is included, what is not, size and version limits |

## Using it from a computer

Start with [Use Claire from a computer](computer.md): pick CLI + Skill or MCP, and USB or Wi-Fi / VPN. Then follow the matching doc below.

| Doc | What it covers |
| --- | --- |
| [Agent quick path](agent-quickstart.md) | Written to the AI ​​​​Agent on the computer: Install Claire according to fixed steps and connect to the mobile phone |
| [CLI/Skill: Install, Upgrade and Uninstall](computer-install.md) | Skill for installing `claire` command or Agent on the computer |
| [CLI and Skill: Connection and Task Commands](cli.md) | Commands for connecting mobile phones, assigning tasks, checking progress, asking questions and interrupting |
| [Message channels](channels.md) | Send messages to Claire in WeChat, Telegram, Discord and Slack to assign tasks: how to configure each channel, pairing and remote unlock |
| [Feishu Robot](feishu.md) | Scan the QR code to create a new application, associate existing applications, send tasks and receive results via private chat |
| [Computer Connection (MCP)](mcp.md) | Let MCP Clients Offload the Tasks to Claire: USB, Wi-Fi/VPN, Tools, Security |
| [Install with the AI ​​assistant on the computer](install-with-agent.md) | Installation steps for the AI ​​assistant on the computer: When your phone is connected to the computer via USB, give this copy to it and it will install it for you |

## Developing Claire

To contribute code or add usage knowledge for apps and websites, read the [contributing guide](../.github/CONTRIBUTING.md) first, then the [developer docs](dev/README.md) (architecture, knowledge format, roadmap and more).
