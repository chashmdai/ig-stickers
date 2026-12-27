package app.igstickers.media

import android.graphics.Bitmap
import java.io.File

/** Decodificador GIF89a en Kotlin: Android no permite leer un GIF fotograma a fotograma. */
class GifDecoder(private val data: ByteArray) {
    private class Frame(
        val x: Int, val y: Int, val w: Int, val h: Int,
        val interlaced: Boolean, val palette: IntArray, val transparent: Int,
        val disposal: Int, val delayMs: Int, val dataStart: Int,
    )

    val width: Int
    val height: Int
    private val frames = ArrayList<Frame>()
    val frameCount get() = frames.size
    val delaysMs: IntArray
    val hasAlpha: Boolean

    private val canvas: IntArray
    private var saved: IntArray? = null
    private var next = 0
    private var previous: Frame? = null

    init {
        if (data.size < 13 || String(data, 0, 3, Charsets.US_ASCII) != "GIF") damaged()
        width = u16(6)
        height = u16(8)
        if (width == 0 || height == 0) damaged()
        if (width.toLong() * height > MAX_CANVAS) {
            throw UnsupportedMediaException(UnsupportedMediaException.Reason.TOO_LARGE)
        }
        scan()
        if (frames.isEmpty()) damaged()
        delaysMs = IntArray(frames.size) { normalizedDelay(frames[it].delayMs) }
        canvas = IntArray(width * height)
        val first = frames[0]
        hasAlpha = first.x > 0 || first.y > 0 || first.w < width || first.h < height ||
            frames.any { it.transparent >= 0 && (it === first || it.disposal == 2) } || frames.any { it.disposal == 2 }
    }

    private fun damaged(): Nothing = throw UnsupportedMediaException(UnsupportedMediaException.Reason.DAMAGED)
    private fun u8(i: Int) = data[i].toInt() and 0xff
    private fun u16(i: Int) = u8(i) or (u8(i + 1) shl 8)

    private fun palette(at: Int, count: Int) = IntArray(256) { i ->
        if (i < count) OPAQUE or (u8(at + i * 3) shl 16) or (u8(at + i * 3 + 1) shl 8) or u8(at + i * 3 + 2) else OPAQUE
    }

    /** Localiza los fotogramas sin descomprimirlos. Un archivo cortado conserva los que estén completos. */
    private fun scan() {
        var p = 13
        var global = IntArray(256) { OPAQUE }
        try {
            if (u8(10) and 0x80 != 0) {
                val count = 2 shl (u8(10) and 7)
                global = palette(p, count)
                p += count * 3
            }
            var delay = 0
            var disposal = 0
            var transparent = -1
            while (p < data.size) {
                when (u8(p++)) {
                    0x21 -> {
                        val label = u8(p++)
                        if (label == 0xf9 && u8(p) >= 4) {
                            val flags = u8(p + 1)
                            disposal = (flags shr 2) and 7
                            delay = u16(p + 2) * 10
                            transparent = if (flags and 1 != 0) u8(p + 4) else -1
                        }
                        p = skipBlocks(p)
                    }
                    0x2c -> {
                        val x = u16(p)
                        val y = u16(p + 2)
                        val w = u16(p + 4)
                        val h = u16(p + 6)
                        val flags = u8(p + 8)
                        p += 9
                        var colors = global
                        if (flags and 0x80 != 0) {
                            val count = 2 shl (flags and 7)
                            colors = palette(p, count)
                            p += count * 3
                        }
                        val start = p
                        p = skipBlocks(p + 1)
                        if (w > 0 && h > 0) {
                            frames += Frame(x, y, w, h, flags and 0x40 != 0, colors, transparent, disposal, delay, start)
                        }
                        delay = 0
                        disposal = 0
                        transparent = -1
                    }
                    0x3b -> return
                }
            }
        } catch (_: IndexOutOfBoundsException) {
            // Archivo incompleto: se usan los fotogramas localizados hasta aquí.
        }
    }

    private fun skipBlocks(from: Int): Int {
        var p = from
        while (true) {
            val size = u8(p++)
            if (size == 0) return p
            p += size
            if (p >= data.size) throw IndexOutOfBoundsException()
        }
    }

