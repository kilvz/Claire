# AGENTS.md

Instructions for agents and maintainers working in this repository.

## What this repository is

Claire is an Android assistant app (package `com.wangzan101.mika`) with a pure-Kotlin `:core` module and an Android `:app` module. It is a fork of upstream Mika (`wangzan101/Mika`) and is distributed from `kilvz/Claire`.

## Language policy

The product source is English-only. Write prompts, UI text, code comments, identifiers, constants, documentation, commit messages and release notes in English.

Chinese is allowed only where it is data rather than product copy:

- Localization resources under `app/src/main/res/values-*`, and language-keyed assets such as `app/src/main/assets/chat/empty_ideas.json` and `app/src/main/assets/mcp/catalog.json`.
- Matching tables for Chinese screens, speech, notifications and messages (for example recognizing a Chinese “send” button or a Chinese memory request).
- Legacy or vendor values that must stay byte-identical (old call greetings, old run-record markers, vendor voice names).
- Text generated at runtime for a user who chose Chinese.
- Tests that exercise Chinese input or Chinese data.

Everything else must be translated, including strings inside files that are otherwise allowlisted for functional Chinese. Never add a file to `tools/english/allowlist.txt` just to silence a display string, prompt or comment. The checker still enforces English comments in allowlisted files and now checks the base `app/src/main/res/values/` folder as well.

Run before every push:

```bash
python3 tools/english/check.py
python3 tools/i18n/translations.py check
```

New UI strings must be added to English (`values/`) and to all 14 UI languages: `values-zh`, `values-b+zh+Hant`, `values-ja`, `values-ko`, `values-es`, `values-pt`, `values-ru`, `values-tr`, `values-ar`, `values-fa`, `values-in`, `values-vi`, `values-ug`, `values-b+ug+Latn`. Placeholders, plural forms and item counts must match.

## Porting upstream commits

Every upstream port must leave the fork English-only. When merging, cherry-picking or copying an upstream change:

1. Read the whole upstream diff, not only the feature files. Upstream often adds Chinese comments, prompt text, self-check constants, confirmation strings, documentation and new UI strings in the same commit.
2. Translate all new comments, prompts, user-visible constants and documentation to English. Keep only the functional Chinese described above.
3. Keep the fork’s English copy and Claire branding when upstream wording or branding differs. Do not reintroduce upstream product names, URLs or Chinese defaults.
4. Add or update translations for every new or changed UI string in all 13 UI language folders. Do not rely on upstream having shipped every language; complete the missing ones.
5. Re-check generated data that depends on prompt bytes, especially `core/src/test/resources/prompt-surface/sizes.txt` and `layers/sizes.txt`. Fork prompts differ from upstream, so regenerate or correct the fork values instead of copying upstream goldens.
6. Re-check legacy migrations. If a stored Chinese value is compared or replaced, keep the legacy value byte-identical and add/keep a test.
7. Search the resolved tree for Han characters outside localization, tests, legacy/vendor data and matching tables, then run the two checks above.
8. Describe the port in release notes only by what changed for users; no upstream names, handles, PR links or “Full Changelog” links.

## Builds and releases

Do not build Android locally unless the environment already has the Android SDK configured. Use GitHub Actions/CI for Kotlin/Android compilation and tests.

Releases use tags `vX.Y.Z`. Release assets are the universal `Claire-<version>.apk` and `SHA256SUMS.txt`. Update `app/build.gradle.kts`, `VERSION.md` and the release body in `.github/workflows/release.yml` together, then tag and verify the published APK and checksum.
