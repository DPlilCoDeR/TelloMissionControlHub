package server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.net.InetSocketAddress
import java.util.concurrent.Executors

@Serializable
data class ApiError(val error: String)

/** API REST de només lectura. El contracte és a docs/openapi.yaml. */
class ApiServer(
    port: Int,
    private val turns: TurnManager,
    private val history: CommandHistory,
    private val telemetry: TelemetryReceiver,
) : Closeable {

    private class Response(val status: Int, val body: String)

    private val threads = Executors.newFixedThreadPool(4)
    private val server = HttpServer.create(InetSocketAddress(port), 0)

    val localPort: Int get() = server.address.port

    fun start() {
        server.executor = threads
        server.createContext("/") { exchange ->
            try {
                answer(exchange)
            } finally {
                exchange.close()
            }
        }
        server.start()
    }

    private fun answer(exchange: HttpExchange) {
        val response = try {
            route(exchange)
        } catch (e: Exception) {
            log("Error a l'API: ${e.message}")
            error(500, "Error intern")
        }
        val bytes = response.body.toByteArray()
        exchange.responseHeaders["Content-Type"] = "application/json; charset=utf-8"
        exchange.sendResponseHeaders(response.status, bytes.size.toLong())
        exchange.responseBody.write(bytes)
    }

    private fun route(exchange: HttpExchange): Response {
        val path = exchange.requestURI.path
        if (path !in listOf(QUEUE, HISTORY, TELEMETRY)) return error(404, "No existeix")
        if (exchange.requestMethod != "GET") {
            exchange.responseHeaders["Allow"] = "GET"
            return error(405, "Mètode no permès")
        }
        return when (path) {
            // status() és suspend; runBlocking l'executa des d'aquest fil normal.
            QUEUE -> Response(200, Json.encodeToString(runBlocking { turns.status() }))
            HISTORY -> Response(200, Json.encodeToString(history.getAll()))
            else -> telemetry.latest?.let { Response(200, Json.encodeToString(it)) }
                ?: error(503, "Telemetria no disponible")
        }
    }

    private fun error(status: Int, message: String) =
        Response(status, Json.encodeToString(ApiError(message)))

    override fun close() {
        server.stop(0)
        threads.shutdown()
    }

    private companion object {
        const val QUEUE = "/api/v1/queue"
        const val HISTORY = "/api/v1/history"
        const val TELEMETRY = "/api/v1/telemetry"
    }
}
