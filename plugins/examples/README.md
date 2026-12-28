# Plugin examples

Both examples use Feishu as the subject and correspond to the plugin system's two shapes:

| Directory | Shape | What it can do now | Depends on |
|---|---|---|---|
| [`com.example.feishu/`](com.example.feishu/) | capability pack | `manifest.json` is a skill-only plugin and can be installed directly; `manifest.full.json` adds a webhook tool in the old shape and is rejected by the current validation (see below) | skills; tools |
| [`com.example.feishu-connector/`](com.example.feishu-connector/) | connector | only a manifest shape sample showing the install guide, command and status fields; it runs no in-app code, and the app no longer accepts `kind: "connector"` | — |

## Relationship to the official Feishu connector

The official Feishu connector runs on a computer (`mika-feishu` / `/api/v1`). It turns Feishu private messages into Claire tasks and sends the results back to Feishu. By specification it is a `kind: "connector"`, and **its code is not moved into the app**.

`com.example.feishu/` is the other path: a capability pack installed in the app that provides Feishu operation skills and can optionally send messages directly through a custom bot webhook. The two can coexist:

- direct messages are brought in by the desktop connector;
- scheduled reminders and group notifications, the "proactively send one message" kind, use the webhook tool in the capability pack;
- reading messages and replying still goes through the Feishu app on the phone or the connector.

## Installing the skill version

1. Generate the zip:

   ```bash
   python plugins/examples/com.example.feishu/build.py
   ```

   The artifact is at `plugins/examples/com.example.feishu/dist/com.example.feishu-skill-0.1.0.zip`.

2. In the app open Settings › Advanced › Plugins › Install plugin and choose this zip.
3. After enabling, in the next task `skill_search` can find `com.example.feishu/feishu` and `skill_read` can read it; the body is prefixed with the `(third-party plugin skill: …)` marker.

## Tool version

The app now supports plugins with tools (the official [`mika.translate`](../mika.translate/) plugin is an installable tool plugin you can follow). The `com.example.feishu-full-0.2.0.zip` that `build.py` also generates still uses the old shape and is rejected by the current validation: tool scripts must be `.sh` (`script_not_sh`; the sample uses `send.py`), and the only accepted permissions are `run-scripts` and `rewrite-prompt` (`invalid_permission`; the sample uses `sandbox.run` and `network`). To make it installable, follow `mika.translate`: switch the script to `.sh` and the permissions to `run-scripts`.

## Connector sample

The `installDocs`/`command`/`statusApi` fields in `com.example.feishu-connector/manifest.json` come from a planned shape. The official Feishu connector is already in the repository ([`companions/mika-feishu`](../../companions/mika-feishu/); see [`docs/feishu.md`](../../docs/feishu.md)), runs on the computer side over `/api/v1`, and is not installed as a plugin. The validator only accepts `kind: "capability"`, so this sample cannot be installed and serves only as a shape reference.

## Security conventions

- Neither skills nor tools may change app-global settings, models/keys, personal skills or other plugins' data.
- Webhooks and secrets must not be written to logs or conversations; the example tool reads them from its arguments.
- The example only calls the official Feishu custom bot domain; the script does not retry and does not follow arbitrary redirects.
