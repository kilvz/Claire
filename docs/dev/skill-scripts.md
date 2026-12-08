# Sandbox scripts

Skills and website knowledge can carry scripts, placed under `scripts/` in their own directories. After packaging, these directories appear in the sandbox under `/opt/mika/skills/`,
and are run in the sandbox by `run_bundled_script`. Arguments:

- `source`: the directory the script is in, i.e. the `scriptSource` given in `knowledge_read` and `skill_read` results, e.g. `skills/documents`;
- `script`: the script path within the directory, e.g. `scripts/extract_pdf.py`;
- `args`: argument array (at most 50), passed to the script as-is, without going through a shell;
- `timeoutSec`: time limit, 1–600 seconds, default 60.

解释器按扩展名选:`.py` 用 python3,`.mjs`、`.js` 用 node,`.cjs` 也用 node,`.sh` 用 sh,`.bash` 用 bash(`ScriptManifest.interpreterFor`)。

## 导入的技能

从别处导入的技能(见 `architecture.md`「导入别处的技能」)同步在 `/opt/mika/skills/imported/<名字>/`,`source` 写 `imported/<名字>`。
它们原样保存、没有自己写的清单,Mika 导入时替它生成一份(`SkillDeps.manifest`,只放在沙箱里那份,原文不动):

- 解释器按扩展名,没有扩展名的看 shebang(python、node、bash、sh),写在清单项的 `interpreter` 里。
- 依赖从脚本里扫:Python 的 import(去掉标准库和技能自带的模块,常见的 import 名换成 pip 名,如 `PIL` → `pillow`)、`requirements.txt`、`package.json` 的 dependencies、JS 的 `require` / `import`,还有正文里提到的命令(如 `markitdown`、`bash`)。写成 `apk:<包>`、`py:<pip 名>=<import 名>`、`npm:<包>`。
- 头一次跑这份技能的任一脚本时补装:`apk add`,Alpine 有对应 `py3-<名>` 的优先用它,其余 `pip install --break-system-packages`;npm 包装在 `/opt/mika/node_modules`,技能目录往上找得到。装好的记在进程里,这次运行内不再装;装不上就说缺了什么。装东西要联网,和「允许脚本联网」无关。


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
- `network`: whether network access is needed. When it is `true` and "Allow scripts to use the network" under Settings → Advanced is off (off by default), `run_bundled_script` refuses to run and prompts you to turn it on.

Parsing and the "can it run right now" judgment are in `core/.../knowledge/ScriptManifest.kt`; whether the manifest, the scripts mentioned in the docs and the script files all line up is checked by `BundledScriptsManifestTest`.

## Runtime environment

沙箱基于 Alpine 3.22,`SANDBOX_PACKAGES`(`core/.../cap/sandbox/SandboxPackages.kt`)列出随 APK 自带的软件包,完整清单以那里为准。大致几类:Python 和 Node 运行环境(连同 pip、npm 等打包工具);处理文档和图片的包(如 PDF 取字脚本用的 py3-pypdf、poppler-utils、py3-pillow,以及中文字体);常用命令行工具(如 curl、zip、git、jq);还有让命令按手机当前时区处理本地时间的 tzdata。
这些包在构建时装进随 APK 自带的运行环境(`tools/sandbox/build-runtime.py`,见 `tools/sandbox/README.md`);包有变化时,运行环境的版本随之改变,手机上启动时会自动重新解包。
