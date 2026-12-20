package com.auxi.app.ui

import android.graphics.BitmapFactory
import android.provider.Settings
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.auxi.app.AuxiPeer
import com.auxi.app.AuxiThemeMode
import com.auxi.app.HistoryEntry
import com.auxi.app.IncomingFileStatus
import com.auxi.app.OfferedFile
import com.auxi.app.PeerConnectionState
import com.auxi.app.SelectedFile
import com.auxi.app.TransferProgress
import com.auxi.app.TransferVisualStage
import com.auxi.app.nfc.NfcAvailability
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val SEND_TAB = 0
private const val RECEIVE_TAB = 1

@Composable
fun AuxiApp(
    selectedTab: Int,
    connecting: Boolean,
    discovering: Boolean,
    operationActive: Boolean,
    operationMessage: String?,
    connectingName: String?,
    visualStage: TransferVisualStage,
    nfcVisualActive: Boolean,
    selectedFiles: List<SelectedFile>,
    incomingFiles: List<OfferedFile>,
    completedFiles: List<OfferedFile>,
    completedTotalBytes: Long,
    peers: List<AuxiPeer>,
    keptConnectedPeer: AuxiPeer?,
    connectedPeerLabel: String?,
    discoveryError: String?,
    discoveryMessage: String,
    transferError: String?,
    progress: TransferProgress?,
    pairingCode: String?,
    isOfferApprovalPending: Boolean,
    publicName: String,
    shortDeviceId: String,
    themeMode: AuxiThemeMode,
    customColor1: Color,
    customColor2: Color,
    needsFirstLaunchName: Boolean,
    pickerVisible: Boolean,
    historyVisible: Boolean,
    settingsVisible: Boolean,
    historyEntries: List<HistoryEntry>,
    nfcAvailability: NfcAvailability,
    hasHce: Boolean,
    customSaveLabel: String?,
    onTab: (Int) -> Unit,
    onSelectFiles: () -> Unit,
    onConfirmPickerSelection: (List<SelectedFile>) -> Unit,
    onOpenSystemDocuments: () -> Unit,
    onClosePicker: () -> Unit,
    onRefreshPeers: () -> Unit,
    onRemoveSelectedFile: (SelectedFile) -> Unit,
    onRejectIncomingFile: (Int) -> Unit,
    onConnectPeer: (AuxiPeer) -> Unit,
    onSendWithKeptPeer: () -> Unit,
    onConfirmPairing: () -> Unit,
    onRejectPairing: () -> Unit,
    onAcceptOffer: () -> Unit,
    onDeclineOffer: () -> Unit,
    onOutboundWaveFinished: () -> Unit,
    onInboundWaveExpanded: () -> Unit,
    onCancelTransfer: () -> Unit,
    onSendMore: () -> Unit,
    onShareFilesFromReceive: () -> Unit,
    onBackToMenu: () -> Unit,
    onEditIdentity: (String) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenHistoryFile: (HistoryEntry) -> Unit,
    onCloseHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onCloseSettings: () -> Unit,
    onSelectTheme: (AuxiThemeMode) -> Unit,
    onUpdateCustomColors: (Color, Color) -> Unit,
    onChooseSaveFolder: () -> Unit,
    onResetSaveFolder: () -> Unit,
    onOpenNfcSettings: () -> Unit,
    onResolveDiscoveryError: (String) -> Unit
) {
    val scheme = auxiMaterialScheme(themeMode, customColor1, customColor2)
    val colors = scheme.toAuxiColors(dark = true)
    val preservedColors = resolveAuxiColors(themeMode, customColor1, customColor2)
    LaunchedEffect(nfcAvailability, hasHce, selectedTab) {
        val mode = if (selectedTab == SEND_TAB) "send" else "receive"
        android.util.Log.i("AUXI_NFC", "event=ui_state availability=$nfcAvailability hce=$hasHce mode=$mode")
    }
    val context = LocalContext.current
    val reducedMotion = remember(context) {
        try {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        } catch (_: Exception) {
            false
        }
    }

    var viewingTab by remember { mutableStateOf(selectedTab) }
    val busy = connecting || operationActive || isOfferApprovalPending || pairingCode != null ||
        (visualStage != TransferVisualStage.IDLE && visualStage != TransferVisualStage.COMPLETE)
    LaunchedEffect(selectedTab, busy) {
        if (!busy || viewingTab == selectedTab) viewingTab = selectedTab
    }
    val navigation = remember { NavigationMotion(selectedTab) }
    var isDraggingNav by remember { mutableStateOf(false) }

    LaunchedEffect(viewingTab, isDraggingNav, reducedMotion) {
        if (!isDraggingNav) navigation.settle(viewingTab, reducedMotion)
    }

    val outboundWave = remember { Animatable(0f) }
    val inboundWave = remember { Animatable(0f) }
    var inboundExpandedNotified by remember { mutableStateOf(false) }

    LaunchedEffect(visualStage) {
        when (visualStage) {
            TransferVisualStage.TAP_OUTBOUND_WAVE -> {
                outboundWave.snapTo(0f)
                if (reducedMotion) {
                    outboundWave.snapTo(1f)
                } else {
                    outboundWave.animateTo(1f, animationSpec = tween(durationMillis = 820, easing = FastOutSlowInEasing))
                }
                onOutboundWaveFinished()
            }
            TransferVisualStage.TAP_INBOUND_WAVE -> {
                inboundExpandedNotified = false
                inboundWave.snapTo(0f)
                if (reducedMotion) {
                    inboundWave.snapTo(1f)
                    inboundExpandedNotified = true
                    onInboundWaveExpanded()
                } else {
                    inboundWave.animateTo(0.70f, animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing))
                    inboundExpandedNotified = true
                    onInboundWaveExpanded()
                    inboundWave.animateTo(1f, animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing))
                }
            }
            TransferVisualStage.IDLE -> {
                outboundWave.snapTo(0f)
                inboundWave.snapTo(0f)
                inboundExpandedNotified = false
            }
            else -> Unit
        }
    }

    var editNameOpen by remember { mutableStateOf(false) }
    var previewFile by remember { mutableStateOf<SelectedFile?>(null) }
    var coreInRoot by remember { mutableStateOf(Offset.Zero) }

    CompositionLocalProvider(LocalAuxiColors provides colors) {
        MaterialTheme(
            colorScheme = scheme
        ) {
            val isSend = viewingTab == SEND_TAB
            val transferPalette = transferVisualPalette(if (busy) selectedTab == SEND_TAB else isSend, preservedColors)
            val density = LocalDensity.current
            val topInset = with(density) { WindowInsets.safeDrawing.getTop(this).toDp() }
            val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.surface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = topInset, bottom = navInset)
                ) {
                        val isDisconnected = !busy && visualStage == TransferVisualStage.IDLE && keptConnectedPeer == null &&
                        peers.none { it.connectionState == PeerConnectionState.CONNECTED || it.connectionState == PeerConnectionState.CONNECTING }
                    // Persistent Top Identity Header (Always outside any scrolling region)
                    AuxiHeader(
                        publicName = publicName,
                        reducedMotion = reducedMotion,
                        showRefresh = isDisconnected,
                        onRefresh = onRefreshPeers,
                        onEditName = { editNameOpen = true },
                        onOpenHistory = onOpenHistory,
                        onOpenSettings = onOpenSettings
                    )

                    // Main Content
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                    ) {
                        val compact = maxHeight < 470.dp
                        val short = maxHeight < 330.dp
                        val deviceAreaHeight = if (short) 96.dp else if (compact) 152.dp else 224.dp
                        val radarSize = if (short) 72.dp else if (compact) 112.dp else 160.dp
                        val fileListMaxHeight = (maxHeight - if (short) 180.dp else if (compact) 290.dp else 340.dp)
                            .coerceIn(if (short) 32.dp else 48.dp, 160.dp)
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            // Radar Composition
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = if (visualStage == TransferVisualStage.COMPLETE) 4.dp else 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (visualStage == TransferVisualStage.COMPLETE) {
                                    CompletionActionPills(
                                        isSend = isSend,
                                        onPrimary = if (isSend) onSendMore else onShareFilesFromReceive,
                                        onBackToMenu = onBackToMenu
                                    )
                                }

                                val centralVisual: @Composable () -> Unit = { CompositionLocalProvider(LocalAuxiColors provides preservedColors) { AuxiRadarComposition(
                                    navFraction = navigation.fraction,
                                    arrowRotationDeg = if (visualStage != TransferVisualStage.IDLE) {
                                        if (selectedTab == SEND_TAB) 0f else 180f
                                    } else navigation.angle,
                                    stage = visualStage,
                                    loading = connecting || (discovering && discoveryError == null && peers.isEmpty()),
                                    palette = transferPalette,
                                    reducedMotion = reducedMotion,
                                    compact = compact,
                                    short = short,
                                    progressFraction = progress?.fraction ?: 0f,
                                    modifier = Modifier.size(radarSize).onGloballyPositioned { coordinates ->
                                        coreInRoot = coordinates.positionInRoot() +
                                            Offset(coordinates.size.width / 2f, coordinates.size.height / 2f)
                                    }
                                ) } }
                                Box(
                                    Modifier.fillMaxWidth().height(deviceAreaHeight),
                                    contentAlignment = Alignment.Center
                                ) {
                                    AnimatedContent(
                                        targetState = visualStage == TransferVisualStage.IDLE && !busy,
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center,
                                        transitionSpec = {
                                            fadeIn(tween(if (reducedMotion) 0 else 200)) togetherWith
                                                fadeOut(tween(if (reducedMotion) 0 else 140))
                                        },
                                        label = "device and transfer view"
                                    ) { showDevices ->
                                        if (showDevices) {
                                            OrbitalDevices(peers, canConnect = isSend, onConnect = onConnectPeer,
                                                reducedMotion = reducedMotion, compact = compact, short = short, center = centralVisual)
                                        } else centralVisual()
                                    }
                                }

                                val status = if (pairingCode != null || isOfferApprovalPending) null else operationStatus(
                                    connecting, isOfferApprovalPending, false, busy, visualStage,
                                    selectedTab == SEND_TAB, discovering, discoveryError, discoveryMessage, peers.isNotEmpty(),
                                    operationMessage, connectingName
                                )
                                val detail = if (busy && selectedTab == SEND_TAB && selectedFiles.isNotEmpty())
                                    "${selectedFiles.size} ${if (selectedFiles.size == 1) "file" else "files"}" else null
                                val sessionFiles = remember(visualStage, selectedTab, selectedFiles, incomingFiles, completedFiles) {
                                    when {
                                        visualStage == TransferVisualStage.COMPLETE -> completedFiles.distinctBy { it.index }.map {
                                            SessionFile("done:${it.index}", it.name, it.size)
                                        }
                                        visualStage != TransferVisualStage.TRANSFERRING -> emptyList()
                                        selectedTab == SEND_TAB -> distinctDisplayFiles(selectedFiles).mapIndexed { index, file ->
                                            SessionFile("out:$index", file.name, file.size)
                                        }
                                        else -> incomingFiles.filter { it.status != IncomingFileStatus.REJECTED }
                                            .distinctBy { it.index }.map {
                                                SessionFile("in:${it.index}", it.name, it.size, incomingIndex = it.index)
                                            }
                                    }
                                }
                                SessionSurface(
                                    status = status,
                                    detail = detail,
                                    stage = visualStage,
                                    sending = selectedTab == SEND_TAB,
                                    progress = progress,
                                    files = sessionFiles,
                                    onRejectFile = onRejectIncomingFile,
                                    fileCount = if (visualStage == TransferVisualStage.TRANSFERRING || visualStage == TransferVisualStage.COMPLETE) sessionFiles.size
                                        else if (selectedTab == SEND_TAB) selectedFiles.size
                                        else incomingFiles.count { it.status != IncomingFileStatus.REJECTED },
                                    completedBytes = completedTotalBytes,
                                    fileListMaxHeight = fileListMaxHeight,
                                    reducedMotion = reducedMotion,
                                    onCancel = onCancelTransfer
                                )
                                if (visualStage == TransferVisualStage.IDLE && !busy && !short && discoveryError == null) {
                                    NfcTapHint(nfcAvailability, hasHce, isSend, onOpenNfcSettings)
                                }
                            }
                            // Bottom Section with Independent Bounded Scrolling Areas
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (pairingCode != null) {
                                    if (isOfferApprovalPending) IncomingOfferSummary(connectedPeerLabel, incomingFiles.size)
                                    PairingConfirmationPill(
                                        code = pairingCode,
                                        isOffer = isOfferApprovalPending,
                                        accentColor = if (isSend) colors.primary else colors.secondary,
                                        onConfirm = if (isOfferApprovalPending) onAcceptOffer else onConfirmPairing,
                                        onDecline = if (isOfferApprovalPending) onDeclineOffer else onRejectPairing
                                    )
                                } else if (isOfferApprovalPending) {
                                    IncomingOfferSummary(connectedPeerLabel, incomingFiles.size)
                                    OfferApprovalPill(
                                        accentColor = colors.secondary,
                                        onAccept = onAcceptOffer,
                                        onDecline = onDeclineOffer
                                    )
                                }

                                if (!transferError.isNullOrBlank()) {
                                    ErrorBannerPill(message = transferError, onCancel = onBackToMenu)
                                } else if (visualStage == TransferVisualStage.IDLE && discoveryError != null) {
                                    DiscoveryActionPill(
                                        message = discoveryMessage,
                                        errorCode = discoveryError,
                                        onAction = { onResolveDiscoveryError(discoveryError) }
                                    )
                                }

                                if (busy && viewingTab != selectedTab) {
                                    Text(
                                        if (selectedTab == SEND_TAB) "Transfer continues in Send" else "Transfer continues in Receive",
                                        color = colors.onSurface, fontFamily = AuxiTypography.Display, fontSize = 16.sp
                                    )
                                } else if (isSend) {
                                    SendBottomSection(
                                        stage = visualStage,
                                        selectedFiles = selectedFiles,
                                        fileListMaxHeight = fileListMaxHeight,
                                        peers = peers,
                                        keptConnectedPeer = keptConnectedPeer,
                                        connectedPeerLabel = connectedPeerLabel,
                                        onAddFiles = onSelectFiles,
                                        onRemoveFile = onRemoveSelectedFile,
                                        onPreviewFile = { previewFile = it },
                                        onConnectPeer = onConnectPeer,
                                        onSendWithKeptPeer = onSendWithKeptPeer,
                                        onCancelTransfer = onCancelTransfer
                                    )
                                } else {
                                    ReceiveBottomSection(
                                        stage = visualStage,
                                        inboundWaveExpanded = inboundExpandedNotified || inboundWave.value >= 0.65f,
                                        incomingFiles = incomingFiles,
                                        fileListMaxHeight = fileListMaxHeight,
                                        peers = peers,
                                        connectedPeerLabel = connectedPeerLabel,
                                        onRejectIncomingFile = onRejectIncomingFile,
                                        onCancelTransfer = onCancelTransfer
                                    )
                                }
                            }
                        }
                    }

                    // Bottom Draggable + Animated Morphing Pill Switcher
                    CompositionLocalProvider(LocalAuxiColors provides preservedColors) {
                    BottomModeSwitcher(
                        selectedTab = viewingTab,
                        navigation = navigation,
                        enabled = true,
                        onDraggingChanged = { isDraggingNav = it },
                        onSelectTab = { tab ->
                            viewingTab = tab
                            if (!busy) onTab(tab)
                        }
                    )
                    }
                }

                ExchangeMotion(
                    stage = visualStage,
                    sending = selectedTab == SEND_TAB,
                    nfcActive = nfcVisualActive,
                    outbound = { outboundWave.value },
                    inbound = { inboundWave.value },
                    coreInRoot = coreInRoot,
                    color = transferPalette.base,
                    reducedMotion = reducedMotion
                )

                previewFile?.let { file ->
                    FilePreviewDialog(
                        file = file,
                        onDismiss = { previewFile = null }
                    )
                }
                if (pickerVisible) {
                    CustomFilePickerOverlay(
                        existingSelection = selectedFiles,
                        onConfirmSelection = onConfirmPickerSelection,
                        onOpenSystemDocuments = onOpenSystemDocuments,
                        onClose = onClosePicker
                    )
                }
                if (historyVisible) {
                    HistoryOverlay(
                        entries = historyEntries,
                        onOpenFile = onOpenHistoryFile,
                        onClose = onCloseHistory
                    )
                }
                if (settingsVisible) {
                    SettingsOverlay(
                        publicName = publicName,
                        themeMode = themeMode,
                        customColor1 = customColor1,
                        customColor2 = customColor2,
                        nfcAvailability = nfcAvailability,
                        hasHce = hasHce,
                        customSaveLabel = customSaveLabel,
                        onSelectTheme = onSelectTheme,
                        onUpdateCustomColors = onUpdateCustomColors,
                        onEditName = { editNameOpen = true },
                        onChooseSaveFolder = onChooseSaveFolder,
                        onResetSaveFolder = onResetSaveFolder,
                        onOpenNfcSettings = onOpenNfcSettings,
                        onClose = onCloseSettings
                    )
                }
                if (needsFirstLaunchName) {
                    EditDeviceNameDialog(
                        currentName = "",
                        isFirstLaunch = true,
                        onDismiss = {},
                        onSave = { onEditIdentity(it) }
                    )
                } else if (editNameOpen) {
                    EditDeviceNameDialog(
                        currentName = publicName,
                        isFirstLaunch = false,
                        onDismiss = { editNameOpen = false },
                        onSave = {
                            editNameOpen = false
                            onEditIdentity(it)
                        }
                    )
                }
            }
        }
    }
}


