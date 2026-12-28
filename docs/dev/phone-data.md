# Direct reading and writing of mobile phone data (phonedata)

The model does not need to open the app, but directly reads and writes Android's own data: text messages, call logs, contacts, calendar, health (Health Connect), photos/documents, notification bar, clipboard, device status, location, usage time, installed apps, system settings; it can also change switches, manage apps, and send text messages.

## Tools

| Tools | Risks | What to do |
|---|---|---|
| `phone_data_read` | Read-only | `kind` picks one category: sms, sms_code, sms_thread, call_log, contacts, contact, calendar, health, media, clipboard, device_status, location, app_usage, app_storage, apps, system_setting, notifications, system_audio |
| `phone_data_write` | Write | sms_insert/sms_mark_read/sms_delete, call_log_delete, contact_save/contact_delete, calendar_save/ calendar_delete, health_write, clipboard, system_setting, toggle(wifi, bluetooth, mobile_data, aircraft, location, nfc, dnd, auto_rotate), app(force_stop, clear_data, disable, enable, uninstall, grant, revoke), screen |
| `sms_send` | Write | Use SmsManager to send text messages, you will wait for the system's sending receipt, up to 30 seconds |

- The approval tier for delete, uninstall, clear data, and sending SMS is Irreversible; other write operations are Change. Only uninstall and clear data ask the user first; sending SMS and deleting a single SMS / call log / contact / calendar entry are done directly (tasks started in group chats, MCP, and subtasks do not do Irreversible ones).
- The results of the write operation all bring back the read fields: `before` / `after` / `expected`, `changed`, `verified`, and `state_change_unconfirmed`, based on which the model determines whether it has been changed or not.
- SMS verification code: when a login or similar needs a verification code, after the model taps the app's "Get verification code", it reads `kind=sms_code`: first look at those received in the last 2 minutes; if there are none, check once per second, waiting at most `seconds` seconds (default 60), returning the code, sender, and original text from the latest SMS containing a verification code; `query` can restrict to SMS from a particular app or service name; the model fills in the code itself. The code recognition rules are in `VerificationCode` (4–8 digits next to words like the Chinese terms for "verification code", "check code", "dynamic code", code, OTP). Verification codes are not redacted, work on all Android phones, and need no settings; the old "SMS verification code login" that required registering the app and control IDs first has been retired.
- `from`, `to` When writing only the date, it is calculated according to the mobile phone time zone: `from` starts from 0:00 of the day, `to` to the end of the day (`parseTimeEnd`). `from` and `to` are written on the same day, and what is read is the whole day. The value with time and timestamp remain as they are (if the time zone is not written, the time zone of the mobile phone is still used).

## Notifications and system sounds

- `kind=notifications` Read existing notifications in the notification bar. When the notification access is connected, it is read from the monitoring service, regardless of whether the active capability is turned on or not; when not connected, the built-in assistant runs `dumpsys notification --noredact` to read it.
- `kind=system_audio` records the sound being played by the mobile phone, `seconds` is 1–600 seconds. The built-in assistant asks the media_projection service as a shell for a screen projection (no pop-up), and uses AudioPlaybackCapture to record, and the speaker will produce sound as usual; if the screen cannot be obtained, REMOTE_SUBMIX will be returned, and the speaker may be silent during recording. The shell on the real Honor phone with Android 14 does not have MANAGE_MEDIA_PROJECTION, but uses REMOTE_SUBMIX.
  - The recorded WAV is stored in "Music/Claire"; the model copies it into the workspace with copy_media_to_workspace, then hands it to audio_transcribe for transcription.
- For apps that declare that they are not allowed to be recorded (allowAudioPlaybackCapture=false), their sounds cannot be recorded.

## Permissions: Enhancement, no regression

- The required permissions are declared in the manifest (READ_SMS, SEND_SMS, call logs, contacts, location, media, MANAGE_EXTERNAL_STORAGE, PACKAGE_USAGE_STATS, WRITE_SETTINGS, QUERY_ALL_PACKAGES, health.*).
- Before each call, `ShellBroker.ensure` asks the built-in assistant (wireless debugging or Shizuku's shell identity) to fill in the missing permissions with `pm grant` or `appops set`. After being taught once, you will no longer need to go through an assistant.
- Once a permission operation (appops) has been set, it is remembered and no longer goes through the assistant; when a read or write hits a SecurityException, that record is not trusted — grant it again and retry (the user or the system may have turned it off again).
- When reading installed apps (`apps`, `app_storage`), a list containing only Claire itself does not count as a successful read: any Android has at least system components, so seeing only itself means the system is not allowing the app list to be read. In that case a SecurityException is thrown, the grant-and-retry above is used, and if it still fails, `permission_missing` is reported.
- Some systems add an extra "read app list" runtime permission (`com.android.permission.GET_INSTALLED_APPS`, Nubia, Xiaomi, etc.): when the system defines this permission, the `Apps` and `Usage` groups include it and the assistant fills it in with `pm grant`; stock Android does not have this permission, so it is not counted. Measured on Nubia Android 16: without the grant, `getInstalledApplications` returns only itself, while `queryIntentActivities` (launcher entries) is unaffected.
- Every time the built-in assistant connects, `PhoneDataAutoGrant` fills in all the permission groups at once through it, without taking up a row in settings.
- If the standard interface cannot be written, the assistant will do it as a shell instead, such as writing SMS libraries for non-default SMS apps, `settings put`, `svc`, `pm`, `cmd`, and `dumpsys notification`.
- When the grant cannot be made and the assistant is not available either, `permission_missing` / `shell_unavailable` is returned truthfully. The model then operates the app's UI as before. The existing tools (phone_add_calendar_event, phone_system_command, notices_read) are untouched.

## code

- core: `core/cap/phonedata/PhoneData.kt`, including tools, PhoneDataPort and capability descriptions; prompt words are in `prompts/{tools,entries,capabilities}/phone*`.
- app: `cap/phonedata/`, where AndroidPhoneData is responsible for distribution, ShellBroker is responsible for authorization, and CommsData, CalendarData, HealthData, DeviceData, and NotificationData each manage one type of data.
- Health data goes through the Health Connect that comes with Android 14, without any dependence. The permission description page uses the `.HealthPermissionsRationale` activity-alias. When the manufacturer leaves the data only in its own app, the result is empty, and the model is changed to open that app.
