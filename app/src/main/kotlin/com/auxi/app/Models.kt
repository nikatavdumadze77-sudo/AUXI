package com.auxi.app

import android.net.Uri
import android.net.wifi.p2p.WifiP2pDevice

enum class PeerConnectionState {
    DISCOVERED,
    SELECTED,
    CONNECTING,
    CONNECTED,
    DISCONNECTED
}

enum class IncomingFileStatus {
    PENDING,
    TRANSFERRING,
    COMPLETED,
    REJECTED
}

enum class TransferVisualStage {
    IDLE,
    TAP_OUTBOUND_WAVE,
    TAP_INBOUND_WAVE,
    TRANSFERRING,
    COMPLETE
}

data class SelectedFile(
    val uri: Uri?,
    val name: String,
    val mimeType: String,
    val size: Long,
    val previewPackageName: String? = null
)

data class AuxiPeer(
    val id: String,
    val wifiDevice: WifiP2pDevice?,
    val rssi: Int,
    val keyFingerprint: String,
    val displayName: String,
    val wifiAddress: String? = wifiDevice?.deviceAddress,
    val wifiDeviceName: String? = wifiDevice?.deviceName,
    val groupSsid: String? = null,
    val groupPassphrase: String? = null,
    val connectionState: PeerConnectionState = PeerConnectionState.DISCOVERED,
    val viaNfc: Boolean = false
) {
    val shortId: String get() = "AX-${id.takeLast(3).uppercase()}"
    val label: String get() = displayName
}

data class OfferedFile(
    val name: String,
    val mimeType: String,
    val size: Long,
    val index: Int = 0,
    val status: IncomingFileStatus = IncomingFileStatus.PENDING
)

data class TransferProgress(
    val phase: String,
    val currentName: String = "",
    val currentBytes: Long = 0,
    val currentSize: Long = 0,
    val totalBytes: Long = 0,
    val totalSize: Long = 0,
    val bytesPerSecond: Long = 0
) {
    val fraction: Float
        get() = if (totalSize <= 0L) 0f else (totalBytes.toDouble() / totalSize.toDouble()).coerceIn(0.0, 1.0).toFloat()
}

enum class AuxiThemeMode(val key: String, val label: String) {
    DEFAULT("default", "Default"),
    CUSTOM("custom", "Custom");

    companion object {
        fun fromKey(key: String?): AuxiThemeMode =
            entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

data class HistoryEntry(
    val id: Long,
    val name: String,
    val mimeType: String,
    val size: Long,
    val timeMillis: Long,
    val direction: String,
    val peer: String,
    val status: String,
    val fileUri: String? = null
)
