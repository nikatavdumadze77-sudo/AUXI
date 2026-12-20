package com.auxi.app.ui

import android.graphics.Bitmap
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Shared, bounded cache for the small bitmaps used in scrolling lists. */
private val thumbnails = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
}
private val thumbnailWorkers = Semaphore(3)
// Coalesce simultaneous requests for the same thumbnail without retaining per-item jobs.
private val thumbnailLocks = Array(32) { Mutex() }

internal suspend fun cachedThumbnail(key: String, load: () -> Bitmap?): Bitmap? {
    synchronized(thumbnails) { thumbnails.get(key) }?.let { return it }
    return thumbnailLocks[(key.hashCode() and Int.MAX_VALUE) % thumbnailLocks.size].withLock {
        synchronized(thumbnails) { thumbnails.get(key) } ?: thumbnailWorkers.withPermit {
            withContext(Dispatchers.IO) {
                load()?.also { bitmap -> synchronized(thumbnails) { thumbnails.put(key, bitmap) } }
            }
        }
    }
}
