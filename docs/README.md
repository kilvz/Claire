# Claire documentation

All of Claire's documentation lives here. If you're new, reading the "Getting started" docs in order is enough; look up the rest when you need it.

## Getting started (in order)

| Doc | What it covers | When to read it |
| --- | --- | --- |
| [Models and sign-in](models.md) | Adding a model provider, signing in with an account, reasoning effort, models on your own computer or LAN | First thing after installing |
| [Setting up phone control](setup-guide.md) | Pairing wireless debugging, accessibility, starting from a computer over USB, step by step | When you want Claire to operate phone apps; skip it if you only chat, browse and work with files |
| [Ask and Autonomous](modes.md) | Which steps Claire asks you about first in each mode | Before you hand it real work |

## Using it

| Doc | What it covers |
| --- | --- |
| [功能详细说明](features.md) | README 里「能做什么」每一项的细节：后台屏、浏览器、此刻的屏幕、定时、插话、记忆、沙箱等 |
| [常见问题](faq.md) | 安装、手机操作、模型、电脑、语言、隐私方面的问答 |
| [给 AI 助手：帮用户写人格](persona-writing.md) | 写给 AI 助手看的人格编写要求：人格能改什么、选项怎么选、指令怎么写、怎么交付 |
| [免责声明与数据隐私](disclaimer.md) | Beta 说明、使用风险、数据存在哪、发给谁 |
| [使用系统授权的手机文件夹](granted-folders.md) | 授权手机上的文件夹后，让 Mika 在里面查找、导入和读写文件 |
| [备份与数据（英文）](backup-export-import.md) | 导出全部数据到 ZIP、在新安装上导入：包含什么、不包含什么 |

## Using it from a computer

Start with [Use Claire from a computer](computer.md): pick CLI + Skill or MCP, and USB or Wi-Fi / VPN. Then follow the matching doc below.

| Doc | What it covers |
| --- | --- |
| [Agent 快速路径](agent-quickstart.md) | 写给电脑上的 AI Agent：按固定步骤安装 Mika 并连接手机 |
| [CLI / Skill：安装、升级和卸载](computer-install.md) | 在电脑上装 `mika` 命令或 Agent 用的 Skill |
| [CLI 与 Skill：连接与任务命令](cli.md) | 连接手机、派任务、查进度、追问和插话的命令 |
| [飞书机器人](feishu.md) | 扫码新建、关联已有应用、私聊派任务与收取结果 |
| [电脑连接（MCP）](mcp.md) | 让 MCP 客户端把任务交给 Mika：USB、Wi-Fi / VPN、工具、安全 |
| [用电脑上的 AI 助手安装](install-with-agent.md) | 写给电脑上的 AI 助手看的安装步骤：手机经 USB 连着电脑时，把这份交给它，它替你装好 |

## Developing Claire

To contribute code or add usage knowledge for apps and websites, read the [contributing guide](../.github/CONTRIBUTING.md) first, then the [developer docs](dev/README.md) (architecture, knowledge format, roadmap and more).
