package local.solwatch.app.data

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/** A clock that only moves forward, so waits are not fooled by the phone's clock being changed. */
fun interface TimeSource {
    fun nowMs(): Long
}

object MonotonicTime : TimeSource {
    override fun nowMs(): Long = System.nanoTime() / 1_000_000
}

/**
 * One reply from the server, already un-gzipped.
 * [headers] are lower-case names. [wireBytes] is the size of the body as sent over the network (gzip size).
 */
class RawResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: String,
    val wireBytes: Int,
)

/** The one place the network is touched. Throws [IOException] when there is no usable reply. */
interface Transport {
    @Throws(IOException::class)
    fun get(url: String, headers: Map<String, String>): RawResponse
}

/**
 * The real network, with the standard Android/JDK connection class (no extra library).
 * It never follows a redirect: the API key must only ever go to the host it was meant for.
 * It sets Accept-Encoding itself, so it un-gzips and can count the bytes that really crossed the network.
 */
class HttpTransport(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 20_000,
    private val maxBodyBytes: Int = 16 * 1024 * 1024,
) : Transport {

    @Throws(IOException::class)
    override fun get(url: String, headers: Map<String, String>): RawResponse {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.useCaches = false
            for ((name, value) in headers) connection.setRequestProperty(name, value)

            val status = connection.responseCode
            val stream: InputStream? = if (status >= 400) connection.errorStream else connection.inputStream
            val raw = stream?.use { readBounded(it, maxBodyBytes) } ?: ByteArray(0)

            val gzipped = connection.getHeaderField("Content-Encoding")?.equals("gzip", ignoreCase = true) == true
            val decoded = if (gzipped && raw.isNotEmpty()) {
                GZIPInputStream(ByteArrayInputStream(raw)).use { readBounded(it, maxBodyBytes) }
            } else {
                raw
            }

            val responseHeaders = HashMap<String, String>()
            for ((name, values) in connection.headerFields) {
                if (name != null && values.isNotEmpty()) responseHeaders[name.lowercase()] = values.first()
            }
            return RawResponse(status, responseHeaders, String(decoded, Charsets.UTF_8), raw.size)
        } finally {
            connection.disconnect()
        }
    }

    @Throws(IOException::class)
    private fun readBounded(stream: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > max) throw IOException("Reply is larger than $max bytes")
        }
        return out.toByteArray()
    }
}
