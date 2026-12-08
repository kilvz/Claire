# Direct reading and writing of mobile phone data (phonedata)

The model does not need to open the app, but directly reads and writes Android's own data: text messages, call logs, contacts, calendar, health (Health Connect), photos/documents, notification bar, clipboard, device status, location, usage time, installed apps, system settings; it can also change switches, manage apps, and send text messages.

## Tools

| Tools | Risks | What to do |
|---|---|---|
| `phone_data_read` | Read only | `kind` Select a category: sms, sms_thread, call_log, contacts, contact, calendar, health, media, clipboard, device_status, location, app_usage, apps, system_setting, notifications, system_audio |
| `phone_data_write` | Write | sms_insert/sms_mark_read/sms_delete, call_log_delete, contact_save/contact_delete, calendar_save/ calendar_delete, health_write, clipboard, system_setting, toggle(wifi, bluetooth, mobile_data, aircraft, location, nfc, dnd, auto_rotate), app(force_stop, clear_data, disable, enable, uninstall, grant, revoke), screen |
| `sms_send` | Write | Use SmsManager to send text messages, you will wait for the system's sending receipt, up to 30 seconds |

- Deleting, uninstalling, clearing data, and sending text messages will all ask the user first, and the approval level is Irreversible. The gear for other write operations is Change.
- The results of the write operation all bring back the read fields: `before` / `after` / `expected`, `changed`, `verified`, and `state_change_unconfirmed`, based on which the model determines whether it has been changed or not.
- The verification code is not coded. When the model reads `kind=sms`, just set `from` to a few minutes ago.
- `from`, `to` When writing only the date, it is calculated according to the mobile phone time zone: `from` starts from 0:00 of the day, `to` to the end of the day (`parseTimeEnd`). `from` and `to` are written on the same day, and what is read is the whole day. The value with time and timestamp remain as they are (if the time zone is not written, the time zone of the mobile phone is still used).

## Notifications and system sounds

- `kind=notifications` Read existing notifications in the notification bar. When the notification access is connected, it is read from the monitoring service, regardless of whether the active capability is turned on or not; when not connected, the built-in assistant runs `dumpsys notification --noredact` to read it.
- `kind=system_audio` records the sound being played by the mobile phone, `seconds` is 1–600 seconds. The built-in assistant asks the media_projection service as a shell for a screen projection (no pop-up), and uses AudioPlaybackCapture to record, and the speaker will produce sound as usual; if the screen cannot be obtained, REMOTE_SUBMIX will be returned, and the speaker may be silent during recording. The shell on the real Honor phone with Android 14 does not have MANAGE_MEDIA_PROJECTION, but uses REMOTE_SUBMIX.
- The recorded WAV is stored in "Music/Mika", the model is copied into the workspace using copy_device_file, and then handed over to audio_transcribe for transcription.
- For apps that declare that they are not allowed to be recorded (allowAudioPlaybackCapture=false), their sounds cannot be recorded.

## Permissions: Enhancement, no regression

- The required permissions are declared in the manifest (READ_SMS, SEND_SMS, call logs, contacts, location, media, MANAGE_EXTERNAL_STORAGE, PACKAGE_USAGE_STATS, WRITE_SETTINGS, QUERY_ALL_PACKAGES, health.*).
- Before each call, `ShellBroker.ensure` asks the built-in assistant (wireless debugging or Shizuku's shell identity) to fill in the missing permissions with `pm grant` or `appops set`. After being taught once, you will no longer need to go through an assistant.
- Settings → Mobile Operation → Mobile Data → "One-click All Authorization" can grant all authorizations at once and display which groups have not been authorized.
- If the standard interface cannot be written, the assistant will do it as a shell instead, such as writing SMS libraries for non-default SMS apps, `settings put`, `svc`, `pm`, `cmd`, and `dumpsys notification`.
- If the teaching fails and the assistant is not available, return `permission_missing` / `shell_unavailable` truthfully. The model still operates the App interface at this time. None of the original tools (phone_add_calendar_event, phone_system_command, notices_read, SMS verification code login) have been touched.

## code

- core: `core/cap/phonedata/PhoneData.kt`, including tools, PhoneDataPort and capability descriptions; prompt words are in `prompts/{tools,entries,capabilities}/phone*`.
- app: `cap/phonedata/`, where AndroidPhoneData is responsible for distribution, ShellBroker is responsible for authorization, and CommsData, CalendarData, HealthData, DeviceData, and NotificationData each manage one type of data.
- Health data goes through the Health Connect that comes with Android 14, without any dependence. The permission description page uses the `.HealthPermissionsRationale` activity-alias. When the manufacturer leaves the data only in its own app, the result is empty, and the model is changed to open that app.
