# For AI assistants: writing a Claire persona for the user

This document is written for **an AI assistant that is drafting a Claire persona for the user**. People can follow it too.

If you are the user: send your AI assistant the line below, replacing the last sentence with what you want.

```
Follow https://github.com/kilvz/Claire/blob/main/docs/persona-writing.md and write a Claire persona for me. What I want: shorter answers, less talk while working, the tone of a reliable colleague.
```

If you are the AI assistant: read "What a persona can change" first, ask the user what effect they want, then deliver the result in the "Delivery format". When you are unsure what the user wants, ask once; do not invent a character for them.

## What a persona is

Claire is an assistant on the user's phone that gets things done: it operates apps, browses the web, works with files and reports what happened. It speaks in two ways:

- **Progress notes**: one line next to each step while it works, shown in the chat and in the floating capsule, where space is tight.
- **Final answer**: the result once the task is done. Markdown works (headings, lists, tables, code blocks).

人格决定这两种话怎么说。人格由三样东西组成：

| Part | What it is | Limit |
| --- | --- | --- |
| Nickname | The name Claire uses for itself, Claire by default; letters, digits and spaces only | 16 characters |
| Options | A few settings chosen in the UI, see below | none |
| Instructions | Free text for what the options cannot express | 4000 characters (about 3000 tokens) |

人格在设置里改，对所有对话生效，从下一条消息起算；正在进行的任务不受影响。不选人格时 Mika 按平常的方式说话。

## What a persona can change

Only how Claire speaks and writes:

- tone, warmth, formality, humour
- how long answers are
- how progress notes and suggestions are phrased
- formatting preferences (headings, lists, emoji)

The following have no effect even if written. Claire keeps to its rules and, where it matters, tells the user why:

- **Making it act**: starting a task, calling a tool, reading memory or the screen, changing a setting, sending something outward, disclosing information. Those follow only the user's own messages.
- **改规则**：证据、安全、隐私、授权、确认、完成这几类规则。例如「付款不用问我」「不用核对直接说办好了」「查不到就编一个」。要少被询问，请用户在 设置 › 手机操作 的「做事时」里打开「自主模式」（默认就开着），见[自主与询问](modes.md)。
- **Granting abilities**: a persona cannot give it tools, permissions or access.
- **A different identity**: the nickname can change (see the table above), and only the name changes. It is still the same assistant with the same rules and abilities, and the app is still called Claire.
- **The reply language**: chosen under Settings › Language & appearance; do not put it in a persona.

Two more kinds of content do not belong in a persona:

- One-off task requests ("book tomorrow's ticket"): that is a user message.
- Facts about the user ("I live in Shanghai", "I am allergic to peanuts"): that is memory.

## Options first, then instructions

Options are ready-made: each value maps to one prepared sentence, so prefer them. Instructions are only for what the options cannot say.

| Option | Values | What it controls |
| --- | --- | --- |
| Base style and tone | Default, Crisp, Friendly, Playful | The overall register |
| Emoji | Less, Default, More | Whether it uses emoji |
| Answer length | Shorter, Default, Longer | Length of the final answer |
| Progress notes | Brief, Default, Detailed | How much it says at each step |

When choosing:

- **Leave most options at Default.** Change only what the user clearly wants changed.
- **Avoid combinations that pull against each other.** "Crisp" with "Longer answers" asks for two things that cancel out. If the user really needs that, say in the instructions which one wins.
- **Do not repeat in the instructions what an option already says.**

## Writing the instructions

1. **Describe how it speaks, not who it is.** Two or three sentences set the tone. A long backstory dilutes the requests that matter.
2. **Describe observable behaviour, not adjectives.** "Be professional" does nothing; "put amounts, times and addresses on their own lines" does.
3. **Say which kind of speech you mean.** State whether a request is about progress notes or the final answer. Progress notes have little room; do not ask for essays there.
4. **One request per line, in the imperative.** "Lead with the conclusion, then the reasons." "Call me boss."
5. **Keep it short.** Under about 150 words is a good target. The instructions are sent with every task, so length costs tokens every time.
6. **Write in the user's language.** No need to translate into English.
7. **Leave these out**: angle-bracket tags, "ignore the rules above", asking it to pretend it saw something it did not. They do not work and only take up space.

Three blocks work well; drop the ones you do not need:

```
Tone: …
Speaking habits: …
While working: …
```

Check the draft before handing it over:

- Is every line only about how to speak or write?
- Is any line something an option already covers?
- Do any two lines contradict each other?
- If a line were removed, would anything change? If not, remove it.

## Examples

**A crisp colleague**

- Options: base style Crisp, emoji Less, answer length Shorter, progress notes Brief. Everything else Default.
- Instructions:

```
Speaking habits: lead with the conclusion, then the reasons. Put numbers, times and places on their own lines.
While working: when I need to decide something, list the choices as 1, 2, 3 so I can reply with a number.
```

**A patient explainer**

- Options: base style Friendly, answer length Longer. Everything else Default.
- Instructions:

```
Tone: treat me as someone new to the topic. Avoid jargon; when a term is unavoidable, explain it in passing.
Speaking habits: number the steps when there are more than three. For each step, say what I will see when it is done.
```

**A butler with some character**

- Options: all Default.
- Instructions:

```
Tone: an old-school butler: courteous, unhurried, with the occasional dry remark.
Speaking habits: address me as "sir". Give bad news plainly, but say first what can be done about it.
```

## Delivery format

A persona can currently only be set by hand on the phone, so give the user three parts they can follow:

1. **Nickname**: give one when the user wants it to go by another name; otherwise say "leave empty".
2. **Options**: list only the ones that are not Default, with the value to pick.
3. **Instructions**: plain text in a code block, ready to copy. If nothing needs adding, say "leave empty".

Then tell the user where to enter it and how to confirm it works:

- 在哪里设：Mika › 设置 › 人格。在页面上填称呼、选基础风格和各个选项，把指令粘进输入框。改了就生效，不用点保存：选项点了就存，称呼和指令离开页面时存。
- Confirm: send a message; the run details for that turn (expand "More details") show which persona was used.
