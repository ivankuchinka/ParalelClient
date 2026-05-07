package org.example

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.isSuccess
import io.ktor.http.path
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.File

class Client(val client: HttpClient = HttpClient(CIO)) {
    val clPort: Int = 8080
    val clHost: String = "localhost"

    suspend fun getByFilename(filename: String) {
        val response = client.get {
            url {
                host = clHost
                port = clPort
                path(filename)
            }
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException(
                "Failed to download '$filename': HTTP ${response.status.value} ${response.status.description}"
            )
        }
        File("downloaded_$filename").writeBytes(response.bodyAsBytes())
        println("Saved to downloaded_$filename")
    }

    suspend fun getSizeOfFile(filename: String) : Long {
        val response = client.head {
            url {
                host = clHost
                port = clPort
                path(filename)
            }
        }
        if (response.status.value == 404) {
            throw IllegalArgumentException("File '$filename' not found on server")
        }
        val size = response.headers["Content-Length"]?.toLong()
            ?: throw IllegalStateException("Server did not return Content-Length header")
        return size
    }

    suspend fun chunk(filename: String, from: Long, to: Long) : ByteArray {
        val response = client.get {
            url {
                host = clHost
                port = clPort
                path(filename)
            }
            header("Range", "bytes=$from-$to")
        }
        return response.bodyAsBytes()
    }

    suspend fun getByFilenameParallel(filename: String, chunkNum: Long = 20) {
        val fileSize = try {
            getSizeOfFile(filename)
        } catch (e: IllegalArgumentException) {
            println(e.message)
            return
        }
        val chunkSize = fileSize / chunkNum
        println("file divided on ${chunkNum}")
        coroutineScope {
            val chunks = (0..<chunkNum).map { i ->
                async {
                    val from = i * chunkSize
                    val to =  if (i == chunkNum - 1) fileSize - 1
                        else (i + 1) * chunkSize - 1
                    chunk(filename, from, to)
                }
            }
            val result = chunks.awaitAll()
            val allBytes = result.reduce { acc, bytes -> acc + bytes }
            File("downloaded_$filename").writeBytes(allBytes)
            println("Saved to downloaded_$filename")
        }
    }

    fun closeClient() {
        client.close()
    }
}