# Feishu messages (capability pack example)

```
manifest.json         skill-only manifest; can be installed directly
manifest.full.json    adds the send tool (webhook); old shape, rejected by current validation (scripts must be .sh and permissions need run-scripts; see the README one level up)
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

### Skills

- The plugin skill name is `com.example.feishu/feishu`, and `skill_read` can take `plugin:com.example.feishu/feishu`.
- After the plugin is disabled it cannot be found in the next task; uninstalling deletes the skill.

### Tools (after switching to the current shape)

- `send` in the manifest becomes `plugin_com_example_feishu_send` (`plugin_<id with dots replaced by underscores>_<tool name>`), and its risk is `external`, using the existing approval flow.
- The script runs inside the app process as `/system/bin/sh <script> <args file>`. The JSON arguments are in `$MIKA_ARGS_FILE` (also passed as the first argument), and the last line the script prints is JSON; there is no python3 in the app process.
- There are no plugin settings or plugin secrets: webhooks/secrets now come from tool arguments. If you do not want them in the conversation, put them on the Environment variables page like `mika.translate` does and have the script read them from the environment.

## Manually verifying the tool script

```bash
echo '{"webhook":"https://open.feishu.cn/open-apis/bot/v2/hook/xxx","text":"Test message from Claire"}' \
  | python plugins/examples/com.example.feishu/scripts/send.py
```

A real webhook actually sends a message; confirm the target and the content first. The script does not print the webhook/secret, and on failure the last line is `{"ok": false, "error": ...}`.
