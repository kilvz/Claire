# Claire documentation

All of Claire's documentation lives here. If you're new, reading the "Getting started" docs in order is enough; look up the rest when you need it.

## Getting started (in order)

| Doc | What it covers | When to read it |
| --- | --- | --- |
| [Models and sign-in](models.md) | Adding a model provider, signing in with an account, reasoning effort, models on your own computer or LAN | First thing after installing |
| [Setting up phone control](setup-guide.md) | Pairing wireless debugging, accessibility, starting from a computer over USB, step by step | When you want Claire to operate phone apps; skip it if you only chat, browse and work with files |
| [自主与询问](modes.md) | 自主模式（默认开）和关掉后哪些步骤先问你 | 开始让它办正事之前 |

## Using it

| Doc | What it covers |
| --- | --- |
| [Feature details](features.md) | Details of each item of "what can be done" in the README: background screen, browser, current screen, timing, interruption, memory, sandbox, etc. |
| [FAQ](faq.md) | Questions and answers about installation, mobile phone operation, models, computers, languages, and privacy |
| [For AI assistants: Help users write personality](persona-writing.md) | Personality writing requirements for AI assistants: what can be changed in personality, how to choose options, how to write instructions, and how to deliver them |
| [Disclaimer and Data Privacy](disclaimer.md) | Beta description, use risks, where the data is stored, and who to send it to |
| [Use system-authorized phone folders](granted-folders.md) | After authorizing the folder on the phone, let Mika find, import, read and write files in it |
| [备份与数据](backup-export-import.md) | 导出全部数据到 ZIP、在新安装上导入：包含什么、不包含什么、大小和版本限制 |

## Using it from a computer

Start with [Use Claire from a computer](computer.md): pick CLI + Skill or MCP, and USB or Wi-Fi / VPN. Then follow the matching doc below.

| Doc | What it covers |
| --- | --- |
| [Agent quick path](agent-quickstart.md) | Written to the AI ​​​​Agent on the computer: Install Mika according to fixed steps and connect to the mobile phone |
| [CLI/Skill: Install, Upgrade and Uninstall](computer-install.md) | Skill for installing `mika` command or Agent on the computer |
| [CLI and Skill: Connection and Task Commands](cli.md) | Commands for connecting mobile phones, assigning tasks, checking progress, asking questions and interrupting |
| [消息渠道](channels.md) | 在微信、Telegram、Discord、Slack 里给 Mika 发消息派任务：各渠道怎么配置、配对和远程解锁 |
| [Feishu Robot](feishu.md) | Scan the QR code to create a new application, associate existing applications, send tasks and receive results via private chat |
| [Computer Connection (MCP)](mcp.md) | Let MCP Clients Offload the Tasks to Mika: USB, Wi-Fi/VPN, Tools, Security |
| [Install with the AI ​​assistant on the computer](install-with-agent.md) | Installation steps for the AI ​​assistant on the computer: When your phone is connected to the computer via USB, give this copy to it and it will install it for you |

## Developing Claire

To contribute code or add usage knowledge for apps and websites, read the [contributing guide](../.github/CONTRIBUTING.md) first, then the [developer docs](dev/README.md) (architecture, knowledge format, roadmap and more).