@Composable
private fun NfcTapHint(
    availability: NfcAvailability, hasHce: Boolean, sending: Boolean, onOpenSettings: () -> Unit
) {
    val colors = auxiColors()
    when {
        availability == NfcAvailability.DISABLED -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("NFC is off", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            androidx.compose.material3.TextButton(onClick = onOpenSettings) { Text("NFC settings") }
        }
        availability == NfcAvailability.UNAVAILABLE -> Text(
            "Tap sharing unavailable", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
        )
        !sending && !hasHce -> Text(
            "This phone cannot receive by tap", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
        )
        else -> Text(
            "Hold phones together to pair", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun AuxiHeader(
    publicName: String,
    reducedMotion: Boolean,
    showRefresh: Boolean,
    onRefresh: () -> Unit,
    onEditName: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val colors = auxiColors()
    var menuOpen by remember { mutableStateOf(false) }
    val refreshRotation = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable(onClick = onEditName)
            .padding(vertical = 4.dp)) {
            Text("AUXI", color = colors.onSurface, style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold)
            Text(publicName, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (showRefresh) {
            androidx.compose.material3.IconButton(onClick = {
                onRefresh()
                if (!reducedMotion) scope.launch {
                    refreshRotation.snapTo(0f)
                    refreshRotation.animateTo(360f, tween(480, easing = FastOutSlowInEasing))
                }
            }) {
                androidx.compose.material3.Icon(
                    painter = androidx.compose.ui.res.painterResource(com.auxi.app.R.drawable.ic_refresh_devices),
                    contentDescription = "Refresh nearby devices",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = refreshRotation.value }
                )
            }
        }
        Box {
            androidx.compose.material3.IconButton(onClick = { menuOpen = true }) {
                Text("⋯", Modifier.semantics { contentDescription = "More options" }, color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.titleLarge)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false },
                shape = RoundedCornerShape(20.dp), containerColor = colors.surfaceContainerHigh) {
                DropdownMenuItem(text = { Text("History") }, onClick = { menuOpen = false; onOpenHistory() })
                DropdownMenuItem(text = { Text("Settings") }, onClick = { menuOpen = false; onOpenSettings() })
                DropdownMenuItem(text = { Text("Rename") }, onClick = { menuOpen = false; onEditName() })
            }
        }
    }
}
@Composable
private fun CompletionActionPills(
    isSend: Boolean,
    onPrimary: () -> Unit,
    onBackToMenu: () -> Unit
) {
    val colors = auxiColors()
    val primaryBg = if (isSend) colors.primary else colors.secondary
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(primaryBg)
                .clickable(onClick = onPrimary)
                .padding(horizontal = 16.dp, vertical = 7.dp)
        ) {
            Text(
                text = if (isSend) "Send more" else "Share files",
                color = if (isSend) colors.onPrimary else colors.onSecondary,
                fontFamily = AuxiTypography.Display,
                fontSize = 14.sp
            )
        }
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(colors.surfaceContainer)
                .border(1.dp, colors.outlineVariant, CircleShape)
                .clickable(onClick = onBackToMenu)
                .padding(horizontal = 16.dp, vertical = 7.dp)
        ) {
            Text(
                text = "Back to Home",
                color = colors.onSurface,
                fontFamily = AuxiTypography.Display,
                fontSize = 14.sp
            )
        }
    }
}

