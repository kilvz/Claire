---
name: android-settings
display: Android Settings
packages: ["com.android.settings"]
aliases: ["系统设置", "手机设置", "Android Settings", "Settings", "设置"]
sites: []
open: 设置
description: Android system settings for managing network, display, permissions, accounts and system information
---
## What it is
The settings app that comes with Android, package name `com.android.settings`.

## UI
The home page is a list of categories with a search box at the top; tapping a category opens layered sub-pages and detail pages. The names, categories and levels of settings items differ with the system version and phone maker, and some makers add their own entries. The back button's text and appearance change from page to page; whether it returns to the home page is judged from the page title and structure.

## Features
- **Searching settings**: the search box at the top finds a setting directly by name.
- **Toggle settings**: Wi-Fi, Bluetooth, airplane mode, location and so on. A toggle's state is sometimes shown only by color and position, and the UI tree does not necessarily contain explicit 「开/关」 (on/off) text.
- **About phone**: model, system version and so on; the same page may also carry identifiers such as the serial number, IMEI and device name.
- **Permissions, developer options, accounts, security, system updates, install sources, reset**: these really change the device state once modified.

## 已知现象
点击开关会立即切换状态,所以只想知道当前状态时,要读无障碍属性或看截图,不能靠点击。

在 Mika 的任务屏上,有的手机首页列表的条目点了没有反应:华为 Mate X2(HarmonyOS 4.2)上实测,「关于手机」「电池」「系统和更新」这些行按元素、按坐标点都进不去;顶部的搜索框能点开,输入条目名称后点搜索结果就能进。
