package server

import java.io.Closeable
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Llança el simulador de Tello com a procés separat i mostra la seva sortida al log.
 * Això permet fer servir el simulador sense modificar el servidor.
 */
class TelloSimulatorProcess : Closeable {
    @Volatile
    private var process: Process? = null
    private var reader: Thread? = null

    fun start(commandPort: Int = 8889, telemetryPort: Int = 8890) {
        val javaBin = File(System.getProperty("java.home"), "bin/java").absolutePath
        val classPath = listOf(TelloSimulatorProcess::class.java, Unit::class.java)
            .map { File(it.protectionDomain.codeSource.location.toURI()).absolutePath }
            .joinToString(File.pathSeparator)
        val cmd = listOf(
            javaBin,
            "-cp", classPath,
            "server.FakeTelloMainKt",
            commandPort.toString(),
            telemetryPort.toString(),
        )
        val pb = ProcessBuilder(cmd)
            .directory(File(System.getProperty("user.dir")))
            .redirectErrorStream(true)
        process = pb.start()
        reader = Thread({
            process?.inputStream?.bufferedReader()?.useLines { lines ->
                lines.forEach { line -> log("[SIM] $line") }
            }
        }, "simulator-log").apply { isDaemon = true; start() }
        // petita espera perquè el socket UDP estigui llest
        Thread.sleep(300)
        log("Simulador arrencat (PID ${pidString()})")
    }

    fun isAlive(): Boolean = process?.isAlive == true

    private fun pidString(): String = try {
        val p = process ?: return "?"
        val m = p.javaClass.getMethod("pid")
        m.invoke(p).toString()
    } catch (_: Exception) {
        "?"
    }

    override fun close() {
        val p = process ?: return
        if (p.isAlive) {
            p.destroy()
            if (!p.waitFor(2, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                p.waitFor(2, TimeUnit.SECONDS)
            }
            log("Simulador aturat")
        }
        reader?.join(500)
        process = null
    }
}
