# Feishu messages (capability pack example)

```
manifest.json         只带技能，可以直接安装
manifest.full.json    加 send 工具（webhook）；早期形状，现行校验会拒收（脚本要 .sh、权限要 run-scripts，见上一级 README）
skills/feishu/SKILL.md
scripts/send.py       tool script: POST to the Feishu custom bot webhook
build.py              builds the zip (Python standard library only)
```

## Build

```bash
python plugins/examples/com.example.feishu/build.py
# skill-only build:
python plugins/examples/com.example.feishu/build.py --only skill
```

Zip entries always use `/` and contain only the manifest, `skills/` and (for the tool version) `scripts/`.

## Behaviour after installation

### 技能

- The plugin skill name is `com.example.feishu/feishu`, and `skill_read` can take `plugin:com.example.feishu/feishu`.
- After the plugin is disabled it cannot be found in the next task; uninstalling deletes the skill.

### 工具（改成现行形状之后）

- manifest 里的 `send` 变成 `plugin_com_example_feishu_send`（`plugin_<id 的点换成下划线>_<工具名>`），风险按 `external` 走现有审批。
- 脚本在 App 进程里用 `/system/bin/sh <脚本> <参数文件>` 跑，参数 JSON 在 `$MIKA_ARGS_FILE`（也作第一个参数传入），脚本最后一行输出 JSON；App 进程里没有 python3。
- 没有插件设置和插件 secret：webhook/secret 现在从工具参数读；不想让它进对话，就像 `mika.translate` 那样放进「环境变量」页，脚本从环境变量读。

## Manually verifying the tool script

```bash
echo '{"webhook":"https://open.feishu.cn/open-apis/bot/v2/hook/xxx","text":"Test message from Mika"}' \
  | python plugins/examples/com.example.feishu/scripts/send.py
```

A real webhook actually sends a message; confirm the target and the content first. The script does not print the webhook/secret, and on failure the last line is `{"ok": false, "error": ...}`.