@Composable
private fun MemoryCounterPill(transferred: Long, total: Long) {
    val colors = auxiColors()
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, CircleShape)
            .padding(horizontal = 16.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = formatSize(transferred),
            color = colors.onSurface,
            fontFamily = AuxiTypography.Mono,
            fontSize = 12.sp
        )
        Text(
            text = "/ ${formatSize(total)}",
            color = colors.onSurfaceVariant,
            fontFamily = AuxiTypography.Mono,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun SendBottomSection(
    stage: TransferVisualStage,
    selectedFiles: List<SelectedFile>,
    fileListMaxHeight: androidx.compose.ui.unit.Dp,
    peers: List<AuxiPeer>,
    keptConnectedPeer: AuxiPeer?,
    connectedPeerLabel: String?,
    onAddFiles: () -> Unit,
    onRemoveFile: (SelectedFile) -> Unit,
    onPreviewFile: (SelectedFile) -> Unit,
    onConnectPeer: (AuxiPeer) -> Unit,
    onSendWithKeptPeer: () -> Unit,
    onCancelTransfer: () -> Unit
) {
    val colors = auxiColors()

    val files = distinctDisplayFiles(selectedFiles)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (stage == TransferVisualStage.IDLE) {
            androidx.compose.material3.FilledTonalButton(onClick = onAddFiles) {
                Text("+  Add files")
            }
            if (files.isNotEmpty()) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = fileListMaxHeight),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(files, key = { it.uri?.toString() ?: "${it.name}:${it.mimeType}:${it.size}" }) { file ->
                        FileItemCard(file.name, file.mimeType, file.size, { onRemoveFile(file) },
                            onLongPress = { onPreviewFile(file) }, file = file)
                    }
                }
            }
        }
        if (stage == TransferVisualStage.IDLE) {
            if (keptConnectedPeer != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(colors.surfaceContainer)
                        .border(1.dp, colors.outlineVariant, CircleShape)
                        .clickable(onClick = onSendWithKeptPeer)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(colors.tertiary)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = keptConnectedPeer.displayName.ifBlank { "Unknown device" },
                            color = colors.onSurface,
                            fontFamily = AuxiTypography.Mono,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.primary)
                            .clickable(onClick = onSendWithKeptPeer)
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (selectedFiles.isEmpty()) "Select files" else "Send",
                            color = Color.White,
                            fontFamily = AuxiTypography.Display,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        } else if (stage != TransferVisualStage.TRANSFERRING && stage != TransferVisualStage.COMPLETE) {
            ConnectedPeerPill(
                label = connectedPeerLabel ?: "Unknown device",
                showCancel = stage == TransferVisualStage.TRANSFERRING,
                onCancel = onCancelTransfer
            )
        }
    }
}

