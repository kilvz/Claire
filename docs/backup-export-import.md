# Backup & data (Settings › Backup & data)

Export all data into a plain ZIP file, or restore from such a file. The ZIP is intentionally unencrypted: it is just a plain file you hand to a new installation.

## Why a backup is needed

Key-type data (API keys, custom request header values, account tokens, proxy passwords, unlock credentials, etc.) is encrypted with AES-GCM using AndroidKeyStore keys; uninstalling invalidates those keys, so copying the files as-is to a new installation with a different signature won't be readable. Export can only be done while the old installation still exists: only the KeyStore keys it holds can decrypt them.

## Android system backup and device migration

Non-secret data (conversations, memory and user profile, task summaries, proactive capability topics, contacts and summaries, call records, call personas, templates and rules, skills, settings, etc.) is stored in plaintext on the device and travels to the new phone with Android's system backup and device migration when switching phones (`allowBackup` in `AndroidManifest.xml`, rules in `res/xml/data_extraction_rules.xml`, and `res/xml/backup_rules.xml` for Android 11 and below). This data used to be encrypted with KeyStore too; after the upgrade, on first launch it is rewritten as plaintext and the old keys are deleted (`PlainData`).

System backup does not include: the key-type data above (re-enter after switching phones), notification text (encrypted, kept for at most two days), call recordings, the Linux sandbox, offline voice packs, library attachments, WebView data; cloud backup additionally excludes run records (there is a size limit), while device migration includes them. To take the keys with you, use the export below.

## What it does

`BackupEngine` walks the app's files directory and SharedPreferences, decrypts each encrypted file with its own KeyStore key, and packs the plaintext plus a `manifest.json` (backup format version 1) into a ZIP. Import first validates the whole ZIP (manifest, version, entry list, paths), then re-encrypts each key-type item with the new installation's KeyStore keys.

## What's in the backup

Everything in the files directory and SharedPreferences except the directories listed below, including:

- Provider and model keys, chats, personas, skills, memory, task run records (without screenshots), proactive service data, scheduled plans.
- Mini apps and their data (each mini app's database is flushed to disk before export).
- Bound channel accounts: WeChat, Telegram, Discord, Slack.
- Connection credentials: the token the computer uses to connect to the Claire MCP service, relay pairing, MCP server credentials, network proxy and container proxy settings.
- Device unlock credentials (if set, the PIN or password Claire uses to unlock the phone) and project environment variables.
- Settings, including web search / web reading keys, voice accounts, call records and call settings, device directory settings, and the app language.

All of the above is plaintext inside the ZIP.

## What's not in the backup

- Directories that are large or only meaningful to this phone and are intentionally not backed up (`BackupEngine.excludedDirs`; on import, these directories on the new installation are also kept as-is):
  - `sandbox`: sandbox workspace;
  - `library-attachments`: library attachments;
  - `voice-models`: offline voice packs (download again after restore);
  - `call-recordings`: call recordings;
  - `runs/*/screens`: screenshots saved for each task run (the run records themselves are backed up).
- Wireless debugging pairing (not in the files directory; pair again after import) and the accessibility service toggle (turn it back on in Android settings).
- Caches and WebView data (cookies, website storage): they are not in the files directory.

Provider keys or encrypted preference values that cannot be decrypted are skipped (recorded in the manifest as `skippedProviderKeys` / `skippedPrefs`); the export still completes, and the screen says how many items were skipped. If any other encrypted file cannot be decrypted, the whole export fails.

## Limits

- **128 MB limit.** If the exported data exceeds 128 MB, the export stops with an error; import also rejects ZIPs whose contents exceed 128 MB (entries are extracted one by one to a temporary directory, with the size counted as they are extracted, and writing only begins after everything passes validation).
- **Newer-version backups are rejected.** A backup exported by a newer Claire than the current installation is not imported; the screen tells you to upgrade Claire first. Backups with an unrecognized format version are rejected too.
- **Replace all.** If this installation already has chats or providers, import asks you to confirm "Replace all"; files not in the backup are deleted (except the directories not backed up above).
- **Overwrite same-name files.** If there are no chats or providers, but files in the backup would overwrite existing local files with different content (preferences are compared by value, other files by plaintext), import asks you to confirm "Import and overwrite"; only files present in the backup are replaced, and files unique to this device are kept. Corrupted local preferences also count as different, so you can confirm and restore them from the backup. The app itself also writes some state (time zone, update check records, etc.), so restoring a backup on a phone that has been used — including a freshly installed one — will usually ask this once.

All keys in the ZIP are plaintext. The screen reminds users to keep it safe, not share it, and delete it after import. Nothing is uploaded anywhere.

## After import

Providers, chats and memory are read once at startup and cached in memory, so restored data only takes effect after a restart. The import dialog offers a button to close the app; the user reopens the app, re-pairs wireless debugging, and turns the accessibility service back on.

## Code

- `app/src/main/java/com/wangzan101/mika/backup/BackupEngine.kt`: the ZIP engine, excluded directories, encrypted file registry, size limit and manifest. Pure JVM, no Android APIs; unit tests run with a fake `KeyCipher`.
- `app/src/main/java/com/wangzan101/mika/backup/BackupPrefs.kt`: the single registry of SharedPreferences values stored as base64 ciphertext (either the whole value is ciphertext, or each value in a JSON object is ciphertext), plus the XML transformation that decrypts on export and re-encrypts on import.
- `app/src/main/java/com/wangzan101/mika/backup/ui/BackupScreen.kt`: the settings screen (export via the system file picker; on import, confirm "Replace all" or "Import and overwrite" as the engine requires).
- `app/src/test/java/com/wangzan101/mika/backup/BackupEngineTest.kt`: round trip with two different keys, corrupted ZIP, future format version, import overwriting existing data.
