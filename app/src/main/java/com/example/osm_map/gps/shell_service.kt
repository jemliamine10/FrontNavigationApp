package com.example.osm_map.gps

import android.util.Log

class ShellService {
    private val processes = mutableListOf<Process>()

    fun execute(command: Array<String>): String {
        return try {
            val process = Runtime.getRuntime().exec(command)
            val output = process.inputStream.bufferedReader().readText()
            val error = process.errorStream.bufferedReader().readText()
            process.waitFor()

            if (output.isNotBlank()) {
                Log.d("ShellService", "cmd=${command.joinToString(" ")}\nstdout:\n$output")
            }
            if (error.isNotBlank()) {
                Log.e("ShellService", "cmd=${command.joinToString(" ")}\nstderr:\n$error")
            }

            output
        } catch (e: Exception) {
            Log.e("ShellService", "Erreur exécution commande", e)
            e.message ?: "error"
        }
    }

    fun executeStreaming(command: Array<String>, onLine: (String) -> Unit) {
        Thread {
            val process = Runtime.getRuntime().exec(command)
            processes.add(process)

            val stdoutThread = Thread {
                process.inputStream.bufferedReader().forEachLine { line ->
                    onLine(line)
                    Log.d("ShellService", "stdout: $line")
                }
            }
            val stderrThread = Thread {
                process.errorStream.bufferedReader().forEachLine { line ->
                    Log.e("ShellService", "stderr: $line")
                }
            }

            stdoutThread.start()
            stderrThread.start()
            process.waitFor()
            stdoutThread.join(1000)
            stderrThread.join(1000)
        }.start()
    }

    fun stopAll() {
        processes.forEach { it.destroy() }
        processes.clear()
    }
}