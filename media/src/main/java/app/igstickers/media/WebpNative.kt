package app.igstickers.media

import android.graphics.Bitmap

internal object WebpNative {
    init {
        System.loadLibrary("stickerwebp")
    }

    @JvmStatic external fun encoderNew(
        width: Int, height: Int, quality: Float, method: Int, lossless: Boolean, mixed: Boolean, opaque: Boolean,
    ): Long
    @JvmStatic external fun encoderAdd(handle: Long, bitmap: Bitmap, timestampMs: Int)
    @JvmStatic external fun encoderFinish(handle: Long, endMs: Int): ByteArray
    @JvmStatic external fun encoderFree(handle: Long)
    @JvmStatic external fun joinChunks(chunks: Array<ByteArray>, durationsMs: IntArray, width: Int, height: Int): ByteArray
    @JvmStatic external fun encodeStill(bitmap: Bitmap, quality: Float, lossless: Boolean, opaque: Boolean): ByteArray

    @JvmStatic external fun decoderNew(source: ByteArray): Long
    @JvmStatic external fun decoderInfo(handle: Long): IntArray
    @JvmStatic external fun decoderNext(handle: Long, bitmap: Bitmap?): Boolean
    @JvmStatic external fun decoderReset(handle: Long)
    @JvmStatic external fun decoderFree(handle: Long)
}
