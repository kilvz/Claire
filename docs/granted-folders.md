# 手机文件夹

在「设置 › 手机操作 › 文件夹访问」点「添加文件夹」，用系统选择器授权内部存储、外置 SD 卡或网盘中的文件夹。Mika 可以浏览和搜索其中的子文件夹，把普通文件导入当前工作区。点文件夹可以查看位置、编辑或清空简介、重新选择和移除授权。移除后，已导入的工作区副本仍可用。

每个文件夹的「允许写入」默认跟随系统授权。关闭后，通过该授权访问的文件夹及其子文件夹只能浏览、搜索、读取和导入，Mika 无法在里面新建、编辑或导出文本文件。重新选择同一授权仍保留只读设置。系统允许写入时，可以随时重新打开。

「读取下载目录里的文件」默认关闭。打开后，内置助手只读取直接保存在 Download 的普通文件。需要访问 Download/QQ 等子文件夹时，单独用系统选择器授权。助手断开时 Download 暂不可用，重新连接后恢复。系统授权文件夹始终使用各自的持久授权。升级时忽略旧版手填路径和简介，旧版添加的目录需要在设置里用系统选择器重新添加；「读取下载目录里的文件」保持默认关闭。

手机端主任务、机主私聊和定时任务可以使用手机文件。群聊、MCP 和子任务没有该权限。设备不支持 Linux 沙箱时，任务仍可通过已开启的 Download 入口浏览和导入。

## File tools

- `list_device_files` 省略路径或传 `/folders` 列出可用根目录。按位置或提供方区分同名目录，后续操作使用返回的 `/folders/…` 标识。传入目录标识列出直接子项，用 `nextCursor` 继续翻页。
- `update_device_directory_description` 修改与设置页共用的简介。空字符串可清空简介。简介仅帮助定位文件。
- `search_device_files` 传 `path` 搜索一个目录，传 `paths` 搜索多个，省略时搜索本地目录。网盘等提供方须显式指定。各目录共用时间、访问条目和结果预算，返回已搜索、跳过和失败的目录及截断原因。
- `copy_device_file` 将普通文件原样复制到当前工作区的 `/workspace/inbox/`，返回实际文件名和字节数。单文件大小受附件设置限制，同名文件另加编号。虚拟文档需要先由其提供方导出为普通文件。
- `read_file`：接受系统授权目录中的 `/folders/…` 标识，按字节分页读取文本，同时返回整个文件的 SHA-256。
- `write_file`: can create, replace or append text. Creation passes no version; an existing file must be passed the expectedSha256 returned by the previous read, and nothing is written if the version does not match.
- `share_file`：将工作区生成的文本文件保存到 folderPath 指定的位置；已有目标同样要求 expectedSha256。不填 folderPath 时照常把文件交给用户(放进对话,要时存到下载目录)。

Scripts work on the `/workspace/…` copy returned after import. To read and write text directly in a granted directory, pass the `/folders/…` identifier returned by the list to the file tools. Each text read or written in place is at most 1 MiB.

## Implementation and limits

The grant comes from Android's persistable URI permission and is verified each time; UI operations, writes and revocation run serially under the same process lock. Revocation waits for a write that has already started to finish, and later operations are refused. A directory lookup checks at most 2000 entries, duplicate file names are refused for writing, and targets are never chosen by guessing a path.

The original version is checked before an update and the content is read back and verified after writing. Android document providers have no general atomic-replace interface: if a write fails, Claire tries to restore the old content or delete the leftovers created this time; if the restore fails, it reports explicitly that the file may have changed instead of falsely claiming success. Hash checks can detect a modification made after reading, but they cannot stop another app from editing the same file between the final check and the write.

Import uses a streaming copy and reuses the workspace attachment's space check and failure cleanup. Access to a remote document provider takes as long as that provider's own response.
