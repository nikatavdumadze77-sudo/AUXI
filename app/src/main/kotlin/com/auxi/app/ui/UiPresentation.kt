package com.auxi.app.ui

import com.auxi.app.TransferVisualStage

internal fun operationStatus(
    connecting: Boolean,
    approvalPending: Boolean,
    pairingPending: Boolean,
    busy: Boolean,
    stage: TransferVisualStage,
    sending: Boolean,
    discovering: Boolean,
    discoveryError: String?,
    discoveryMessage: String,
    hasPeers: Boolean,
    message: String? = null,
    connectingName: String? = null
): String? = when {
    connecting -> connectingName?.takeIf { it.isNotBlank() }?.let { "Connecting to $it…" } ?: "Connecting…"
    approvalPending -> "Waiting for approval"
    pairingPending -> "Confirm pairing code"
    stage == TransferVisualStage.TRANSFERRING -> if (sending) "Sending…" else "Receiving…"
    busy -> message ?: "Establishing connection…"
    discovering && discoveryError != null -> discoveryMessage
    discovering && !hasPeers -> "Searching nearby…"
    discovering -> null
    else -> null
}

/** Map technical callbacks to a small set of readable interface messages. */
internal fun friendlyOperationMessage(message: String): String? = when {
    message.contains("prepar", ignoreCase = true) || message.contains("checking", ignoreCase = true) -> "Preparing transfer…"
    message.contains("waiting", ignoreCase = true) -> "Waiting for receiver…"
    message.contains("sending", ignoreCase = true) -> "Sending…"
    message.contains("receiving", ignoreCase = true) || message.contains("saving", ignoreCase = true) -> "Receiving…"
    message.contains("connect", ignoreCase = true) || message.contains("joining", ignoreCase = true) -> "Establishing connection…"
    else -> null
}

/** Keep cancellation messages short and only identify a side when it is known. */
internal fun cancellationNotice(message: String, cancelled: Boolean, requestedLocally: Boolean): String? {
    val cancellation = cancelled || message.contains("cancelled", ignoreCase = true) ||
        message.contains("canceled", ignoreCase = true)
    if (!cancellation) return null
    if (requestedLocally) return "You cancelled the transfer"
    return when {
        message.contains("sender", ignoreCase = true) -> "Sender cancelled the transfer"
        message.contains("receiver", ignoreCase = true) -> "Receiver cancelled the transfer"
        else -> "Transfer cancelled"
    }
}
