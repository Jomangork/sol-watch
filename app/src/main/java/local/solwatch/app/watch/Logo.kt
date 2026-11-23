package local.solwatch.app.watch

/**
 * A company or alliance logo from the game's share code (HQ, Logo, "Copy code"), for example "SOL1:EAb///87...".
 *
 * Layout, as worked out from real codes: after "SOL1:", unpadded base64 of
 *   [size] [colour count n] [n x RGB] [size x size pixels, 4 bits each, high half first] [1 check byte]
 * Pixel 0 is transparent; 1..n pick a palette colour. The colours are stored in the code itself, so the logo is drawn
 * exactly as stored (the game's palette names are not needed). The check byte's formula is not known and is ignored.
 * Pure Kotlin (no Android types), so JVM tests cover it. Base64 is decoded here because java.util.Base64 needs Android 8.
 */
class Logo(val size: Int, private val argb: IntArray) {
    /** One pixel as 0xAARRGGBB; 0 is fully transparent. */
    fun pixel(x: Int, y: Int): Int = argb[y * size + x]

    /** All pixels row by row, for building a bitmap. */
    fun pixels(): IntArray = argb.copyOf()

    companion object {
        private const val PREFIX = "SOL1:"
        const val MAX_SIZE = 64

        fun decode(code: String?): Logo? {
            if (GameLogo.isSaved(code)) return GameLogo.decode(code)
            val text = code?.trim()?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX) ?: return null
            val bytes = base64(text) ?: return null
            if (bytes.size < 2) return null
            val size = bytes[0].toInt() and 0xff
            val colours = bytes[1].toInt() and 0xff
            val pixelStart = 2 + colours * 3
            val pixelBytes = (size * size + 1) / 2
            if (size !in 1..MAX_SIZE || colours !in 1..15 || bytes.size < pixelStart + pixelBytes) return null
            val palette = IntArray(colours) { i ->
                val r = bytes[2 + i * 3].toInt() and 0xff
                val g = bytes[3 + i * 3].toInt() and 0xff
                val b = bytes[4 + i * 3].toInt() and 0xff
                (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
            val argb = IntArray(size * size) { i ->
                val byte = bytes[pixelStart + i / 2].toInt() and 0xff
                val index = if (i % 2 == 0) byte shr 4 else byte and 0x0f
                if (index == 0 || index > colours) 0 else palette[index - 1]
            }
            return Logo(size, argb)
        }

        /** Standard base64 with or without padding; '-' and '_' are accepted as the URL-safe '+' and '/'. Null when it is not base64. */
        internal fun base64(text: String): ByteArray? {
            val clean = text.trim().trimEnd('=')
            val out = java.io.ByteArrayOutputStream()
            var buffer = 0
            var bits = 0
            for (ch in clean) {
                val v = when (ch) {
                    in 'A'..'Z' -> ch - 'A'
                    in 'a'..'z' -> ch - 'a' + 26
                    in '0'..'9' -> ch - '0' + 52
                    '+', '-' -> 62
                    '/', '_' -> 63
                    else -> return null
                }
                buffer = (buffer shl 6) or v
                bits += 6
                if (bits >= 8) {
                    bits -= 8
                    out.write((buffer shr bits) and 0xff)
                    buffer = buffer and ((1 shl bits) - 1)
                }
            }
            return out.toByteArray()
        }
    }
}
