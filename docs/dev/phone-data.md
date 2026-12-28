# Direct reading and writing of mobile phone data (phonedata)

The model does not need to open the app, but directly reads and writes Android's own data: text messages, call logs, contacts, calendar, health (Health Connect), photos/documents, notification bar, clipboard, device status, location, usage time, installed apps, system settings; it can also change switches, manage apps, and send text messages.

## Tools

| Tools | Risks | What to do |
|---|---|---|
| `phone_data_read` | 只读 | `kind` 选一类：sms、sms_code、sms_thread、call_log、contacts、contact、calendar、health、media、clipboard、device_status、location、app_usage、app_storage、apps、system_setting、notifications、system_audio |
| `phone_data_write` | Write | sms_insert/sms_mark_read/sms_delete, call_log_delete, contact_save/contact_delete, calendar_save/ calendar_delete, health_write, clipboard, system_setting, toggle(wifi, bluetooth, mobile_data, aircraft, location, nfc, dnd, auto_rotate), app(force_stop, clear_data, disable, enable, uninstall, grant, revoke), screen |
| `sms_send` | Write | Use SmsManager to send text messages, you will wait for the system's sending receipt, up to 30 seconds |

- 删除、卸载、清数据、发短信的审批档位是 Irreversible，其它写操作的档位是 Change。只有卸载、清数据先问用户；发短信、删一条短信／通话记录／联系人／日程直接做（群聊里起的任务、MCP、子任务不做 Irreversible 的）。
- The results of the write operation all bring back the read fields: `before` / `after` / `expected`, `changed`, `verified`, and `state_change_unconfirmed`, based on which the model determines whether it has been changed or not.
- 短信验证码：登录等要验证码时，模型点了 App 的「获取验证码」后读 `kind=sms_code`：先看最近 2 分钟收到的，没有就每秒看一次，最多等 `seconds` 秒（默认 60），返回最新一条带验证码短信里的码、发件人和原文，`query` 可以只看某个 App 或服务名的短信；模型自己把码填进去。认码规则在 `VerificationCode`（验证码、校验码、动态码、code、OTP 这类字旁边的 4–8 位数字）。验证码不打码，所有安卓手机通用，不用任何设置；原来那套要先登记 App、控件 ID 的「短信验证码登录」已退役。
- `from`, `to` When writing only the date, it is calculated according to the mobile phone time zone: `from` starts from 0:00 of the day, `to` to the end of the day (`parseTimeEnd`). `from` and `to` are written on the same day, and what is read is the whole day. The value with time and timestamp remain as they are (if the time zone is not written, the time zone of the mobile phone is still used).

## Notifications and system sounds

- `kind=notifications` Read existing notifications in the notification bar. When the notification access is connected, it is read from the monitoring service, regardless of whether the active capability is turned on or not; when not connected, the built-in assistant runs `dumpsys notification --noredact` to read it.
- `kind=system_audio` records the sound being played by the mobile phone, `seconds` is 1–600 seconds. The built-in assistant asks the media_projection service as a shell for a screen projection (no pop-up), and uses AudioPlaybackCapture to record, and the speaker will produce sound as usual; if the screen cannot be obtained, REMOTE_SUBMIX will be returned, and the speaker may be silent during recording. The shell on the real Honor phone with Android 14 does not have MANAGE_MEDIA_PROJECTION, but uses REMOTE_SUBMIX.
  - 录好的 WAV 存在「音乐/Mika」里，模型用 copy_media_to_workspace 拷进工作区，再交给 audio_transcribe 转写。
- For apps that declare that they are not allowed to be recorded (allowAudioPlaybackCapture=false), their sounds cannot be recorded.

## Permissions: Enhancement, no regression

- The required permissions are declared in the manifest (READ_SMS, SEND_SMS, call logs, contacts, location, media, MANAGE_EXTERNAL_STORAGE, PACKAGE_USAGE_STATS, WRITE_SETTINGS, QUERY_ALL_PACKAGES, health.*).
- Before each call, `ShellBroker.ensure` asks the built-in assistant (wireless debugging or Shizuku's shell identity) to fill in the missing permissions with `pm grant` or `appops set`. After being taught once, you will no longer need to go through an assistant.
- 权限操作（appops）设过一次就记下，之后不再经过助手；读写碰到 SecurityException 时不信这个记录，再补一次、再试一次（用户或系统可能把它又关掉了）。
- 读已装应用（`apps`、`app_storage`）时，列表里只有 Mika 自己不算读到：任何安卓上至少还有系统组件，只看得见自己说明系统不让读应用列表。这时抛 SecurityException，走上面的补授权重试，仍不行报 `permission_missing`。
- 有的系统另加「读取应用列表」运行时权限（`com.android.permission.GET_INSTALLED_APPS`，努比亚、小米等）：系统里定义了这项权限时，`Apps`、`Usage` 两组把它算进去，由助手 `pm grant` 补上；原版安卓没有这项权限，不算。努比亚安卓 16 上实测：没授权时 `getInstalledApplications` 只返回自己，`queryIntentActivities`（桌面入口）不受影响。
- 内置助手每次连上，`PhoneDataAutoGrant` 就经它把各组权限一次补齐，不占设置里的一行。
- If the standard interface cannot be written, the assistant will do it as a shell instead, such as writing SMS libraries for non-default SMS apps, `settings put`, `svc`, `pm`, `cmd`, and `dumpsys notification`.
- 授不上、助手也不在时，如实返回 `permission_missing` / `shell_unavailable`。模型这时照旧去操作 App 的界面。原有的工具（phone_add_calendar_event、phone_system_command、notices_read）一个没动。

## code

- core: `core/cap/phonedata/PhoneData.kt`, including tools, PhoneDataPort and capability descriptions; prompt words are in `prompts/{tools,entries,capabilities}/phone*`.
- app: `cap/phonedata/`, where AndroidPhoneData is responsible for distribution, ShellBroker is responsible for authorization, and CommsData, CalendarData, HealthData, DeviceData, and NotificationData each manage one type of data.
- Health data goes through the Health Connect that comes with Android 14, without any dependence. The permission description page uses the `.HealthPermissionsRationale` activity-alias. When the manufacturer leaves the data only in its own app, the result is empty, and the model is changed to open that app.
