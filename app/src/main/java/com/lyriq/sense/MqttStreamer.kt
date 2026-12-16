package com.lyriq.sense

import com.hivemq.client.mqtt.MqttClient
import com.hivemq.client.mqtt.datatypes.MqttQos
import com.hivemq.client.mqtt.mqtt5.Mqtt5BlockingClient
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import android.util.Base64
import android.content.Context
import java.util.UUID
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean

data class BrokerConfig(
    val host: String,
    val port: Int,
    val topic: String,
    val username: String,
    val password: String
)

/** Live stream with a bounded private telemetry backlog for interrupted connections. */
class MqttStreamer(context: Context, private val onStatus: (String) -> Unit) {
    private val spool = TelemetrySpool(context.applicationContext)
    @Volatile private var destination = ""
    private val queue = ArrayBlockingQueue<Pair<String, String>>(256)
    private val dropped = AtomicLong()
    private val frameQueued = AtomicBoolean(false)
    private val mediaSending = AtomicBoolean(false)
    @Volatile private var running = false
    @Volatile private var connected = false
    private var worker: Thread? = null
    private var client: Mqtt5BlockingClient? = null
    var deviceId: String = UUID.randomUUID().toString()
        private set

    val isRunning: Boolean get() = running
    val canAcceptFrame: Boolean get() = running && connected && !frameQueued.get()
    val droppedCount: Long get() = dropped.get()
    val pendingCount: Int get() = try { spool.count(destination) } catch (_: Exception) { 0 }

    fun start(config: BrokerConfig) {
        require(config.host.isNotBlank() && !config.host.contains("://")) { "Informe apenas o domínio ou IP do broker" }
        require(config.port in 1..65535) { "Porta inválida" }
        require(config.topic.isNotBlank() && !config.topic.contains('+') && !config.topic.contains('#')) { "Tópico inválido" }
        check(!running)
        destination = "${config.host.trim()}:${config.port}/${config.topic.trimEnd('/')}"
        queue.clear()
        frameQueued.set(false)
        dropped.set(0)
        running = true
        deviceId = UUID.randomUUID().toString()
        worker = Thread {
            var retryMs = 1000L
            while (running) {
                try {
                    onStatus("Conectando com TLS…")
                    val mqtt = MqttClient.builder()
                        .useMqttVersion5()
                        .identifier("lyriq-sense-${UUID.randomUUID()}")
                        .serverHost(config.host.trim())
                        .serverPort(config.port)
                        .sslWithDefaultConfig()
                        .buildBlocking()
                    client = mqtt
                    if (config.username.isNotBlank()) {
                        mqtt.connectWith().simpleAuth()
                            .username(config.username)
                            .password(config.password.toByteArray(StandardCharsets.UTF_8))
                            .applySimpleAuth().send()
                    } else {
                        mqtt.connect()
                    }
                    connected = true
                    retryMs = 1000L
                    onStatus("Conectado • MQTT TLS")
                    var inFlight: Pair<String, String>? = null
                    try {
                    while (running) {
                        val next = queue.poll(100, TimeUnit.MILLISECONDS)
                        if (next != null) {
                        inFlight = next
                        if (next.first.endsWith("/camera_frame")) frameQueued.set(false)
                        mqtt.publishWith()
                            .topic(next.first)
                            .qos(MqttQos.AT_LEAST_ONCE)
                            .payload(next.second.toByteArray(StandardCharsets.UTF_8))
                            .send()
                        if (next.first.endsWith("/camera_media") &&
                            next.second.contains("\"final\":true")) onStatus("Arquivo de câmera enviado")
                        inFlight = null
                        }
                        val saved = spool.peek(destination)
                        if (saved != null) {
                            mqtt.publishWith().topic(saved.second)
                                .qos(MqttQos.AT_LEAST_ONCE)
                                .payload(saved.third.toByteArray(StandardCharsets.UTF_8)).send()
                            spool.remove(saved.first)
                        }
                    }
                    } finally {
                        inFlight?.let { savePending(it) }
                    }
                } catch (_: InterruptedException) {
                    if (!running) break
                } catch (error: Exception) {
                    if (running) onStatus("MQTT desconectado; tentando novamente: ${error.localizedMessage ?: error.javaClass.simpleName}")
                } finally {
                    connected = false
                    drainPending()
                    frameQueued.set(false)
                    try { client?.disconnect() } catch (_: Exception) {}
                    client = null
                }
                if (running) {
                    try { Thread.sleep(retryMs) } catch (_: InterruptedException) { if (!running) break }
                    retryMs = (retryMs * 2).coerceAtMost(30_000L)
                }
            }
            running = false
        }.apply { name = "lyriq-mqtt"; start() }
    }

