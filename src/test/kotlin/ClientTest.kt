import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.example.Client
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClientTest {

    private fun clientWith(handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): Client {
        val mockEngine = MockEngine(handler)
        return Client(HttpClient(mockEngine))
    }

    private fun cleanFile(name: String) = File("downloaded_$name").also { it.delete() }

    @Test
    fun `getByFilename writes response bytes to disk`() = runTest {
        val content = "hello world".toByteArray()
        val client = clientWith { _ ->
            respond(content, HttpStatusCode.OK)
        }

        val output = cleanFile("test.txt")
        try {
            client.getByFilename("test.txt")
            assertTrue(output.exists(), "Output file should exist")
            assertContentEquals(content, output.readBytes())
        } finally {
            output.delete()
            client.closeClient()
        }
    }

    @Test
    fun `getByFilename sends request to correct path`() = runTest {
        var capturedPath: String? = null
        val client = clientWith { request ->
            capturedPath = request.url.encodedPath
            respond(ByteArray(0), HttpStatusCode.OK)
        }

        try {
            client.getByFilename("somefile.bin")
            assertEquals("/somefile.bin", capturedPath)
        } finally {
            cleanFile("somefile.bin").delete()
            client.closeClient()
        }
    }

    @Test
    fun `getSizeOfFile returns Content-Length on success`() = runTest {
        val client = clientWith { _ ->
            respond(
                ByteArray(0),
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentLength, "4096")
            )
        }

        try {
            val size = client.getSizeOfFile("bigfile.dat")
            assertEquals(4096L, size)
        } finally {
            client.closeClient()
        }
    }

    @Test
    fun `getSizeOfFile throws IllegalArgumentException on 404`() = runTest {
        val client = clientWith { _ ->
            respond(ByteArray(0), HttpStatusCode.NotFound)
        }

        try {
            assertFailsWith<IllegalArgumentException> {
                client.getSizeOfFile("missing.txt")
            }
        } finally {
            client.closeClient()
        }
    }

    @Test
    fun `getSizeOfFile throws IllegalStateException when Content-Length header is absent`() = runTest {
        val client = clientWith { _ ->
            respond(ByteArray(0), HttpStatusCode.OK)
        }

        try {
            assertFailsWith<IllegalStateException> {
                client.getSizeOfFile("noheader.bin")
            }
        } finally {
            client.closeClient()
        }
    }

    @Test
    fun `chunk sends correct Range header`() = runTest {
        var capturedRange: String? = null
        val data = ByteArray(100) { it.toByte() }

        val client = clientWith { request ->
            capturedRange = request.headers[HttpHeaders.Range]
            respond(data, HttpStatusCode.PartialContent)
        }

        try {
            client.chunk("file.bin", 0L, 99L)
            assertEquals("bytes=0-99", capturedRange)
        } finally {
            client.closeClient()
        }
    }

    @Test
    fun `chunk returns response body bytes`() = runTest {
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val client = clientWith { _ ->
            respond(payload, HttpStatusCode.PartialContent)
        }

        try {
            val result = client.chunk("file.bin", 0L, 4L)
            assertContentEquals(payload, result)
        } finally {
            client.closeClient()
        }
    }

    @Test
    fun `getByFilenameParallel assembles chunks into correct output file`() = runTest {
        val fileSize = 100L
        val fileData = ByteArray(fileSize.toInt()) { it.toByte() }

        val client = clientWith { request ->
            if (request.method == HttpMethod.Head) {
                respond(
                    ByteArray(0),
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentLength, "$fileSize")
                )
            } else {
                val range = request.headers[HttpHeaders.Range]!!
                val (from, to) = range.removePrefix("bytes=").split("-").map { it.toLong() }
                val slice = fileData.copyOfRange(from.toInt(), (to + 1).toInt())
                respond(slice, HttpStatusCode.PartialContent)
            }
        }

        val output = cleanFile("data.bin")
        try {
            client.getByFilenameParallel("data.bin", chunkNum = 4)
            assertTrue(output.exists())
            assertContentEquals(fileData, output.readBytes())
        } finally {
            output.delete()
            client.closeClient()
        }
    }

    @Test
    fun `getByFilenameParallel exits gracefully when file is not found`() = runTest {
        val client = clientWith { _ ->
            respond(ByteArray(0), HttpStatusCode.NotFound)
        }

        try {
            client.getByFilenameParallel("ghost.bin")
            assertFalse(File("downloaded_ghost.bin").exists())
        } finally {
            client.closeClient()
        }
    }

    @Test
    fun `getByFilenameParallel uses default 20 chunks`() = runTest {
        val callCount = java.util.concurrent.atomic.AtomicInteger(0)
        val fileSize = 200L

        val client = clientWith { request ->
            if (request.method == HttpMethod.Head) {
                respond(
                    ByteArray(0),
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentLength, "$fileSize")
                )
            } else {
                callCount.incrementAndGet()
                val range = request.headers[HttpHeaders.Range]!!
                val (from, to) = range.removePrefix("bytes=").split("-").map { it.toLong() }
                val slice = ByteArray((to - from + 1).toInt())
                respond(slice, HttpStatusCode.PartialContent)
            }
        }

        val output = cleanFile("chunk_count.bin")
        try {
            client.getByFilenameParallel("chunk_count.bin")
            assertEquals(20, callCount.get())
        } finally {
            output.delete()
            client.closeClient()
        }
    }
}
