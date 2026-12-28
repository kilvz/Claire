# Application access

Settings → Phone actions → App access controls Claire's standard phone tools by package name. New apps and apps without configured permissions are allowed by default, including financial apps. Disabling applies only to the package names the user turned off; apps installed later are not automatically disabled. Clones and work profile copies with the same package name share the rule.

Once disabled, standard phone tools refuse automatic reading and operation and return `app_blocked`. Changing permissions while a task is running also affects subsequent calls. After receiving `app_blocked`, the model first re-evaluates its route: if another app, share target, or web path exists, it continues; if the target app must be used, it tells the user that the app is disabled in "Settings › Phone actions › App access" and that they can allow it themselves, without ending with the raw error code. Both answers and error explanations use the language of the user's message. When the block list is empty, it does not refuse because a package name is missing; when the list is non-empty and ownership cannot be confirmed, it waits briefly and rereads once, and if the target's ownership still cannot be confirmed it returns `app_access_unverified` without changing permissions; when the permission file is corrupted, the list is treated as empty and access is allowed as usual, and the settings page prompts a reset; authorization-sensitive screens return `app_access_protected` and are left for the user to operate.

When the app access page opens, it only reads apps that can be launched on this device and does not send them to any model. The page contains only an explanation, search, and a list: disabled apps are placed separately at the top in a "Disabled" group (shown only if any exist), and the rest are in "All Apps", sorted by name; each app has a switch, and tapping the whole row also toggles it. On the Phone actions page, the "App access" row reads "N disabled" when apps have been disabled. The previous AI classification (grouping, classification reason, change classification, recommended disabling) has been removed: it only affected how the list was sorted and did not determine permissions; classifications saved by older versions are ignored when read. Page text follows the interface language.

When the user actively shares the screen of a disabled app, they can choose:

- **Allow screen sharing only**: afterwards the app's screen can be actively shared, while automatic reading and operation remain prohibited; can be revoked on the app access page.
- **Allow this app**: restores normal calls and continues this sharing.
- **Cancel sharing**: no capture, no sharing, no permission change.

Active sharing includes images and text on the same screen. The source is confirmed before capture, and permission is re-checked after capture and before sending; multiple windows must cover all involved apps. Allowing this app clears the separate sharing permission, and re-disabling requires re-authorization.

When the list is empty, app access does nothing extra: it does not query windows, and no app-access rules are added to the system prompt. When the list is non-empty, screen reading checks against the window ownership carried by the screen it reads; when the window has not changed, the immediately following read reuses the just-obtained check result (at most 1 second).

When opening an App with `wait` while another task releases it, check the target first before waiting: a disabled app returns `app_blocked` on the spot instead of waiting for it. Waiting only looks at the occupancy registry, does not read the screen, and does not go through the window check.

## Limit boundaries

This feature only constrains the standard phone tools; shell commands, the sandbox and computer access (MCP) are not subject to this gate. Arbitrary Android shell and Linux commands keep their existing capabilities and CommandSteer behavior. Scripts calling standard phone tools are still subject to the gate; arbitrary commands themselves and same-UID file access are not the isolation target of this version, so it cannot be claimed that app access rules resist these path bypasses. The prompt asks the AI to respect disable decisions, but it is not a hard block for the shell.

Third-party apps may still launch a disabled app. The package-name check stops standard tools from following up, but cannot withdraw input already submitted to Android, nor does it promise zero races between checking and input. History and content already sent to the model are not retroactively deleted. Recognizing an app uninstall/reinstall depends on a list refresh and is not an identity isolation guarantee.
