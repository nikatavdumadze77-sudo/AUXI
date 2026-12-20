package com.auxi.app.ui

import com.auxi.app.TransferVisualStage

internal fun showTransferGlow(stage: TransferVisualStage, hasProgress: Boolean) =
    stage == TransferVisualStage.TRANSFERRING && hasProgress

internal fun showNfcBeam(stage: TransferVisualStage, nfcActive: Boolean) =
    nfcActive && (stage == TransferVisualStage.TAP_OUTBOUND_WAVE ||
        stage == TransferVisualStage.TAP_INBOUND_WAVE)
