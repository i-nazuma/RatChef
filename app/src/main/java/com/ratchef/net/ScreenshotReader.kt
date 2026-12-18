package com.ratchef.net

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device text recognition (Google ML Kit, bundled model: offline, free, no account).
 * Reads screenshots in the order given; one text per screenshot, lines in reading order.
 */
object ScreenshotReader {

    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun read(context: Context, uris: List<Uri>): List<String> =
        uris.map { uri -> readOne(InputImage.fromFilePath(context, uri)) }

    private suspend fun readOne(image: InputImage): String = suspendCancellableCoroutine { cont ->
        recognizer.process(image)
            .addOnSuccessListener { result ->
                // Blocks come roughly in reading order; sort top-to-bottom to be safe.
                val text = result.textBlocks
                    .sortedBy { it.boundingBox?.top ?: 0 }
                    .joinToString("\n") { block -> block.lines.joinToString("\n") { it.text } }
                cont.resume(text)
            }
            .addOnFailureListener { cont.resumeWithException(it) }
    }
}
