# Plugin examples

Both examples use Feishu as the subject and correspond to the plugin system's two shapes:

| Directory | Shape | What it can do now | Depends on |
|---|---|---|---|
| [`com.example.feishu/`](com.example.feishu/) | capability pack（能力包） | `manifest.json` 是纯技能插件，可以直接装；`manifest.full.json` 加了一个 webhook 工具，是旧形状，现在装不上（见下） | 技能；工具 |
| [`com.example.feishu-connector/`](com.example.feishu-connector/) | connector（外部连接器） | 只是 manifest 形状样例，展示安装指引/命令/状态字段；不运行 App 内代码，App 现在不收 `kind: "connector"` | — |

## Relationship to the official Feishu connector

官方飞书连接器跑在电脑上（`mika-feishu` / `/api/v1`），负责把飞书私聊转成 Mika 任务、再把结果发回飞书。按规格，它属于 `kind: "connector"`，**不把代码搬进 App**。

`com.example.feishu/` is the other path: a capability pack installed in the app that provides Feishu operation skills and can optionally send messages directly through a custom bot webhook. The two can coexist:

- direct messages are brought in by the desktop connector;
- scheduled reminders and group notifications, the "proactively send one message" kind, use the webhook tool in the capability pack;
- reading messages and replying still goes through the Feishu app on the phone or the connector.

## 安装技能版

1. Generate the zip:

   ```bash
   python plugins/examples/com.example.feishu/build.py
   ```

   The artifact is at `plugins/examples/com.example.feishu/dist/com.example.feishu-skill-0.1.0.zip`.

2. In the app open 设置 › 高级 › 插件 › 安装插件 (Settings › Advanced › Plugins › Install plugin) and choose this zip.
3. After enabling, in the next task `skill_search` can find `com.example.feishu/feishu` and `skill_read` can read it; the body is prefixed with the 「第三方插件技能」 (third-party plugin skill) marker.

## 工具版

App 已经支持插件带工具（官方插件 [`mika.translate`](../mika.translate/) 就是一个能装的工具插件，照它写）。`build.py` 同时生成的 `com.example.feishu-full-0.2.0.zip` 还是早期写的形状，现行校验会拒收：工具脚本必须是 `.sh`（`script_not_sh`，示例是 `send.py`），权限只认 `run-scripts`、`rewrite-prompt`（`invalid_permission`，示例写的是 `sandbox.run`、`network`）。要让它能装，按 `mika.translate` 的写法把脚本换成 `.sh`、权限换成 `run-scripts`。

## connector 样例

`com.example.feishu-connector/manifest.json` 里的 `installDocs`/`command`/`statusApi` 来自计划中的形状。官方飞书连接器已经在仓库里（[`companions/mika-feishu`](../../companions/mika-feishu/)，用法见 [`docs/feishu.md`](../../docs/feishu.md)），走电脑端 `/api/v1`，不经插件安装。校验器只接受 `kind: "capability"`，所以这份样例不能安装，只作形状参考。

## Security conventions

- Neither skills nor tools may change app-global settings, models/Keys, personal skills or other plugins' data.
- webhook、secret 不应写进日志或对话；示例工具从参数读取。
- The example only calls the official Feishu custom bot domain; the script does not retry and does not follow arbitrary redirects.
