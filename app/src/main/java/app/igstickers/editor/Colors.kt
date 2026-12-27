package app.igstickers.editor

import android.graphics.Bitmap
import kotlin.math.abs

/** Colores que ya están en la imagen: el del borde primero, porque es el que mejor la prolonga. */
object ImageColors {
    fun pick(picture: Bitmap, count: Int = 4): List<Int> {
        val size = 32
        val source = if (picture.config == Bitmap.Config.HARDWARE) picture.copy(Bitmap.Config.ARGB_8888, false) else picture
        val small = Bitmap.createScaledBitmap(source, size, size, true)
        val pixels = IntArray(size * size)
        small.getPixels(pixels, 0, size, 0, 0, size, size)

        val weight = HashMap<Int, Int>()
        val sums = HashMap<Int, IntArray>()
        for (y in 0 until size) for (x in 0 until size) {
            val c = pixels[y * size + x]
            if (c ushr 24 < 200) continue
            val r = c shr 16 and 0xff
            val g = c shr 8 and 0xff
            val b = c and 0xff
            val key = (r shr 5 shl 6) or (g shr 5 shl 3) or (b shr 5)
            val edge = x == 0 || y == 0 || x == size - 1 || y == size - 1
            val saturation = maxOf(r, g, b) - minOf(r, g, b)
            val w = (if (edge) 6 else 1) + saturation / 64
            weight.merge(key, w, Int::plus)
            sums.getOrPut(key) { IntArray(4) }.let { it[0] += r; it[1] += g; it[2] += b; it[3]++ }
        }
        val result = ArrayList<Int>()
        for ((key, _) in weight.entries.sortedByDescending { it.value }) {
            val s = sums.getValue(key)
            val color = (0xff shl 24) or (s[0] / s[3] shl 16) or (s[1] / s[3] shl 8) or (s[2] / s[3])
            val distinct = (result + WHITE + BLACK).all { distance(it, color) > 70 }
            if (distinct) result += color
            if (result.size == count) break
        }
        return result
    }

    private fun distance(a: Int, b: Int) =
        abs((a shr 16 and 0xff) - (b shr 16 and 0xff)) + abs((a shr 8 and 0xff) - (b shr 8 and 0xff)) + abs((a and 0xff) - (b and 0xff))

    const val WHITE = 0xFFFFFFFF.toInt()
    const val BLACK = 0xFF000000.toInt()
}
