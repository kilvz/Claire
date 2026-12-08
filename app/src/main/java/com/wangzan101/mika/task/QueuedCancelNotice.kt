package com.wangzan101.mika.task

import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.RunDeliveryIds

/**
 *The channel task that was canceled in the queue owes a "stopped" message to the channel: a "Thinking" placeholder was sent when the channel task was registered, and the placeholder is recorded as a task.、
 *It will only be deleted when the results and questions are delivered; the canceled ones in the queue will not start or run the closing section, and this section will be kept until the space is filled.。
 *The number contains the task number ([RunDeliveryIds.result]). The platform finds and deletes it according to the registration confirmation rules; the statement is the same as that of being stopped after starting a run.。
 */
internal fun queuedCancelDelivery(peer: ChannelPeer, runKey: String, threadId: String): Delivery.Result =
    TaskService.resultDelivery(RunDeliveryIds.result(runKey), threadId, TaskState.Cancelled, null)
