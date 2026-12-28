# Sending and receiving WeChat images

The WeChat self private chat channel accepts text, images and multiple images within the same message, and can send back images explicitly exported by a task. Images still belong to the original channel task and do not create a new run state machine.

## Receiving

`WechatMessage.userContent()` merges the text content and preserves the original order of the image list. If a message containing only a text item quotes an image, the image is taken from `ref_msg.message_item` and imported together with the current question. If the message itself carries attachments, only the current attachments are processed; if it only has a quote ID, the original image is looked up among the 512 most recently registered source records for the same WeChat binding and conversation. The original message is registered by `message_id` (or by the first non-empty item-level `msg_id` when that is missing), and the quote is matched by `svr_id` (or by the quoted item's `msg_id` when that is missing). On import, the path, size and SHA-256 are saved atomically; after a restart the file is verified before being handed to the task. If the original image is missing or has changed, ask the user to resend it. `WechatChannel` first validates the currently bound self private chat, and checks the message deduplication ledger before downloading; it does not accept group messages. `WechatApi.downloadImage()` downloads from the WeChat CDN and decrypts according to iLink's AES-128-ECB / PKCS#7 rules.

The host `StoredWechatImages` stages the images one by one and, after Android decode bounds checks and any necessary scaling, calls the existing `Attachments.withTaskFiles` to import them into the current thread workspace. Attachments still use the `AttachmentLines` format, so new tasks, follow-up answers, the persistent queue and `read_file` all reuse the existing path. When the main model does not support images, `read_file` explicitly reports the capability limit according to the existing logic.

After the whole batch imports successfully, first write atomically to the WeChat pending ledger, then hand it to the task, and finally advance the cursor. Replaying pending items uses the original workspace paths and does not download again; the message is acknowledged only after the task is persistently registered. A download or import failure writes a separate failure notification, and the message does not degrade into a text task missing its images. Old imports during pause, rebinding or stop are rolled back for the files in that batch.

Mika 的本地资源限额：每条消息最多 10 张图片，每张下载图片最多 10 MiB（附件大小上限更小时按它，规则见 `ChannelImagePolicy`，四个渠道共用）；这是客户端限额，不是微信服务端的限制。入站图片需可由 Android 解码，原始像素最多 64 MiPixels，解码时有界采样；交给任务的图片最多 5 MiB、最长边 4096 像素。普通 PNG/JPEG/WebP 在无需调整时保留原字节；GIF 作为静态图片导入。微信媒体引用和密钥不写入任务提示词，CDN 请求不带 Bot 鉴权。

## Replying

用户要求回传的截图可用 `phone_screenshot` / `web_screenshot` 的 `savePath` 保存为工作区内的 PNG，再调用 `share_file` 交给用户。无视觉能力的主模型也可保存截图；截图保护和屏幕访问门禁与原工具一致。

`TaskService` 从本次运行真实的 `SharedFile` 导出记录中挑选图片，不解析最终回答中的任意文件路径。`ResultDelivery` 先持久化文字和每张图片的独立送达记录，再逐项发送。`WechatChannel` 只读取 MediaStore 导出 URI 或放在对话里的文件地址(`attachfiles` 提供方的 `/kept/` 下)，核对大小和已有 SHA-256，随后调用 `getuploadurl`、上传加密图片、重新验证绑定状态，并通过 `sendmessage` 发送 `image_item`。

A failed upload is recorded as Failed; when the image message has already been sent but the response is uncertain, it is recorded as Uncertain. Recovery sends only Pending items and does not resend Delivered or Uncertain items; a failure or uncertainty on any image never marks the whole batch result as fully delivered. Each image itself is at most 10 MiB; valid image formats are checked by content signature.

## Verification entry points

- Core: `WechatImagesTest` verifies encryption interoperability, CDN upload and download, media request construction, authentication isolation, size limits and cancellation; `ScreenshotExportTest` verifies screenshot saving and protection.
- App JVM: `WechatImageFilesTest` and `WechatImageChannelTest` verify real file import, message replay, failure notifications, binding changes and image replies; `ResultDeliveryTest`, `FileOutboxStoreTest` and `RunRecoveryTest` cover separate delivery and restart recovery.
- Device: `WechatImagePreparationTest` checks Android image decoding and sampling. Without a device, this test is only compiled, which does not mean it actually ran.
- WeChat joint debugging: send a single image in the self private chat, send text plus multiple images and have Claire read them; request a screenshot and send it back; pause/rebind during download; test failure and restart recovery. This needs a real binding and a phone; MockWebServer tests do not replace this acceptance.

The protocol basis is the Tencent official plugin [Tencent/openclaw-weixin](https://github.com/Tencent/openclaw-weixin/tree/0ad1ae91347a938f52f1e4e2abd6dcda51e05f9e): its [protocol document](https://github.com/Tencent/openclaw-weixin/blob/0ad1ae91347a938f52f1e4e2abd6dcda51e05f9e/docs/protocol_zh_CN.md), upload/download and image message construction implementation. Claire interoperates with its own Kotlin client, with no new OpenClaw runtime dependency.
