package com.soundcircle.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri

object Images {
    /** Decodes [bytes], downsampled so neither side exceeds [maxDim]. */
    fun decode(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun decode(context: Context, uri: Uri, maxDim: Int): Bitmap? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { decode(it.readBytes(), maxDim) }
    }.getOrNull()
}
