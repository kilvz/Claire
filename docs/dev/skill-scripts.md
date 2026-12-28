# Sandbox scripts

Skills and website knowledge can carry scripts, placed under `scripts/` in their own directories. After packaging, these directories appear in the sandbox under `/opt/mika/skills/`,
and are run in the sandbox by `run_bundled_script`. Arguments:

- `source`: the directory the script is in, i.e. the `scriptSource` given in `knowledge_read` and `skill_read` results, e.g. `skills/documents`;
- `script`: the script path within the directory, e.g. `scripts/extract_pdf.py`;
- `args`: argument array (at most 50), passed to the script as-is, without going through a shell;
- `timeoutSec`: time limit, 1–600 seconds, default 60.

The interpreter is selected by extension: `.py` uses python3, `.mjs` and `.js` use node, `.cjs` also uses node, `.sh` uses sh, `.bash` uses bash (`ScriptManifest.interpreterFor`).

## Imported skills

Skills imported from elsewhere (see `architecture.md` "Skills imported from elsewhere") are synchronized in `/opt/mika/skills/imported/<name>/`, `source` and written in `imported/<name>`.
They are saved as they are, without a self-written list. Mika generates one for it when importing (`SkillDeps.manifest`, only the copy placed in the sandbox, the original text remains unchanged):

- The interpreter is by extension. If there is no extension, look at shebang (python, node, bash, sh), and write it in `interpreter` of the list item.
- Scan dependencies from the script: Python's import (remove the modules that come with the standard library and skills, replace common import names with pip names, such as `PIL` → `pillow`), `requirements.txt`, `package.json` dependencies, JS's `require` / `import`, and the commands mentioned in the text (such as `markitdown`, `bash`). Written as `apk:<package>`, `py:<pip name>=<import name>`, `npm:<package>`.
- 头一次跑这份技能的任一脚本时补装:`apk add`,Alpine 有对应 `py3-<名>` 的优先用它,其余 `pip install --break-system-packages`;npm 包装在 `/opt/mika/node_modules`,技能目录往上找得到。装好的记在进程里,这次运行内不再装;装不上就说缺了什么。装东西要联网,和别的命令一样受「允许脚本联网」管(默认打开);关着时装不上,会提示去打开。


There is currently one script in the repository:

| Script | Location | What it does | What it needs |
|---|---|---|---|
| `scripts/extract_pdf.py` | `skills/documents/` | Extracts text from text-based PDFs, optionally by page, viewing metadata, writing to a file; scanned documents are not handled | Alpine package `py3-pypdf` |

All the above locations are under `core/src/main/resources/`. Scripts all accept `--help`, exit non-zero on error, and write a one-line reason to stderr.

## `scripts/manifest.json`

Each directory with scripts has a `scripts/manifest.json`, an array with one entry per script:

```json
[
  {"file": "scripts/extract_pdf.py", "runnable": true, "needs": ["apk:py3-pypdf"]}
]
```

- `file`: the script's path relative to that directory; entries that are not a relative path within the directory are dropped.
- `runnable`: whether it can run in the sandbox. A script with `false` only serves to say what is missing, and `run_bundled_script` refuses it.
- `reason`: optional, the reason given when `runnable` is `false`.
- `needs`: dependency list. `apk:<package>` means this Alpine package is required (must be in `SANDBOX_PACKAGES`); `net` means network access is required.
- `network`:是否需要联网。为 `true` 而用户在设置 → 高级 → 运行环境里关了「允许脚本联网」(默认打开)时,`run_bundled_script` 会拒绝运行并提示去打开。

Parsing and the "can it run right now" judgment are in `core/.../knowledge/ScriptManifest.kt`; whether the manifest, the scripts mentioned in the docs and the script files all line up is checked by `BundledScriptsManifestTest`.

## Runtime environment

The sandbox is based on Alpine 3.22, `SANDBOX_PACKAGES` (`core/.../cap/sandbox/SandboxPackages.kt`) lists the software packages that come with the APK, the complete list is subject to there. Roughly speaking, there are several categories: Python and Node operating environments (together with packaging tools such as pip and npm); packages for processing documents and images (such as py3-pypdf, poppler-utils, py3-pillow, and Chinese fonts for PDF fetching scripts); commonly used command line tools (such as curl, zip, git, jq); and tzdata, which allows commands to process local time according to the current time zone of the mobile phone.
These packages are loaded into the running environment that comes with the APK (`tools/sandbox/build-runtime.py`, see `tools/sandbox/README.md`) when building; when the package changes, the version of the running environment changes accordingly, and the phone will automatically re-unpack it when it is started.
