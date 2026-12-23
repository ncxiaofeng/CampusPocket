package com.ecut.campuspocket.data.parcel

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * 系统分享（`ACTION_SEND`）快递文本的一次性事件总线。
 *
 * 系统分享可能发生在 App 尚未启动、或快递页尚未打开时，因此用带缓冲的 Channel 暂存；
 * 快递页订阅后逐条取出并交给 [ParcelRepository.ingestText] 解析，消费即止。
 */
object ParcelImportBus {

    private val channel = Channel<String>(Channel.BUFFERED)

    val events: Flow<String> = channel.receiveAsFlow()

    fun offer(text: String?) {
        val clean = text?.trim().orEmpty()
        if (clean.isNotEmpty()) {
            channel.trySend(clean)
        }
    }
}