@Composable
private fun ReceiveBottomSection(
    stage: TransferVisualStage,
    inboundWaveExpanded: Boolean,
    incomingFiles: List<OfferedFile>,
    fileListMaxHeight: androidx.compose.ui.unit.Dp,
    peers: List<AuxiPeer>,
    connectedPeerLabel: String?,
    onRejectIncomingFile: (Int) -> Unit,
    onCancelTransfer: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (stage) {
            TransferVisualStage.IDLE -> Unit
            TransferVisualStage.TAP_INBOUND_WAVE -> {
                // Reveal incoming file cards ONLY after the receiver's wave expands sufficiently
                AnimatedVisibility(
                    visible = inboundWaveExpanded && incomingFiles.isNotEmpty(),
                    enter = fadeIn(tween(240)),
                    exit = fadeOut(tween(150))
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = fileListMaxHeight),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            incomingFiles.filter { it.status != IncomingFileStatus.REJECTED },
                            key = { "${it.index}:${it.name}" }
                        ) { file ->
                            FileItemCard(
                                name = file.name,
                                mimeType = file.mimeType,
                                size = file.size,
                                onRemove = { onRejectIncomingFile(file.index) }
                            )
                        }
                    }
                }
                ConnectedPeerPill(
                    label = connectedPeerLabel ?: "Unknown device",
                    showCancel = false,
                    onCancel = onCancelTransfer
                )
            }
            TransferVisualStage.TRANSFERRING -> Unit
            TransferVisualStage.COMPLETE -> Unit
            TransferVisualStage.TAP_OUTBOUND_WAVE -> {
                ConnectedPeerPill(
                    label = connectedPeerLabel ?: "Unknown device",
                    showCancel = false,
                    onCancel = onCancelTransfer
                )
            }
        }
    }
}

