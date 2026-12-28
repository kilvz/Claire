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
They are saved as they are, without a self-written list. Claire generates one for it when importing (`SkillDeps.manifest`, only the copy placed in the sandbox, the original text remains unchanged):

- The interpreter is by extension. If there is no extension, look at shebang (python, node, bash, sh), and write it in `interpreter` of the list item.
- Scan dependencies from the script: Python's import (remove the modules that come with the standard library and skills, replace common import names with pip names, such as `PIL` → `pillow`), `requirements.txt`, `package.json` dependencies, JS's `require` / `import`, and the commands mentioned in the text (such as `markitdown`, `bash`). Written as `apk:<package>`, `py:<pip name>=<import name>`, `npm:<package>`.
- Install missing dependencies the first time any script of this skill runs: `apk add`; if Alpine has a corresponding `py3-<name>`, prefer that, otherwise `pip install --break-system-packages`; npm packages are installed in `/opt/mika/node_modules`, which can be found by searching upward from the skill directory. Installed packages are recorded in the process and are not installed again during this run; if installation fails, say what is missing. Installing requires network access and, like other commands, is governed by "Allow scripts to access the network" (on by default); when it is off, installation fails and a prompt is shown to turn it on.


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
- `network`: whether network access is required. When it is `true` and the user has turned off "Allow scripts to access the network" (on by default) in Settings → Advanced → Runtime environment, `run_bundled_script` refuses to run it and prompts the user to turn it on.

Parsing and the "can it run right now" judgment are in `core/.../knowledge/ScriptManifest.kt`; whether the manifest, the scripts mentioned in the docs and the script files all line up is checked by `BundledScriptsManifestTest`.

## Runtime environment

The sandbox is based on Alpine 3.22, `SANDBOX_PACKAGES` (`core/.../cap/sandbox/SandboxPackages.kt`) lists the software packages that come with the APK, the complete list is subject to there. Roughly speaking, there are several categories: Python and Node operating environments (together with packaging tools such as pip and npm); packages for processing documents and images (such as py3-pypdf, poppler-utils, py3-pillow, and Chinese fonts for PDF fetching scripts); commonly used command line tools (such as curl, zip, git, jq); and tzdata, which allows commands to process local time according to the current time zone of the mobile phone.
These packages are loaded into the running environment that comes with the APK (`tools/sandbox/build-runtime.py`, see `tools/sandbox/README.md`) when building; when the package changes, the version of the running environment changes accordingly, and the phone will automatically re-unpack it when it is started.
