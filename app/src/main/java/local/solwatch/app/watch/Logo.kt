package local.solwatch.app.watch

/**
 * A company or alliance logo from the game's share code (HQ, Logo, "Copy code"), for example "SOL1:EAb///87...".
 *
 * Layout, as worked out from real codes: after "SOL1:", unpadded base64 of
 *   [size] [colour count n] [n x RGB] [size x size pixels, 4 bits each, high half first] [1 check byte]
 * Pixel 0 is transparent; 1..n pick a palette colour. The colours are stored in the code itself, so the logo is drawn
 * exactly as stored (the game's palette names are not needed). The check byte is a CRC-8; reading ignores it, writing sets it.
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

        /**
         * Writes the game's share code for a [size] x [size] picture ([argb]: 0xAARRGGBB row by row, 0 = empty). The colours go in
         * the order of [palette], and only those that are used. At most 15 colours, all from the palette.
         */
        fun encode(size: Int, argb: IntArray, palette: List<Int>): String {
            val used = palette.filter { it in argb }
            require(used.size <= 15 && argb.all { it == 0 || it in used }) { "colours outside the palette" }
            val out = java.io.ByteArrayOutputStream()
            out.write(size)
            out.write(used.size)
            used.forEach { c -> out.write(c shr 16 and 0xff); out.write(c shr 8 and 0xff); out.write(c and 0xff) }
            for (i in argb.indices step 2) out.write(((used.indexOf(argb[i]) + 1) shl 4) or (used.indexOf(argb[i + 1]) + 1))
            out.write(crc8(out.toByteArray()))
            return PREFIX + base64Of(out.toByteArray())
        }

        /** The check byte at the end of a code: CRC-8, polynomial 7. */
        private fun crc8(bytes: ByteArray): Int = bytes.fold(0) { start, b ->
            var c = start xor (b.toInt() and 0xff)
            repeat(8) { c = if (c and 0x80 != 0) ((c shl 1) xor 7) and 0xff else (c shl 1) and 0xff }
            c
        }

        /**
         * The emblem code in [text] (other words around it, or line breaks inside it, are fine), rewritten in the game's own form.
         * Stricter than [decode], because the player will paste it into the game again: 16 x 16, complete, and the check byte
         * must fit. The second value says in plain words what is wrong.
         */
        fun checked(text: String): Pair<String?, String?> {
            val at = text.indexOf(PREFIX)
            if (at < 0) return null to "That is not an emblem code. A code starts with $PREFIX"
            val rest = text.substring(at + PREFIX.length)
            // first the code as one piece; if that is no good, line breaks may have been put into it on the way
            val tries = listOf(rest.trimStart().takeWhile { !it.isWhitespace() }, rest.filterNot { it.isWhitespace() })
            val good = tries.firstNotNullOfOrNull { t -> base64(t.trimEnd('.', ',', '"', '\''))?.takeIf(::complete) }
            return if (good != null) PREFIX + base64Of(good) to null else null to "That code is incomplete or was changed. Copy it again."
        }

        private fun complete(b: ByteArray): Boolean {
            if (b.size < 2 || b[0].toInt() != 16) return false
            val colours = b[1].toInt()
            val start = 2 + 3 * colours
            if (colours !in 1..15 || b.size != start + 128 + 1) return false
            if ((start until start + 128).any { val v = b[it].toInt() and 0xff; v shr 4 > colours || v and 15 > colours }) return false
            return crc8(b.copyOf(b.size - 1)) == (b.last().toInt() and 0xff)
        }

        private const val DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

        private fun base64Of(bytes: ByteArray): String = buildString {
            var buffer = 0
            var bits = 0
            for (b in bytes) {
                buffer = ((buffer shl 8) or (b.toInt() and 0xff)) and 0xffff
                bits += 8
                while (bits >= 6) { bits -= 6; append(DIGITS[(buffer shr bits) and 0x3f]) }
            }
            if (bits > 0) append(DIGITS[(buffer shl (6 - bits)) and 0x3f])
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