    fun publish(baseTopic: String, kind: String, name: String, elapsedNs: Long, values: DoubleArray, accuracy: String) {
        if (!running) return
        val json = JSONObject()
            .put("schema", 1)
            .put("device_id", deviceId)
            .put("utc_ms", System.currentTimeMillis())
            .put("elapsed_ns", elapsedNs)
            .put("source", kind)
            .put("name", name)
            .put("values", JSONArray().apply { values.forEach { put(if (it.isFinite()) it else JSONObject.NULL) } })
            .put("accuracy", accuracy)
            .toString()
        val topic = "${baseTopic.trimEnd('/')}/$kind"
        offerTelemetry(topic to json)
    }

    fun publishPayload(baseTopic: String, kind: String, payload: JSONObject) {
        if (!running) return
        val envelope = JSONObject().put("schema", 1).put("device_id", deviceId)
            .put("utc_ms", System.currentTimeMillis()).put("source", kind)
            .put("data", payload)
        offerTelemetry("${baseTopic.trimEnd('/')}/$kind" to envelope.toString())
    }

    private fun offerTelemetry(item: Pair<String, String>) {
        if (!connected || !queue.offer(item)) savePending(item)
    }

    private fun savePending(item: Pair<String, String>) {
        if (item.first.endsWith("/camera_frame") || item.first.endsWith("/camera_media")) return
        try {
            val lost = spool.enqueue(destination, item.first, item.second)
            if (lost < 0) dropped.incrementAndGet() else if (lost > 0) dropped.addAndGet(lost.toLong())
        } catch (_: Exception) { dropped.incrementAndGet() }
    }

    private fun drainPending() {
        while (true) savePending(queue.poll() ?: break)
    }

    fun publishFrame(baseTopic: String, jpeg: ByteArray, width: Int, height: Int) {
        if (!running || !connected || jpeg.size > 48_000 || !frameQueued.compareAndSet(false, true)) return
        val frame = JSONObject().put("schema", 1).put("device_id", deviceId)
            .put("utc_ms", System.currentTimeMillis()).put("source", "camera_frame")
            .put("width", width).put("height", height)
            .put("jpeg_base64", Base64.encodeToString(jpeg, Base64.NO_WRAP)).toString()
        if (!queue.offer("${baseTopic.trimEnd('/')}/camera_frame" to frame)) {
            frameQueued.set(false)
            dropped.incrementAndGet()
        }
    }

    /** Transfer the original JPEG or MP4 in bounded MQTT packets while the app is open. */
    fun publishMedia(baseTopic: String, file: File, mime: String) {
        if (!running || !connected || !mediaSending.compareAndSet(false, true)) return
        val transferId = UUID.randomUUID().toString()
        Thread {
            try {
                val size = file.length()
                require(size in 1..100_000_000L && (mime == "image/jpeg" || mime == "video/mp4"))
                val total = ((size + 23_999) / 24_000).toInt()
                val digest = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { input ->
                    val buffer = ByteArray(24_000)
                    for (index in 0 until total) {
                        if (!running || !connected) throw IllegalStateException("Conexão interrompida")
                        val count = input.readNBytes(buffer, 0, buffer.size)
                        if (count <= 0) throw IllegalStateException("Arquivo incompleto")
                        digest.update(buffer, 0, count)
                        val payload = JSONObject().put("schema", 1).put("source", "camera_media")
                            .put("device_id", deviceId).put("utc_ms", System.currentTimeMillis())
                            .put("transfer_id", transferId).put("file_name", file.name)
                            .put("mime", mime).put("size_bytes", size).put("total", total)
                            .put("index", index).put("final", index == total - 1)
                            .put("chunk_base64", Base64.encodeToString(buffer, 0, count, Base64.NO_WRAP))
                        if (index == total - 1) payload.put("sha256", digest.digest().joinToString("") { "%02x".format(it) })
                        while (running && connected && !queue.offer(
                            "${baseTopic.trimEnd('/')}/camera_media" to payload.toString(), 500, TimeUnit.MILLISECONDS
                        )) { /* Backpressure; never allocate the whole video. */ }
                        if (!running || !connected) throw IllegalStateException("Conexão interrompida")
                    }
                }
            } catch (error: Exception) {
                if (running) onStatus("Falha no envio da mídia: ${error.localizedMessage}")
            } finally {
                mediaSending.set(false)
            }
        }.apply { name = "lyriq-media"; start() }
    }

    fun stop() {
        running = false
        drainPending()
        frameQueued.set(false)
        worker?.interrupt()
        worker = null
        onStatus("Desconectado")
    }
}
