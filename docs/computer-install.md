# Computer CLI / Skill: install, update and remove

[Connection and task commands](cli.md) · [MCP configuration](mcp.md)

The starting point for using Claire from a computer is [Use Claire from a computer](computer.md): pick CLI + Skill or MCP there, and USB or Wi-Fi / VPN. This page only covers installing, updating and removing the CLI and the Skill; if you use an MCP client, skip it and follow the [MCP guide](mcp.md).

Agents wanting a fixed shortest path: see the [agent quick path](agent-quickstart.md).

## Before you start

- To let a computer agent that can run commands and supports Skills use Claire, install the [Skill](#skill-install). It includes its own CLI script, so no separate CLI install is needed.
- To submit tasks from a terminal or script, install the [CLI](#cli-install), which gives you the `claire` command.

Prerequisites for the mobile version: install the APK ([Releases](https://github.com/kilvz/Claire/releases/latest)), open Claire once, and configure the model. **When only letting Claire chat, surf the Internet and process files, you don't need to turn on accessibility and start the mobile assistant. It can also be used on Android 10 and 11**; to operate the mobile app, you need to press [SETUP-GUIDE](setup-guide.md) to complete the mobile operation settings (Android 12+). Installing and upgrading the PC tool will not install or update the APK on your phone.

Below, `<tag>` means the version tag of the [latest release](https://github.com/kilvz/Claire/releases/latest) (the `v2.2.x` in its title). Keep the computer tools and the phone APK on the same version where you can.

## CLI: install

Requires Python 3.10+, Git and pipx; ADB connections also need Android platform-tools. Install:

```bash
pipx install 'git+https://github.com/kilvz/Claire.git@<tag>#subdirectory=companions/mika'
claire --version
```

The pipx package is `mika-phone-cli` and the command is `claire`. The CLI has its own version number, separate from the APK's. With a repository checkout you can also run `pipx install ./companions/mika` from the repository root, or skip installing and run `python3 companions/mika/scripts/mika_cli.py` directly (`py -3` on Windows).

## CLI: update, roll back and remove

To update, use the new `<tag>`; to roll back, use the previous one; `--force` replaces the installed copy:

```bash
pipx install --force 'git+https://github.com/kilvz/Claire.git@<tag>#subdirectory=companions/mika'
```

`pipx upgrade` does not move to another tag; use the command above to change versions. To remove:

```bash
pipx uninstall mika-phone-cli
```

## Skill: install

The Skill is the repository's `companions/mika` folder: `SKILL.md` tells the agent how to use it, and `scripts/mika_cli.py` is the bundled CLI, which needs only Python 3.10+ (plus platform-tools for ADB connections).

1. From the [latest release](https://github.com/kilvz/Claire/releases/latest), download **Source code (zip)** and extract it.
2. Copy the **whole** `companions/mika` folder into your agent's skills directory (see that agent's own documentation for where it is). The result should be `<skills-directory>/claire/SKILL.md`, without an extra nested `claire` folder.
3. Check that the bundled script runs:

   ```bash
   python3 <skills-directory>/claire/scripts/mika_cli.py --version   # use py -3 instead of python3 on Windows
   ```

4. Start a new agent session and confirm it can see a Skill named `claire`.

If a `claire` command is already installed on the computer, the Skill uses it first. Updating the Skill does not update that CLI; maintain each separately.

## Skill: update, roll back and remove

- **Update or roll back**: move the old `claire` folder out of the skills directory as a backup, then copy the whole `companions/mika` folder of the target version. Do not copy over the old folder.
- **Remove**: delete only the `claire` folder in the skills directory.

Start a new agent session after any change.

## After installing: check the connection

With only the Skill installed, replace `claire` below with `python3 <skills-directory>/claire/scripts/mika_cli.py` (`py -3` on Windows).

Over USB or connected wireless ADB:

```bash
claire devices --json
claire connect --device SERIAL --json
claire doctor --device SERIAL --json
```

Directly over Wi-Fi / private network (first enable "Connect over Wi-Fi" on the phone under Settings › Let AI use Claire › Other connection methods):

```bash
claire --url http://PHONE:8765 --token-file /path/to/private-token-file doctor --json
```

**A successful `connect` or `doctor` does not mean a task gets done.** They only show that the API is reachable and device state is readable; `doctor` reports the model configuration as unverified, and neither shows that the agent has loaded the Skill. To verify a real task, submit a simple one with `claire task run`, then use `claire task wait` until it reports `done` and check the result; see [Task commands](cli.md#tasks).

| Symptom | What to do |
| --- | --- |
| `incompatible_api` | The APK on the phone is too old. The message names the phone version and the missing capability: update the APK, or rerun without the gated option (for example `--request-id`; the task still runs, only recovery after a lost receipt is unavailable). |
| `stale_connection` | The phone has rebooted; run `connect` again. |
| `device_selection` | More than one phone is online; find the serial with `claire devices` and add `--device SERIAL`. |
| `connection_info` | Claire's connection information could not be read (the phone is locked, Claire hasn't been opened yet, and so on): unlock the phone, open Claire once, then run `connect` again. |
| `adb` / `adb_unavailable` | Make sure adb is on PATH and the phone shows as `device` in `adb devices`, open Claire once on the phone, then run `connect` again. |
| `device_frozen` | Android froze Claire. Ask the user to wake the phone, open Claire once, then check the status of existing tasks; if this recurs while the screen is off, check Claire's background battery restrictions. |
| The agent does not see the Skill | Check for an extra nested folder and that `scripts/` was copied too, then start a new session. |

Uninstalling the computer-side tools does not delete phone data and does not turn off the computer connection on the phone. To stop access, turn it off on the phone under Settings › Let AI use Claire: the USB and Wi-Fi switches are under "Other connection methods"; for remote connection, tap "Sign out of Tailscale" on the "Remote connection" page, and when using a self-hosted gateway, turn off "Allow remote access" on the "Self-hosted gateway" page.
