package com.auxi.app.transfer

import com.auxi.app.SelectedFile
import java.io.InputStream

/** Validate declared lengths before starting a transfer. Zero is a valid length. */
internal fun validateOutgoingFileSizes(files: List<SelectedFile>): String? {
    if (files.isEmpty()) return "Choose at least one file to send."
    if (files.size > TransferProtocol.MAX_FILES) return "Too many files were selected."
    for (file in files) {
        if (file.size < 0L) return "The size of ${file.name} is unknown. Choose a copy with a known size."
        if (file.size > TransferProtocol.MAX_FILE_SIZE) return "${file.name} exceeds the supported file size."
    }
    return null
}

internal fun requireSourceEnd(input: InputStream, name: String) {
    if (input.read() != -1) throw TransferCoordinator.TransferException("$name changed while it was being sent.")
}
