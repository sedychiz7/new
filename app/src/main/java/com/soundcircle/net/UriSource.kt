package com.soundcircle.net

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.InputStream

/** Serves a user-picked document over [MediaHttpServer]. */
class UriSource(
    private val context: Context,
    val uri: Uri,
    override val mimeType: String,
) : MediaHttpServer.Source {
    override val length: Long by lazy {
        runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull()
            ?.takeIf { it > 0 }
            ?: querySize()
    }

    override fun open(): InputStream =
        context.contentResolver.openInputStream(uri) ?: throw java.io.FileNotFoundException(uri.toString())

    private fun querySize(): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        }
    }.getOrNull() ?: -1L

    companion object {
        fun displayName(context: Context, uri: Uri): String = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "Untitled"

        fun mime(context: Context, uri: Uri, fallback: String): String =
            context.contentResolver.getType(uri) ?: fallback
    }
}
