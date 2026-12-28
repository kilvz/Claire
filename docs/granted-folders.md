# Phone folders

In "Settings › Phone actions › Folder access", tap "Add folder" and use the system picker to grant access to a folder on internal storage, an external SD card or a cloud drive. Claire can browse and search its subfolders and import regular files into the current workspace. Tap a folder to view its location, edit or clear its description, re-select it or remove the grant. After removal, copies already imported into the workspace remain usable.

Each folder's "Allow writes" follows the system grant by default. When turned off, the folder and its subfolders accessed through that grant can only be browsed, searched, read and imported; Claire cannot create, edit or export text files in them. Re-selecting the same grant keeps the read-only setting. When the system allows writes, it can be turned back on at any time.

"Read files in the Download directory" is off by default. When turned on, the built-in assistant only reads regular files saved directly in Download. To access subfolders such as Download/QQ, grant them separately with the system picker. When the assistant is disconnected, Download is temporarily unavailable and recovers after reconnecting. System-granted folders always use their own persistent grants. On upgrade, manually entered paths and descriptions from older versions are ignored; directories added in older versions must be re-added in Settings with the system picker; "Read files in the Download directory" stays off by default.

Phone-side main tasks, owner private chats and scheduled tasks can use phone files. Group chats, MCP and subtasks do not have this permission. When the device does not support the Linux sandbox, tasks can still browse and import through the enabled Download entry.

## File tools

- `list_device_files` omits the path or passes `/folders` to list the available root directories. Directories with the same name are distinguished by location or provider; subsequent operations use the returned `/folders/…` identifier. Pass a directory identifier to list its direct children, and use `nextCursor` to continue paging.
- `update_device_directory_description` modifies the description shared with the Settings page. An empty string clears the description. The description only helps locate files.
- `search_device_files` passes `path` to search one directory, `paths` to search several, and searches local directories when omitted. Providers such as cloud drives must be specified explicitly. All directories share the time, entry-access and result budgets; it returns the directories searched, skipped and failed, along with the truncation reason.
- `copy_device_file` copies a regular file as-is into the current workspace's `/workspace/inbox/`, returning the actual file name and byte count. Single-file size is limited by the attachment setting; files with the same name get an added number. Virtual documents must first be exported as regular files by their provider.
- `read_file`: accepts `/folders/…` identifiers in system-granted directories, reads text in byte-based pages, and also returns the SHA-256 of the whole file.
- `write_file`: can create, replace or append text. Creation passes no version; an existing file must be passed the expectedSha256 returned by the previous read, and nothing is written if the version does not match.
- `share_file`: saves a text file generated in the workspace to the location specified by folderPath; an existing target likewise requires expectedSha256. When folderPath is omitted, the file is handed to the user as usual (placed in the conversation, and saved to the Download directory if requested).

Scripts work on the `/workspace/…` copy returned after import. To read and write text directly in a granted directory, pass the `/folders/…` identifier returned by the list to the file tools. Each text read or written in place is at most 1 MiB.

## Implementation and limits

The grant comes from Android's persistable URI permission and is verified each time; UI operations, writes and revocation run serially under the same process lock. Revocation waits for a write that has already started to finish, and later operations are refused. A directory lookup checks at most 2000 entries, duplicate file names are refused for writing, and targets are never chosen by guessing a path.

The original version is checked before an update and the content is read back and verified after writing. Android document providers have no general atomic-replace interface: if a write fails, Claire tries to restore the old content or delete the leftovers created this time; if the restore fails, it reports explicitly that the file may have changed instead of falsely claiming success. Hash checks can detect a modification made after reading, but they cannot stop another app from editing the same file between the final check and the write.

Import uses a streaming copy and reuses the workspace attachment's space check and failure cleanup. Access to a remote document provider takes as long as that provider's own response.
