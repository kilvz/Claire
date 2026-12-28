---
name: google-drive
display: Google Drive
packages: ["com.google.android.apps.docs"]
aliases: ["Google Drive", "Google 云端硬盘", "Google 雲端硬碟", "谷歌云端硬盘", "谷歌云盘", "Google 云盘", "云端硬盘", "雲端硬碟", "drive"]
open: Google Drive
description: Google Drive: view, upload, search, share, and use files offline
---
## What it is
Google Drive (Google Cloud Drive) is Google's cloud storage app, package name `com.google.android.apps.docs`. You can view and upload files, create new Google Docs/Sheets/Slides, and share files and folders. Editing Google Docs, Google Sheets, and Google Slides is handled by separate apps (package names `com.google.android.apps.docs.editors.docs`, `com.google.android.apps.docs.editors.sheets`, `com.google.android.apps.docs.editors.slides`).

## Interface
The bottom navigation has four tabs: 「首页 (Home)」「已加星标 (Starred)」「共享 (Shared)」「文件 (Files)」.
- **首页 (Home)**: the top has the search entry, and the top-right corner has the account avatar (tap to switch or manage accounts). The body is split into two sub-tabs, 「推荐 (Suggested)」 and 「活动 (Activity)」: Suggested lists files and folders you may need, and Activity lists items by recent changes and actions.
- **已加星标 (Starred)**: files and folders you manually starred.
- **共享 (Shared)**: files and folders others shared with you, and those you shared with others.
- **文件 (Files)**: the full file list, split into two sub-tabs, 「我的云端硬盘 (My Drive)」 and 「计算机 (Computer)」; 「计算机」 lists files and folders synced from Drive for desktop on your computer.
- **「新建」 (New) (+) button**: the "+" in the bottom-right corner; tapping it offers Upload, New folder, and New Google Docs/Google Sheets/Google Slides; Scan is at the Camera entry in the bottom-right corner.
- The top-left corner is the menu button (drawer), with entries such as 「离线 (Offline)」 and 「设置 (Settings)」.
- To the right of files and folders is the 「更多操作」 (More actions) (⋮) menu: add star, share, make available offline, etc.

## Features
- **Upload files**: tap 「新建 (New)」 at the bottom right → 「上传 (Upload)」, then pick files in the system file picker. Uploaded files land in 「我的云端硬盘 (My Drive)」 unless you move them to another folder.
- **Search**: type a name or keyword in the top search box (Search in Drive); narrow results with filter chips such as Type, People (owner), Modified (date), and advanced search syntax like `title:`, `type:`, `is:starred`, `owner:` is also supported.
- **Share**: file 「更多操作」 → 「共享 (Share)」, add contacts or copy a link; you can set view, comment, or edit permissions.
- **Star**: file 「更多操作」 → 「添加星标 (Add to starred)」; afterwards you can find it under the 「已加星标」 (Starred) tab.
- **Offline use**: file 「更多操作」 → 「设为可离线使用 (Make available offline)」; then view it under 「菜单 → 离线 (Offline)」.
- **Data usage**: menu → 「设置 (Settings)」 → 「数据用量 (Data usage)」, where you can turn on 「仅通过 Wi-Fi 传输文件 (Transfer files only over Wi-Fi)」 (this switch only appears when the device has mobile data available).

## Known behaviors
- If no Google account is signed in on the device, opening the app first asks you to sign in or pick an account; without signing in you can't see the contents of 「我的云端硬盘」 (My Drive).
- When multiple Google accounts are signed in on the phone, the avatar in the top-right corner of the home screen is the entry point for switching accounts; each account has its own separate Drive.
- The 「共享」 (Shared) page lists both items others shared with you and items you shared out; read the note on each entry to tell them apart.
- Uploaded files count against the account's Google storage quota (Gmail, Google Photos, and WhatsApp backups on Android share the same quota).
- Google Docs, Google Sheets, and Google Slides files open in their own separate apps.