@Composable
private fun NearbyPeersList(
    peers: List<AuxiPeer>,
    showConnectButton: Boolean,
    onConnectPeer: (AuxiPeer) -> Unit
) {
    OrbitalDevices(peers, showConnectButton, onConnectPeer)
}

@Composable
private fun ConnectedPeerPill(
    label: String,
    showCancel: Boolean,
    onCancel: () -> Unit
) {
    val colors = auxiColors()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, CircleShape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(colors.tertiary)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = label,
            color = colors.onSurface,
            fontFamily = AuxiTypography.Mono,
            fontWeight = FontWeight.Medium,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (showCancel) {
            // Cancel action is now rendered as a circular X button next to the transfer counter.
        }
    }
}

@Composable
private fun CancelCircleButton(onClick: () -> Unit) {
    val colors = auxiColors()
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, CircleShape)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "Cancel transfer"
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(12.dp)) {
            val stroke = 2.dp.toPx()
            val m = this.size.width * 0.14f
            drawLine(colors.error, Offset(m, m), Offset(this.size.width - m, this.size.height - m), strokeWidth = stroke, cap = StrokeCap.Round)
            drawLine(colors.error, Offset(this.size.width - m, m), Offset(m, this.size.height - m), strokeWidth = stroke, cap = StrokeCap.Round)
        }
    }
}

