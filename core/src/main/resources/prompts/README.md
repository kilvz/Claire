# prompts/: Prompts shipped with the app

All the fixed text the model sees lives here, no longer as strings in code; it is all read through `core.prompt.Prompts` / `core.prompt.Feedback`.
The `{{name}}` placeholders in the text are filled in by the code that reads them (limits, allowed values, names on screen, and so on); a missing value is an error right away.

## Layers

| Directory | What it is | Where it goes | Who reads it |
|---|---|---|---|
| `system/identity.md` | P0 Identity and posture: do things for the user, within the user's authorization, see first before acting, don't pretend, just say if you don't know | Beginning of the system prompt word | `SystemPrompt.identity()` |
| `system/principles.md` | P1 general rules: whose words count, how to do tasks, answer with evidence, encounter obstacles, find things, safety; true for all screens and all abilities | followed by identity | `SystemPrompt.identity()` |
| `persona/layer.md` | The fixed head and tail of the user's personality: The personality can change the tone/length/wording/format, but cannot change the evidence, security, authorization, confirmation, tool rules, nor is it the user's message, and cannot authorize actions; the text is filled in by the user, enter the `<persona>` block | After the guidelines and general rules, before the ability description | `PersonaPrompt.layer()` |
| `persona/style.md` | Fixed sentences corresponding to personality options (basic style, kindness, enthusiasm, emoticons, titles and lists, answer length, progress instructions), each with a key "option.value"; only write how to speak, not what can be done | In the personality block, before the instructions written by the user | `PersonaPrompt.layer()` |
| `capabilities/` | P2 ability description, one paragraph for each ability; `general.md` is the general tools (failure reporting, questioning, confirmation) and the general rules for how the task ends. The general tools are always there, so they are always spelled after the guidelines; `groups.md` tells which entrance the several groups of tools come from (only the entrance given by this task is listed); `handover.md` After the group with the screen is expanded, it is handed over to the user and checked before the order is sent; the mobile phone, web page, and sandbox segments are only assembled after that group is expanded; `app-access.md` is the rule for application access, and is only followed by the mobile phone segment when the user has disabled the App | System prompt word | `SystemPrompt.assemble()` |
| `tools/` | P3 A description for each tool (description in the tool definition): how to use, parameters, and how to process the results; when several tools share a template, write it in the tool `promptFile` | Tool definition | Tool itself |
| `entries/` | A short description of the entry tool when it is closed in its group (one or two sentences: what it does, what tools will be available after calling it); after expansion, it returns to the full text of `tools/`, with unchanged parameters | Tool definition | `ToolRegistry` |
| `feedback/` | Tool results and feedback from the main loop to the model: prompts, error descriptions (`failure.<error code>`), reminders, reference source tags; one key for each | Tool results, contextual messages | Tools, `AgentLoop` |
| `roles/` | Prompt words for internal roles: verification, description screen, positioning, memory retrieval, route matching, skill draft, demonstration organized into skills, App knowledge supplement, ending judgment after handing in the answer, small application's AI action, small application data source extracting parameters from notifications, drafting improvement suggestions for the small application | Each role's own request | Each role |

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
