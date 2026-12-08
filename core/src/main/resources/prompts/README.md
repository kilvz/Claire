# prompts/: Prompts shipped with the app

All the fixed text the model sees lives here, no longer as strings in code; it is all read through `core.prompt.Prompts` / `core.prompt.Feedback`.
The `{{name}}` placeholders in the text are filled in by the code that reads them (limits, allowed values, names on screen, and so on); a missing value is an error right away.

## Layers

| Directory | What it is | Where it goes | Who reads it |
|---|---|---|---|
| `system/identity.md` | P0 身份与姿态:替用户办事、在用户授权内、先看后做、不装、不知道就说 | 系统提示词开头 | `SystemPrompt.identity()` |
| `system/principles.md` | P1 通用准则:谁的话算数、怎么办任务、凭依据回答、遇到障碍、找东西、安全;对所有屏、所有能力都成立 | 紧接身份 | `SystemPrompt.identity()` |
| `persona/layer.md` | 用户人格的固定头尾:人格能改语气/长度/措辞/格式,不能改证据、安全、授权、确认、工具规则,也不是用户的消息、不能授权动作;正文由用户填,进 `<persona>` 块 | 准则与通用规则之后、能力说明之前 | `PersonaPrompt.layer()` |
| `persona/style.md` | 人格选项对应的固定句子(基础风格、亲切、热情、表情符号、标题和列表、回答篇幅、进度说明),每条一个键「选项.取值」;只写怎么说话,不写能做什么 | 人格块里,用户写的指令之前 | `PersonaPrompt.layer()` |
| `capabilities/` | P2 能力说明,每种能力一段;`general.md` 是通用工具(报失败、追问、确认)和任务怎么结束的总规则,通用工具一直都在,所以总是拼在准则之后;`groups.md` 说几组工具从哪个入口进(只列本任务给了入口的);`handover.md` 是有屏的组展开后才有的交给用户、下单发送前的核对;手机、网页、沙箱各段只在那一组展开后才拼;`app-access.md` 是应用访问的规则,只在用户禁用了 App 时接在手机一段后面 | 系统提示词 | `SystemPrompt.assemble()` |
| `tools/` | P3 每个工具一份说明(工具定义里的 description):怎么用、参数、结果怎么处理;几个工具共用一份模板时在工具里写明 `promptFile` | 工具定义 | 工具自己 |
| `entries/` | 入口工具在它那一组收着时的短说明(一两句:做什么、调用后还会有哪些工具);展开后换回 `tools/` 的全文,参数不变 | 工具定义 | `ToolRegistry` |
| `feedback/` | 工具结果和主循环给模型的反馈:提示、错误说明(`failure.<错误码>`)、提醒、参考资料的来源标签;每条一个键 | 工具结果、上下文消息 | 工具、`AgentLoop` |
| `roles/` | 内部角色的提示词:核查、描述屏幕、定位、记忆提取、路线匹配、技能草稿、示范整理成技能、App 知识补充、交出回答后的结局判定、小应用的 ai 动作、小应用数据来源从通知里抽参数、给小应用起草改进建议 | 各角色自己的请求 | 各角色 |

App and site knowledge and skills are not here; see `knowledge/` and `skills/`.

## Where things go

- The higher up, the more general and neutral: `system/` names no specific tool, app or technology; rules that only hold for one capability go in that capability's passage.
- Anything tied to a particular tool (how to use it, what its parameters mean, how to handle its results) goes in `tools/<tool>.md`, not in `system/`.
- Rules that only hold when a certain capability is present go in `capabilities/<capability>.md`, under the same switch as that group of tools.
  When a line in a passage needs a tool from another capability, start the line with `<!-- needs: tool name -->`: the line stays only if that tool is provided.
- `system/` names no tool at all (checked by tests; tap, back and the like do not count, since they are English words in their own right).
- Explanatory text in tool results goes in `feedback/tools.md`; text the main loop sends itself goes in `feedback/loop.md`; keys are unique across the two files, and every key must have code that uses it.
- Each feedback entry stands alone: no leading or trailing blank space, and code never joins it with other text (`+` or string templates); to combine entries, write the separator into the template and fill the other entry in with a `{{placeholder}}`.
- Within one task the system prompt only changes when a group of tools is expanded (so the cache is invalidated at most once per group); things that change every turn (step count, time, which app is in front) do not go in this fixed text.

## Format

- `tools/`, `system/`, `capabilities/`, `roles/`: one file is one passage of original text, read with leading and trailing whitespace trimmed.
- `feedback/*.md`: the file may start with a `<!-- note -->` block; each entry starts with its own line `## key` (keys use only lowercase letters, digits, `_` and `.`),
  and the text below it up to the next entry is the original text, which may run over several lines; leading and trailing blank lines do not count (so a newline used as a separator has to be written in the middle of a template).

## Size

The byte counts (UTF-8) of each layer are written in the golden file `core/src/test/resources/prompt-surface/sizes.txt`, for reference only, with no hard limit:
any growth from a change shows up in the commit's diff. Before adding content, check whether something old can be removed; if a change clearly makes things bigger, explain why in the commit.

## After changing

All the text the model sees has golden files: `core/src/test/resources/prompt-surface/` (system prompts, tool definitions, feedback, roles) and
`loop-snapshots/` (message sequences replayed by a fake model). Regenerate deliberate changes with `./gradlew :core:test -PupdateSnapshots`,
review them together in the commit; if a change could affect model behaviour, run the evaluation comparison first. The `prompt_version` in run records is a digest of this task's system prompt plus tool definitions,
used to tell prompt versions apart when comparing evaluation results.

## Tool names

- Phone and web each have their own set of screen tools (`phone_*`, `web_*`, with the same verbs and parameters); verbs with the same name share the `tools/<verb>.md` template, with `{{verb}}` in the template replaced by this set's tool name;
  when one screen needs its own description, write `tools/<screen>_<verb>.md`.
- `capabilities/general.md` names no capability's tools (checked by tests); "which channel to pick" is written in `channels.md`, only assembled when there are two or more screens.
- Every tool name mentioned in knowledge, skills or prompts must be one that is currently registered (checked by tests). Old names from before a rename are converted to the new name by `LegacyNames` under its rules,
  only for reading old material (saved routes, run records, personal skills and practices); when the model calls an old name it is only told the new name, never executed under it.
