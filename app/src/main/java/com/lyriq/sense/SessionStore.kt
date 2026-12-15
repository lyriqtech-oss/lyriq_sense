package com.lyriq.sense

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.util.Locale

/** App-private CSV journal. A session is closed before it can be exported. */
class SessionStore(private val context: Context) {
    private val directory = File(context.filesDir, "sessions").apply { mkdirs() }
    private var activeFile: File? = null
    private var writer: java.io.BufferedWriter? = null
    var sampleCount: Long = 0
        private set

    val isRecording: Boolean get() = writer != null

    fun start(): String {
        check(!isRecording)
        val name = "sense-${System.currentTimeMillis()}.csv"
        val file = File(directory, name)
        val output = file.bufferedWriter()
        output.write("utc_ms,elapsed_ns,source,name,values,accuracy\n")
        output.flush()
        activeFile = file
        writer = output
        sampleCount = 0
        return name
    }

    fun append(elapsedNs: Long, source: String, name: String, values: String, accuracy: String) {
        val output = writer ?: return
        output.write("${System.currentTimeMillis()},$elapsedNs,${escape(source)},${escape(name)},${escape(values)},${escape(accuracy)}\n")
        sampleCount++
        if (sampleCount % 50L == 0L) output.flush()
    }

    fun stop(): String? {
        val file = activeFile ?: return null
        writer?.flush()
        writer?.close()
        writer = null
        activeFile = null
        return file.name
    }

    fun list(): List<String> = directory.listFiles()
        ?.filter { it.isFile && it.name.startsWith("sense-") && it.name.endsWith(".csv") }
        ?.sortedByDescending { it.lastModified() }
        ?.map { it.name }
        .orEmpty()

    fun export(name: String, destination: Uri) {
        require(name in list())
        context.contentResolver.openOutputStream(destination)?.use { stream ->
            File(directory, name).inputStream().use { it.copyTo(stream) }
        } ?: throw IOException("Destino indisponível")
    }

    private fun escape(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
}
