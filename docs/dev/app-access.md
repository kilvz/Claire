# Application access

设置 → 手机操作 → 应用访问按包名控制 Mika 标准手机工具。新应用及没有设置过权限的应用默认允许，包括金融应用。禁用只针对用户关掉的那几个包名，不会自动禁用以后安装的应用。同包名的分身及工作资料副本共用规则。

禁用后，标准手机工具拒绝自动读取及操作，并返回 `app_blocked`。任务运行中修改权限也影响后续调用。模型收到 `app_blocked` 后先重新评估路线：有别的应用、分享目标或网页路径就继续；目标应用必须用时，向用户说明该应用已在「设置 › 手机操作 › 应用访问」里禁用，并说明可以自行允许，不以原始错误码收尾。回答与错误说明均沿用用户消息的语言。阻止列表为空时不因包名缺失而拒绝；列表非空且无法确认归属时短暂等待并重读一次，仍无法确认目标归属返回 `app_access_unverified`，不改变权限；权限文件损坏时名单按空的算、照常放行，设置页提示重置；授权敏感界面返回 `app_access_protected`，交用户操作。

应用访问页打开时只读取本机能启动的应用，不发送给任何模型。页面只有说明、搜索和列表：禁用过的应用单独排在最上面「已禁用」一组（有才出现），其余是「全部 App」，按名字排；每个应用一个开关，点整行也切换。手机操作页「应用访问」那一行在禁用过应用时写「已禁用 N 个」。以前的 AI 分类（分组、分类理由、修改分类、推荐禁用）已去掉：它只影响列表怎么排，不决定权限；旧版本存的分类读时忽略。页面文案跟随界面语言。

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
