package com.auxi.app.ui

import com.auxi.app.TransferVisualStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UiPresentationTest {
    private fun status(
        connecting: Boolean = false,
        busy: Boolean = false,
        discovering: Boolean = false,
        error: String? = null,
        stage: TransferVisualStage = TransferVisualStage.IDLE,
        sending: Boolean = true
    ) = operationStatus(connecting, false, false, busy, stage, sending, discovering, error, "Discovery unavailable", false)

    @Test fun idleHasNoActivityMessage() = assertNull(status())
    @Test fun discoveredPeersDoNotAddAnIdleBanner() = assertNull(
        operationStatus(false, false, false, false, TransferVisualStage.IDLE,
            true, true, null, "", true)
    )
    @Test fun connectionTakesPriority() = assertEquals("Connecting…", status(connecting = true, discovering = true))
    @Test fun failedDiscoveryDoesNotSaySearching() = assertEquals("Discovery unavailable", status(discovering = true, error = "unavailable"))
    @Test fun transferUsesActualDirection() = assertEquals("Receiving…", status(busy = true, stage = TransferVisualStage.TRANSFERRING, sending = false))
    @Test fun statusMessagesUseReadableLanguage() {
        assertEquals("Preparing transfer…", friendlyOperationMessage("Checking selected files"))
        assertEquals("Waiting for receiver…", friendlyOperationMessage("Waiting for receiver"))
        assertNull(friendlyOperationMessage("Unrecognized internal event"))
    }
    @Test fun connectingShowsPublicName() = assertEquals(
        "Connecting to Sam…",
        operationStatus(true, false, false, true, TransferVisualStage.IDLE, true, false, null, "", false, connectingName = "Sam")
    )
    @Test fun cancellationUsesKnownSideOnly() {
        assertEquals("You cancelled the transfer", cancellationNotice("Transfer cancelled", true, true))
        assertEquals("Receiver cancelled the transfer", cancellationNotice("Receiver cancelled", false, false))
        assertEquals("Sender cancelled the transfer", cancellationNotice("Sender canceled", false, false))
        assertEquals("Transfer cancelled", cancellationNotice("Transfer cancelled", true, false))
        assertNull(cancellationNotice("Connection failed", false, false))
    }
}