    fun restart() {
        next = 0
        previous = null
        saved = null
        canvas.fill(0)
    }

    /** Compone el siguiente fotograma sobre el lienzo y lo copia en [target]. */
    fun next(target: Bitmap): Boolean {
        if (next >= frames.size) return false
        previous?.let { last ->
            when (last.disposal) {
                2 -> for (y in last.y until minOf(height, last.y + last.h)) {
                    val from = y * width + minOf(width, last.x)
                    canvas.fill(0, from, y * width + minOf(width, last.x + last.w))
                }
                3 -> saved?.copyInto(canvas)
            }
        }
        val frame = frames[next++]
        if (frame.disposal == 3) saved = canvas.copyOf()
        draw(frame)
        previous = frame
        target.setPixels(canvas, 0, width, 0, 0, width, height)
        return true
    }

    private val prefix = ShortArray(4096)
    private val suffix = ByteArray(4096)
    private val stack = ByteArray(4097)

    private fun draw(frame: Frame) {
        var p = frame.dataStart
        val minBits = u8(p++)
        if (minBits !in 1..11) return
        val clear = 1 shl minBits
        val end = clear + 1
        for (i in 0 until clear) {
            prefix[i] = 0
            suffix[i] = i.toByte()
        }
        var bits = minBits + 1
        var available = clear + 2
        var old = -1
        var first = 0
        var top = 0
        var buffer = 0
        var filled = 0
        var block = 0
        var column = 0
        var line = 0
        var pass = 0
        var row = 0
        var written = 0
        val total = frame.w * frame.h

        while (written < total) {
            if (top == 0) {
                while (filled < bits) {
                    if (block == 0) {
                        if (p >= data.size) return
                        block = u8(p++)
                        if (block == 0) return
                    }
                    if (p >= data.size) return
                    buffer = buffer or (u8(p++) shl filled)
                    filled += 8
                    block--
                }
                var code = buffer and ((1 shl bits) - 1)
                buffer = buffer ushr bits
                filled -= bits
                if (code == end) return
                if (code == clear) {
                    bits = minBits + 1
                    available = clear + 2
                    old = -1
                    continue
                }
                if (old == -1) {
                    if (code >= clear) return
                    first = code
                    old = code
                    stack[top++] = code.toByte()
                } else {
                    val incoming = code
                    if (code > available) return
                    if (code == available) {
                        stack[top++] = first.toByte()
                        code = old
                    }
                    while (code >= clear) {
                        stack[top++] = suffix[code]
                        code = prefix[code].toInt() and 0xfff
                    }
                    first = code
                    stack[top++] = first.toByte()
                    if (available < 4096) {
                        prefix[available] = old.toShort()
                        suffix[available] = first.toByte()
                        available++
                        if (available == (1 shl bits) && bits < 12) bits++
                    }
                    old = incoming
                }
            }
            val index = stack[--top].toInt() and 0xff
            if (index != frame.transparent) {
                val x = frame.x + column
                val y = frame.y + row
                if (x < width && y < height) canvas[y * width + x] = frame.palette[index]
            }
            written++
            if (++column == frame.w) {
                column = 0
                line++
                if (frame.interlaced) {
                    row += INTERLACE_STEP[pass]
                    while (row >= frame.h && pass < 3) {
                        pass++
                        row = INTERLACE_START[pass]
                    }
                } else {
                    row = line
                }
            }
        }
    }

    private companion object {
        const val OPAQUE = 0xff shl 24
        const val MAX_CANVAS = 16_000_000L
        val INTERLACE_START = intArrayOf(0, 4, 2, 1)
        val INTERLACE_STEP = intArrayOf(8, 8, 4, 2)
    }
}

class GifSource private constructor(private val gif: GifDecoder) : SequentialSource(gif.width, gif.height) {
    constructor(file: File) : this(GifDecoder(file.readBytes()))

    override val info = animatedInfo(gif.width, gif.height, gif.delaysMs, gif.hasAlpha)

    override fun decodeNext(target: Bitmap) = gif.next(target)
    override fun restart() = gif.restart()
}
