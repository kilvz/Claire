---
name: app-functions
display: App built-in functions
description: Starting with Android 16, some apps ship built-in functions that can be called directly (AppFunctions); use them when available instead of tapping through the UI
aliases: ["AppFunctions", "app function", "应用函数"]
terms: ["AppFunctions", "app_function", "应用函数", "不点界面", "后台执行", "设备状态"]
---
## Entry point

On Android 16 (SDK 36) and above, some apps declare functions that can be called directly (AppFunctions): the system launches the app in the background to run them, no UI needs to be opened, and the result is returned directly. Before operating an app, first check whether it has a suitable function; if not, or if the phone is below Android 16, operate the UI as usual.

## Steps

1. **List functions**: use `phone_system_command` to run `cmd app_function list-app-functions --package <package>`. The output includes each function's id (in the form `<package>#<function>`), parameters, and return value description. If you don't know the package name, look it up by app name first.
2. **Pick a function**: only pick functions whose description clearly states they can accomplish this step. Read-only and lookup functions (`get*`, `search*`, `list*`) can be used directly; for those that modify data or settings, treat them the same as doing the same thing in the UI: don't make changes the user didn't ask for.
3. **Execute**: `cmd app_function execute-app-function --package <package> --function '<function id>' --parameters '<JSON parameters>'`. Write the parameters as a single line of JSON per the description, wrapped in single quotes.
4. **Check the result**: the return value is a structured result; on error, read the error message, adjust the parameters and try once more, and if it still fails, fall back to operating the UI.

## Common Pitfalls

- `cmd app_function` doesn't exist or the list is empty: the phone is below Android 16, or this app provides no functions; just use the UI directly and don't keep trying different syntaxes.
- Write the function id in full (with package name and `#`), and match parameter names and types to the documentation.
- Functions run only in the background, so nothing changes on screen; don't re-run just because the UI didn't change.
- For apps the user has forbidden Claire to access, don't call their functions either.

## What Counts as Done (Verifying Evidence)

The function returns success and its returned content (or calling a state-reading function again) proves this step was done; open the app to take a look when needed.

## When to Stop and Hand Over to the User

Ask the user first when a required parameter is something only the user knows (account, amount, more than one possible recipient), or when the action is irreversible, such as payment or deletion.
