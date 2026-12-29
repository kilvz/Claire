# AGENTS.md

Instructions for agents and maintainers working in this repository.

## What this repository is

Claire is an Android assistant app (application ID `com.kilv.claire`, source namespace `com.wangzan101.mika`) with a pure-Kotlin `:core` module and an Android `:app` module. It is a fork of upstream Mika (`wangzan101/Mika`) and is distributed from `kilvz/Claire`.

## Hard rules: porting upstream Mika into Claire

1. **Every Chinese comment MUST be translated to English.** This applies everywhere: app/core source, tests, test fixtures, resources (including comments in `res/values-*`), Gradle/build scripts, tools, companions, plugins, prototypes, docs and generated-file headers. No exceptions; never add a file to `tools/english/allowlist.txt` just to silence comments.

2. **Every Chinese System Prompt MUST be translated to English.** All prompts in `core/src/main/resources/prompts/**` — system, roles, capabilities, tools, feedback, persona, skills and knowledge instructions — must contain English prose. Port upstream prompt changes faithfully in meaning and behavior, but the prompt text itself must be English, keep the same behavior as Mika, and must never force or default the AI to Chinese; the AI must not be told to speak Chinese unless the user themselves uses Chinese. The prompt must not make the AI likely to answer in Chinese for non-Chinese users.

3. **All Chinese tools, functions, commands, messages, error strings and code MUST be English** unless one of the exceptions below applies:
   - Chinese is **UI localization data** shown only when the app/UI language is Chinese (`values-zh`, `values-b+zh+Hant`, language-keyed assets where the Chinese entry is selected only for Chinese);
   - Chinese is **UI-related matching data** needed to recognize Chinese screens, buttons, notifications, speech or user commands (for example `UiWords`, `IncomingCallType`, `LoginProbe`, Chinese aliases/terms in knowledge/skills, quoted on-screen labels in knowledge);
   - Chinese is **required for Chinese-specific functionality** when the user selected Chinese in preferences or the device/system language is Chinese;
   - Chinese is preserved **legacy/byte-identical stored data** needed to read old records or match old values (for example `CallMsg.zh`, legacy markers, migration fixtures), with a test proving it;
   - Chinese is in **tests/eval data** used specifically to exercise Chinese input or behavior.

   Everything else — comments, docs, prompts, prose, identifiers in new code, CLI/tool help, error messages, sample content, skill examples, knowledge explanations — must be English.

4. **Non-Chinese UI and base resources must contain no Chinese text.** English `values/` and non-Chinese locale folders (`values-ar`, `values-fa`, `values-ug`, `values-b+ug+Latn`, etc.) must not contain Chinese characters in strings or comments. Chinese UI belongs only in Chinese localization folders. Language-picker names are shown in the current UI language (no Chinese in English UI). Japanese localization is separate.

5. **Skills, knowledge and sample content must not encourage Chinese output.**
   - Translate `SKILL.md` bodies, headings, placeholders and examples to English.
   - Translate bundled mini-app examples, sample data and knowledge prose to English.
   - Keep Chinese only in hidden matching metadata (`aliases`/`terms`), quoted Chinese UI labels explicitly marked as matching labels with English glosses, or Chinese-specific test data.
   - Product name is always **Claire**; keep upstream Mika credits/NOTICE only.

6. **Docs, changelog and release notes must be English-only.** `README.md`, `VERSION.md`, `docs/**`, `openspec/**`, `.github/**`, issue/PR templates and release notes: English only; describe user-facing changes without upstream names, handles, PR links or "Full Changelog" links. Design prototype HTML and media SVGs must also be translated and rebranded.

7. **Keep functional Chinese only when required; preserve it byte-identically.** Matching tables, legacy stored values, Chinese regex patterns, Chinese app names and quoted UI labels may stay only for the functional reasons above. Do not rename or translate them casually if they affect Chinese-specific behavior; change only with a migration/compatibility plan and tests.

8. **Versioning rule (SemVer `a.b.c`):**
   - `c` — patch / minor fixes (`4.0.0` → `4.0.1`)
   - `b` — new feature or functionality (`4.0.0` → `4.1.0`)
   - `a` — major / breaking change (`4.0.0` → `5.0.0`)

   An upstream port bumps based on what the ported commits actually contain: fixes → `c`, new functionality → `b`, breaking/major change only → `a`. Never bump `a` merely because upstream moved. In the same port, update `VERSION.md` Base version to the new upstream commit, bump `versionCode`, and update release notes.

9. **Mandatory checks before every push:**
   ```bash
   python tools/english/check.py
   python tools/i18n/translations.py check
   ```
   The English check must cover comments in `app/src/main`, `core/src/main`, tests, `res/values-*` comments, docs/prompts/skills/knowledge/examples, prototypes and tools/companions/plugins where applicable. Fix violations rather than widening the allowlist. Also regenerate affected generated data/goldens (`./gradlew updateReadme`, model catalog, snapshots) and get CI green.

10. **Release and licensing invariants:** keep upstream Apache-2.0 `LICENSE`/`NOTICE` credits, third-party notices and complete corresponding sources; publish `Claire-<version>-gpl-sources.tar.gz` with every release.

## UI translations

New UI strings must be added to English (`values/`) and to all 14 UI languages: `values-zh`, `values-b+zh+Hant`, `values-ja`, `values-ko`, `values-es`, `values-pt`, `values-ru`, `values-tr`, `values-ar`, `values-fa`, `values-in`, `values-vi`, `values-ug`, `values-b+ug+Latn`. Placeholders, plural forms and item counts must match.

## Builds and releases

Do not build Android locally unless the environment already has the Android SDK configured. Use GitHub Actions/CI for Kotlin/Android compilation and tests.

Releases use tags `vX.Y.Z`. Release assets are `Claire-<version>.apk`, `Claire-<version>-gpl-sources.tar.gz` and `SHA256SUMS.txt`. Update `app/build.gradle.kts`, `VERSION.md` and the release body in `.github/workflows/release.yml` together, then tag and verify the published APK, source archive and checksum.
