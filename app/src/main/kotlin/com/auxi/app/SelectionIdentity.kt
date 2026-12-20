package com.auxi.app

/** Compare the underlying file reference, falling back to metadata for URI-less entries. */
internal fun sameSelectedFile(first: SelectedFile, second: SelectedFile): Boolean {
    val firstUri = first.uri
    val secondUri = second.uri
    return if (firstUri != null || secondUri != null) firstUri == secondUri
    else first.name == second.name && first.mimeType == second.mimeType && first.size == second.size
}

/** Add newly chosen files without replacing or duplicating committed selections. */
internal fun appendSelectedFiles(existing: MutableList<SelectedFile>, incoming: Iterable<SelectedFile>) {
    incoming.forEach { file ->
        if (existing.none { sameSelectedFile(it, file) }) existing.add(file)
    }
}

/** Preserve shares received while an earlier transfer is still active. */
internal fun <T> mergePendingShares(pending: List<T>, incoming: List<T>): List<T> =
    (pending + incoming).distinct()