@Composable
private fun AddFileCircleButton(sizeDp: Int, onClick: () -> Unit) {
    val colors = auxiColors()
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(colors.surfaceContainerHigh)
            .border(1.dp, colors.outlineVariant, CircleShape)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "Add files"
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(20.dp)) {
            val stroke = 2.dp.toPx()
            val c = this.size.width / 2f
            drawLine(colors.onSurface, Offset(c, this.size.height * 0.2f), Offset(c, this.size.height * 0.8f), strokeWidth = stroke, cap = StrokeCap.Round)
            drawLine(colors.onSurface, Offset(this.size.width * 0.2f, c), Offset(this.size.width * 0.8f, c), strokeWidth = stroke, cap = StrokeCap.Round)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileItemCard(
    name: String,
    mimeType: String,
    size: Long,
    onRemove: (() -> Unit)?,
    onLongPress: (() -> Unit)? = null,
    file: SelectedFile? = null,
    modifier: Modifier = Modifier
) {
    val colors = auxiColors()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp))
            .let { base ->
                if (onLongPress != null) {
                    base.combinedClickable(onClick = {}, onLongClick = onLongPress)
                } else base
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (file != null) FileVisual(file, Modifier.size(48.dp))
            else Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(22.dp)) { drawFileTypeIcon(mimeType, colors.onSurfaceVariant) }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file?.let { fileDisplayName(it) } ?: name,
                    color = colors.onSurface,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formatSize(size),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        if (onRemove != null) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onRemove)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Remove file"
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(14.dp)) {
                    val stroke = 1.8.dp.toPx()
                    val m = this.size.width * 0.2f
                    drawLine(colors.onSurfaceVariant, Offset(m, m), Offset(this.size.width - m, this.size.height - m), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(colors.onSurfaceVariant, Offset(this.size.width - m, m), Offset(m, this.size.height - m), strokeWidth = stroke, cap = StrokeCap.Round)
                }
            }
        }
    }
}


