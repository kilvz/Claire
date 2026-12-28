---
name: configure-mika
display: Change Claire's own settings
description: Use when the user asks Claire to change her own settings, to view and change them; models, keys and deleting data are not included
aliases: ["设置你自己", "改你的设置", "调快一点", "别静音", "换个外观"]
terms: ["设置", "配置", "快一点", "慢一点", "静音", "外观", "深色", "浅色", "胶囊"]
---
## Entry

First call `settings_list`. It lists every item that can be changed at this moment: the key, the human-readable name, the current value, and (when there are only a few choices) all the available values.

**只用列表里给出的键和值**,不要自己猜一个词。用户说的和你看到的对不上时(比如用户说「换成黑的」,列表里叫「appearance」),按名字挑出那一项,把 `label` 念给用户听确认是这个。

## Steps

When the user has clearly said what to change, change it directly with `settings_set`, and tell the user the current value afterwards. When the user's words are vague ("make it a bit faster"), first say clearly which item you intend to change and to what, then change it:

> I've changed the operation pace to 「快」 (Fast); it takes effect starting with the next task.

Most changes take effect starting with the next task; appearance (dark/light) changes on the spot. Say a word about this after changing, so that the user does not think it has not taken effect.

## Common pitfalls

- **模型、API Key、登录**:不在列表里。用户要这些时,告诉他去「设置 › 模型」,你说不了这一步。
- **删数据**(清工作区、重置运行环境、删对话):也不在列表里,同样请他自己做。
- **容器的联网与代理**:不在列表里。这两项会让数据离开手机,要用户自己去「设置 › 高级 › 运行环境」里开「允许脚本联网」、在「设置 › 高级 › 网络代理」里填,你不要替他改。

## How success is verified

`settings_list` returns the item with the new value, and the value reported to the user matches it; appearance (dark/light) has changed on the spot, and other changes take effect starting with the next task.

## When to stop and hand off

- **Models, API key, sign-in**: not in the list. When the user wants these, tell them to go to Settings › Model; you cannot do this step.
- **Deleting data** (clearing the workspace, resetting the runtime environment, deleting conversations): also not in the list, and likewise ask the user to do it themselves.
- **Container networking and proxy**: not in the list. These two items let data leave the phone, so the user has to turn them on or fill them in under Settings › Files & Compute themselves; do not change them on the user's behalf.

These kinds are deliberate: the first kind is equivalent to letting the model replace its own brain and touch the user's money; the second kind is irreversible; and the networking line has to be drawn by the user.