@Composable
private fun ApprovalActions(accentColor: Color, confirmLabel: String, onConfirm: () -> Unit, onDecline: () -> Unit) {
    val colors = auxiColors()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.TextButton(onClick = onDecline) { Text("Decline", color = colors.onSurfaceVariant) }
        Spacer(Modifier.width(8.dp))
        androidx.compose.material3.Button(
            onClick = onConfirm,
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = accentColor,
                contentColor = if (accentColor == colors.secondary) colors.onSecondary else colors.onPrimary
            )
        ) { Text(confirmLabel) }
    }
}

@Composable
private fun PairingConfirmationPill(
    code: String,
    isOffer: Boolean,
    accentColor: Color,
    onConfirm: () -> Unit,
    onDecline: () -> Unit
) {
    val colors = auxiColors()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(colors.surfaceContainerHigh).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(code.chunked(3).joinToString(" "), color = colors.onSurface,
            fontFamily = AuxiTypography.Mono, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        ApprovalActions(accentColor, if (isOffer) "Accept" else "Confirm", onConfirm, onDecline)
    }
}

@Composable
private fun IncomingOfferSummary(sender: String?, count: Int) {
    val colors = auxiColors()
    val name = sender?.takeIf { it.isNotBlank() && !it.equals("Unknown device", ignoreCase = true) }
    Text(name ?: "Unknown device", color = colors.onSurface, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun OfferApprovalPill(accentColor: Color, onAccept: () -> Unit, onDecline: () -> Unit) {
    val colors = auxiColors()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(colors.surfaceContainerHigh).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ApprovalActions(accentColor, "Accept", onAccept, onDecline)
    }
}
@Composable
private fun DiscoveryActionPill(
    message: String,
    errorCode: String,
    onAction: () -> Unit
) {
    val colors = auxiColors()
    val actionText = when {
        errorCode.startsWith("permission") -> "Allow"
        errorCode == "bluetooth_disabled" -> "Bluetooth"
        errorCode == "wifi_disabled" -> "Wi-Fi"
        errorCode == "location_disabled" -> "Location"
        else -> "Retry"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = message,
            color = colors.onSurfaceVariant,
            fontFamily = AuxiTypography.Display,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(colors.surfaceContainerHigh)
                .border(1.dp, colors.outlineVariant, CircleShape)
                .clickable(onClick = onAction)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(actionText, color = colors.onSurface, fontFamily = AuxiTypography.Display, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ErrorBannerPill(message: String, onCancel: () -> Unit) {
    val colors = auxiColors()
    val isInfo = message.contains("cancelled", ignoreCase = true) ||
        message.contains("restored", ignoreCase = true) ||
        message.contains("reconnecting", ignoreCase = true)
    val bg = if (isInfo) colors.surfaceContainerHigh else colors.error.copy(alpha = 0.12f)
    val borderColor = if (isInfo) colors.outlineVariant else colors.error.copy(alpha = 0.35f)
    val textColor = if (isInfo) colors.onSurfaceVariant else colors.error
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(18.dp))
            .clickable(onClick = onCancel)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = message,
            color = textColor,
            fontFamily = AuxiTypography.Display,
            fontSize = 13.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "Dismiss",
            color = colors.onSurfaceVariant,
            fontFamily = AuxiTypography.Display,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun BottomModeSwitcher(
    selectedTab: Int,
    navigation: NavigationMotion,
    enabled: Boolean,
    onDraggingChanged: (Boolean) -> Unit,
    onSelectTab: (Int) -> Unit
) {
    val colors = auxiColors()
    val density = LocalDensity.current
    val select by rememberUpdatedState(onSelectTab)
    val dragging by rememberUpdatedState(onDraggingChanged)
    val currentTab by rememberUpdatedState(selectedTab)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .clip(CircleShape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, CircleShape)
            .pointerInput(navigation, enabled) {
                if (enabled) detectHorizontalDragGestures(
                    onDragStart = { dragging(true) },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        navigation.dragBy(amount / (size.width / 2f).coerceAtLeast(1f))
                    },
                    onDragEnd = {
                        select(if (navigation.fraction < .5f) SEND_TAB else RECEIVE_TAB)
                        dragging(false)
                    },
                    onDragCancel = {
                        select(currentTab)
                        dragging(false)
                    }
                )
            }
            .padding(4.dp)
    ) {
        val halfWidthPx = with(density) { (maxWidth / 2f).toPx() }.coerceAtLeast(1f)
        val fraction = navigation.fraction.coerceIn(0f, 1f)
        val pillColor = lerp(colors.primary, colors.secondary, fraction)

        Box(modifier = Modifier.fillMaxWidth()) {
            // Sliding morphed pill indicator
            Box(
                modifier = Modifier
                    .offset { IntOffset((fraction * halfWidthPx).roundToInt(), 0) }
                    .width(this@BoxWithConstraints.maxWidth / 2f)
                    .height(46.dp)
                    .clip(CircleShape)
                    .background(pillColor)
            )

            Row(modifier = Modifier.fillMaxWidth()) {
                val sendIconColor = lerp(Color.White, colors.onSurfaceVariant, fraction)
                val receiveIconColor = lerp(colors.onSurfaceVariant, Color.White, fraction)

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(CircleShape)
                        .clickable(enabled = enabled) { onSelectTab(SEND_TAB) }
                        .semantics {
                            role = Role.Tab
                            selected = selectedTab == SEND_TAB
                            contentDescription = "Send"
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(22.dp)) {
                        drawNorthEastArrow(sendIconColor)
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(CircleShape)
                        .clickable(enabled = enabled) { onSelectTab(RECEIVE_TAB) }
                        .semantics {
                            role = Role.Tab
                            selected = selectedTab == RECEIVE_TAB
                            contentDescription = "Receive"
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(22.dp)) {
                        drawSouthWestArrow(receiveIconColor)
                    }
                }
            }
        }
    }
}


private fun DrawScope.drawLinkIcon(color: Color) {
    val stroke = 1.6.dp.toPx()
    val w = size.width
    val h = size.height
    drawLine(color, Offset(w * 0.35f, h * 0.5f), Offset(w * 0.65f, h * 0.5f), strokeWidth = stroke, cap = StrokeCap.Round)
    drawArc(
        color = color,
        startAngle = 90f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(w * 0.12f, h * 0.28f),
        size = Size(w * 0.36f, h * 0.44f),
        style = Stroke(width = stroke, cap = StrokeCap.Round)
    )
    drawArc(
        color = color,
        startAngle = -90f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(w * 0.52f, h * 0.28f),
        size = Size(w * 0.36f, h * 0.44f),
        style = Stroke(width = stroke, cap = StrokeCap.Round)
    )
}

internal fun DrawScope.drawFileTypeIcon(mimeType: String, color: Color) {
    val stroke = 1.6.dp.toPx()
    val w = size.width
    val h = size.height
    when {
        mimeType.startsWith("video/") -> {
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.12f, h * 0.2f),
                size = Size(w * 0.76f, h * 0.6f),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                style = Stroke(width = stroke)
            )
            val play = Path().apply {
                moveTo(w * 0.42f, h * 0.36f)
                lineTo(w * 0.64f, h * 0.5f)
                lineTo(w * 0.42f, h * 0.64f)
                close()
            }
            drawPath(play, color, style = Stroke(width = stroke, join = StrokeJoin.Round))
        }
        mimeType.startsWith("image/") -> {
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.14f, h * 0.16f),
                size = Size(w * 0.72f, h * 0.68f),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                style = Stroke(width = stroke)
            )
            drawCircle(color, radius = w * 0.08f, center = Offset(w * 0.34f, h * 0.36f))
            val mountain = Path().apply {
                moveTo(w * 0.22f, h * 0.72f)
                lineTo(w * 0.44f, h * 0.50f)
                lineTo(w * 0.60f, h * 0.64f)
                lineTo(w * 0.72f, h * 0.52f)
                lineTo(w * 0.80f, h * 0.72f)
            }
            drawPath(mountain, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        else -> {
            val doc = Path().apply {
                moveTo(w * 0.22f, h * 0.12f)
                lineTo(w * 0.60f, h * 0.12f)
                lineTo(w * 0.78f, h * 0.30f)
                lineTo(w * 0.78f, h * 0.88f)
                lineTo(w * 0.22f, h * 0.88f)
                close()
            }
            drawPath(doc, color, style = Stroke(width = stroke, join = StrokeJoin.Round))
        }
    }
}
