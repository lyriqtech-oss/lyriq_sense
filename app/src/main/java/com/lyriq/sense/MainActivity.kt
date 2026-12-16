package com.lyriq.sense

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.GnssStatus
import android.location.GnssMeasurementsEvent
import android.location.OnNmeaMessageListener
import org.json.JSONArray
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.input.PasswordVisualTransformation
import java.util.Locale
import java.time.Instant
import org.json.JSONObject
import android.os.SystemClock
import android.telephony.TelephonyManager
import java.io.File
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.CameraController
import androidx.camera.view.video.AudioConfig
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import android.os.Handler
import android.os.Looper
import android.graphics.Bitmap
import android.graphics.Matrix
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.height

data class SensorPreview(val values: List<Float>, val accuracy: Int, val elapsedNs: Long)

class MainActivity : ComponentActivity(), SensorEventListener, LocationListener {
    private lateinit var manager: SensorManager
    private lateinit var orientationCalibration: OrientationCalibration
    private val lastOrientationPublish = mutableMapOf<Int, Long>()
    private lateinit var locationManager: LocationManager
    private lateinit var sessions: SessionStore
    private lateinit var mqtt: MqttStreamer
    private lateinit var cellular: CellularTransport
    private var streamingRequested by mutableStateOf(false)
    private var pendingBroker: BrokerConfig? = null
    private lateinit var hardware: HardwareModules
    private var cameraController: LifecycleCameraController? = null
    private val cameraAnalyzerExecutor = Executors.newSingleThreadExecutor()
    private var lastFrameAt = 0L
    private var cameraPreview by mutableStateOf(false)
    private var recording: Recording? = null
    private var videoStatus by mutableStateOf("Vídeo desligado")
    private var photoStatus by mutableStateOf("")
    private var lastPhoto: File? = null
    private var lastVideo: File? = null
    private var lastAudio: File? = null
    private var cameraInfo by mutableStateOf("Não consultado")
    private var networkInfo by mutableStateOf("Não consultado")
    private var scanInfo by mutableStateOf("Nenhuma busca ativa")
    private var deviceInfo by mutableStateOf("Não consultado")
    private var audioInfo by mutableStateOf("Microfone desligado")
    private var nfcInfo by mutableStateOf("Leitor NFC desligado")
    private var brokerHost by mutableStateOf("")
    private var brokerPort by mutableStateOf("8883")
    private var brokerTopic by mutableStateOf("lyriq/sense")
    private var brokerUser by mutableStateOf("")
    private var brokerPassword by mutableStateOf("")
    private var mqttStatus by mutableStateOf("Desconectado")
    private val streamListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!sensorEnabled(event.sensor)) return
            mqtt.publish(brokerTopic, "sensor", event.sensor.stringType, event.timestamp,
                event.values.map { it.toDouble() }.toDoubleArray(), event.accuracy.toString())
            orientationCalibration.angles(event.sensor.type, event.values)?.let { raw ->
                val previous = lastOrientationPublish[event.sensor.type] ?: 0L
                if (event.timestamp - previous < 100_000_000L) return@let
                lastOrientationPublish[event.sensor.type] = event.timestamp
                val relative = orientationCalibration.relative(event.sensor.type, raw)
                mqtt.publishPayload(brokerTopic, "orientation", JSONObject()
                    .put("sensor", event.sensor.stringType)
                    .put("elapsed_ns", event.timestamp)
                    .put("reference_set", orientationCalibration.hasReference(event.sensor.type))
                    .put("yaw_pitch_roll_degrees", JSONArray().apply {
                        relative.forEach { put(if (it.isFinite()) it else JSONObject.NULL) }
                    })
                    .put("accuracy", event.accuracy))
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
    private var sensors by mutableStateOf<List<Sensor>>(emptyList())
    private var disabledSensors by mutableStateOf<Set<String>>(emptySet())
    private var sensorPreviews by mutableStateOf<Map<String, SensorPreview>>(emptyMap())
    private val previewLastNs = mutableMapOf<String, Long>()
    private val overviewListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val key = sensorKey(event.sensor)
            if (!sensorEnabled(event.sensor) || section != "Sensores") return
            val last = previewLastNs[key] ?: 0L
            if (event.timestamp - last < 200_000_000L) return
            previewLastNs[key] = event.timestamp
            sensorPreviews = sensorPreviews + (key to SensorPreview(event.values.toList(), event.accuracy, event.timestamp))
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
    private var showSensorDetails by mutableStateOf(true)
    private var section by mutableStateOf("Sensores")
    private var sensorSearch by mutableStateOf("")
    private var sensorFilter by mutableStateOf("Todos")
    private var showGpsDetails by mutableStateOf(true)
    private var showDeviceDetails by mutableStateOf(true)
    private var selected by mutableStateOf<Sensor?>(null)
    private var values by mutableStateOf<List<Float>>(emptyList())
    private var accuracy by mutableStateOf<Int?>(null)
    private var frequency by mutableStateOf<Double?>(null)
    private var lastTimestamp = 0L
    private var requestedHz by mutableStateOf(20)
    private var selectedSamples by mutableStateOf(0L)
    private var history by mutableStateOf<List<Float>>(emptyList())
    private var orientationText by mutableStateOf("Indisponível")
    private var rawOrientation by mutableStateOf<List<Double>>(emptyList())
    private var distanceMeters by mutableStateOf(0f)
    private var previousLocation: Location? = null
    private val track = mutableListOf<Location>()
    private val triggerListener = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent) {
            if (event.sensor != selected) return
            runOnUiThread {
                values = event.values.toList()
                selectedSamples++
                history = (history + (event.values.firstOrNull() ?: 0f)).takeLast(120)
                message = "Disparo recebido • toque no sensor para armar novamente"
            }
            mqtt.publish(brokerTopic, "sensor", event.sensor.stringType,
                event.timestamp, event.values.map { it.toDouble() }.toDoubleArray(), "disparo")
        }
    }
    private var location by mutableStateOf<Location?>(null)
    private var satellites by mutableStateOf("Aguardando GNSS")
    private var satellitePoints by mutableStateOf<List<Triple<Float, Float, Boolean>>>(emptyList())
    private var routePoints by mutableStateOf<List<Pair<Double, Double>>>(emptyList())
    private var locationStatus by mutableStateOf("Permissão de localização necessária")
    private var sessionName by mutableStateOf<String?>(null)
    private var savedSessions by mutableStateOf<List<String>>(emptyList())
    private var message by mutableStateOf("")
    private var pendingExport: String? = null
    private val telemetryHandler = Handler(Looper.getMainLooper())
    private val telemetryTick = object : Runnable {
        override fun run() {
            if (!streamingRequested) return
            if (!is4g5g()) {
                if (mqtt.isRunning) {
                    mqtt.stop()
                    manager.unregisterListener(streamListener)
                }
                mqttStatus = "Aguardando 4G/5G para retomar MQTT"
            } else if (mqtt.isRunning) {
                mqtt.publishPayload(brokerTopic, "device", hardware.device())
                mqtt.publishPayload(brokerTopic, "connectivity", hardware.connectivity())
            }
            telemetryHandler.postDelayed(this, 10_000)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { startLocation() }
    private val hardwarePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { updateHardware() }
    private val mobilePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) requestCellularStreaming()
        else mqttStatus = "Permissão de rede móvel necessária para verificar 4G/5G"
    }
    private val activityPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) selected?.let(::registerSensor) else message = "Atividade não autorizada" }
    private val scanPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        scanInfo = hardware.startBleScan()
        updateHardware()
    }
    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) audioInfo = hardware.startAudio() else audioInfo = "Microfone não autorizado" }
    private val audioExport = registerForActivityResult(
        ActivityResultContracts.CreateDocument("audio/wav")
    ) { uri -> if (uri != null) lastAudio?.let { file ->
        try {
            contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            audioInfo = "Áudio WAV exportado"
        } catch (error: Exception) { audioInfo = "Falha na exportação: ${error.localizedMessage}" }
    } }
    private val photoExport = registerForActivityResult(
        ActivityResultContracts.CreateDocument("image/jpeg")
    ) { uri -> if (uri != null) lastPhoto?.let { file ->
        try { contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            photoStatus = "Foto exportada"
        } catch (error: Exception) { photoStatus = "Falha na exportação: ${error.localizedMessage}" }
    } }
    private val videoExport = registerForActivityResult(
        ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri -> if (uri != null) lastVideo?.let { file ->
        try { contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            videoStatus = "Vídeo exportado"
        } catch (error: Exception) { videoStatus = "Falha na exportação: ${error.localizedMessage}" }
    } }
    private val kmlLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.google-earth.kml+xml")
    ) { uri ->
        if (uri != null) try {
            contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { out ->
                out.write("""<?xml version="1.0" encoding="UTF-8"?><kml xmlns="http://www.opengis.net/kml/2.2"><Document><Placemark><name>Trajeto Lyriq Sense</name><LineString><coordinates>""")
                track.forEach { point ->
                    out.write("${point.longitude},${point.latitude}${if (point.hasAltitude()) ",${point.altitude}" else ""} ")
                }
                out.write("</coordinates></LineString></Placemark></Document></kml>")
            }
            message = "Trajeto KML exportado"
        } catch (error: Exception) { message = "Falha no KML: ${error.localizedMessage}" }
    }
    private val gpxLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/gpx+xml")
    ) { uri ->
        if (uri != null) {
            try {
                contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { out ->
                    out.write("""<?xml version="1.0" encoding="UTF-8"?><gpx version="1.1" creator="Lyriq Sense" xmlns="http://www.topografix.com/GPX/1/1"><trk><name>Trajeto Lyriq Sense</name><trkseg>""")
                    track.forEach { point ->
                        out.write("<trkpt lat=\"${point.latitude}\" lon=\"${point.longitude}\">")
                        if (point.hasAltitude()) out.write("<ele>${point.altitude}</ele>")
                        out.write("<time>${Instant.ofEpochMilli(point.time)}</time></trkpt>")
                    }
                    out.write("</trkseg></trk></gpx>")
                }
                message = "Trajeto GPX exportado"
            } catch (error: Exception) {
                message = "Falha no GPX: ${error.localizedMessage}"
            }
        }
    }
    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val name = pendingExport
        if (uri != null && name != null) {
            try {
                sessions.export(name, uri)
                message = "Sessão exportada"
            } catch (error: Exception) {
                message = "Falha ao exportar: ${error.localizedMessage}"
            }
        }
        pendingExport = null
    }

    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var used = 0
            for (index in 0 until status.satelliteCount) {
                if (status.usedInFix(index)) used++
            }
            satellites = "${status.satelliteCount} satélites visíveis • $used usados no fix"
            satellitePoints = (0 until status.satelliteCount).map { index ->
                Triple(status.getAzimuthDegrees(index), status.getElevationDegrees(index), status.usedInFix(index))
            }
            if (mqtt.isRunning) {
                for (index in 0 until status.satelliteCount) {
                    mqtt.publish(brokerTopic, "gnss", "satellite", SystemClock.elapsedRealtimeNanos(),
                        doubleArrayOf(
                            status.getSvid(index).toDouble(),
                            status.getConstellationType(index).toDouble(),
                            status.getAzimuthDegrees(index).toDouble(),
                            status.getElevationDegrees(index).toDouble(),
                            status.getCn0DbHz(index).toDouble(),
                            if (status.usedInFix(index)) 1.0 else 0.0
                        ), "svid,constellation,azimuth_deg,elevation_deg,cn0_dbhz,used_in_fix")
                }
            }
        }
    }

    private val measurementsCallback = object : GnssMeasurementsEvent.Callback() {
        override fun onGnssMeasurementsReceived(event: GnssMeasurementsEvent) {
            val samples = JSONArray()
            for (measurement in event.measurements) {
                samples.put(JSONObject()
                    .put("svid", measurement.svid)
                    .put("constellation", measurement.constellationType)
                    .put("cn0_dbhz", measurement.cn0DbHz)
                    .put("pseudorange_rate_mps", measurement.pseudorangeRateMetersPerSecond)
                    .put("state", measurement.state))
            }
            mqtt.publishPayload(brokerTopic, "gnss_raw", JSONObject()
                .put("elapsed_ns", SystemClock.elapsedRealtimeNanos())
                .put("measurements", samples))
        }
    }
    private val nmeaListener = OnNmeaMessageListener { sentence, timestamp ->
        mqtt.publishPayload(brokerTopic, "nmea", JSONObject()
            .put("elapsed_ms", timestamp).put("sentence", sentence))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        manager = getSystemService(SENSOR_SERVICE) as SensorManager
        orientationCalibration = OrientationCalibration(this)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        sessions = SessionStore(this)
        restoreTrack()
        mqtt = MqttStreamer(this) { status -> runOnUiThread {
            mqttStatus = status
            if (status.startsWith("Conectado")) updateHardware()
        } }
        cellular = CellularTransport(this,
            onReady = { runOnUiThread {
                if (streamingRequested && !mqtt.isRunning) {
                    try {
                        val config = pendingBroker ?: return@runOnUiThread
                        if (!is4g5g()) {
                            mqttStatus = "Aguardando 4G/5G para iniciar MQTT"
                            return@runOnUiThread
                        }
                        mqtt.start(config)
                        registerStreamSensors()
                    } catch (error: Exception) {
                        mqttStatus = error.localizedMessage ?: "Falha MQTT"
                        stopStreaming()
                    }
                }
            } },
            onLost = { reason ->
                mqtt.stop()
                runOnUiThread {
                    manager.unregisterListener(streamListener)
                    mqttStatus = "$reason • aguardando 4G/5G"
                }
            })
        hardware = HardwareModules(this) { kind, data ->
            if (kind != "audio_file") mqtt.publishPayload(brokerTopic, kind, data)
            runOnUiThread {
                if (kind == "audio_file") {
                    lastAudio = File(File(filesDir, "audio"), data.optString("file_name"))
                    audioInfo = "WAV salvo no celular: ${lastAudio?.name}"
                }
                if (kind == "audio") {
                    val bands = data.optJSONArray("frequency_bands_relative")
                    audioInfo = "RMS relativo: " + String.format(Locale.US, "%.3f", data.optDouble("rms_relative")) +
                        if (bands != null && bands.length() == 6) "\n125/250/500/1k/2k/4k Hz: " +
                            (0 until 6).joinToString(" / ") { String.format(Locale.US, "%.3f", bands.optDouble(it)) }
                        else ""
                }
                if (kind == "nfc") nfcInfo = "Tag detectada • tecnologias: " + data.optInt("technology_count")
                if (kind == "ble_scan" || kind == "wifi_scan")
                    scanInfo = "$kind: ${data.optInt("results")} resultados; melhor sinal ${data.optInt("strongest_rssi_dbm")} dBm"
            }
        }
        updateHardware()
        savedSessions = sessions.list()
        disabledSensors = getSharedPreferences("sensor_controls", MODE_PRIVATE)
            .getStringSet("disabled", emptySet())?.toSet() ?: emptySet()
        sensors = manager.getSensorList(Sensor.TYPE_ALL)
            .sortedWith(compareBy({ it.name }, { it.type }))
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFC591FF),
                onPrimary = Color(0xFF1C102A),
                secondary = Color(0xFF89DDE9),
                background = Color(0xFF0B0D14),
                surface = Color(0xFF171A25),
                onSurface = Color(0xFFF3F0FA),
                onSurfaceVariant = Color(0xFFADB0C1),
                outline = Color(0xFF3D3C4A)
            ), shapes = Shapes(medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp))) {
                Scaffold { padding ->
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            SenseHero(sensors.count { sensorEnabled(it) }, sensors.size,
                                streamingRequested, mqttStatus)
                        }
                        item { SenseNavigation(section) { section = it; registerOverviewSensors() } }
                        item {
                            SenseSectionTitle(section, when (section) {
                                "Sensores" -> "Explore as leituras e escolha o que fica ativo."
                                "GPS" -> "Posição, trajetória e satélites disponíveis."
                                "Módulos" -> "Teste câmera, áudio e conectividade."
                                "MQTT" -> "Configure a transmissão segura pela rede móvel."
                                else -> "Grave e exporte os dados locais."
                            })
                            if (section == "Sensores") {
                                TextButton(onClick = { showSensorDetails = !showSensorDetails }) {
                                    Text(if (showSensorDetails) "Ocultar detalhes técnicos" else "Mostrar detalhes técnicos")
                                }
                            }
                        }
                        if (section == "GPS") {
                        item {
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("GPS e GNSS", style = MaterialTheme.typography.titleLarge)
                                    Text(locationStatus)
                                    Text(satellites)
                                    SkyPlot(satellitePoints)
                                    RoutePlot(routePoints)
                                    location?.let {
                                        Text("Latitude: ${format(it.latitude)} • Longitude: ${format(it.longitude)}")
                                        Text("Precisão horizontal: ${it.accuracy} m • provedor: ${it.provider}")
                                        Text("Altitude: ${if (it.hasAltitude()) "${format(it.altitude)} m" else "indisponível"}")
                                        Text("Velocidade: ${if (it.hasSpeed()) "${format(it.speed * 3.6)} km/h" else "indisponível"}")
                                        Text("Direção: ${if (it.hasBearing()) "${format(it.bearing.toDouble())}°" else "indisponível"}")
                                        Text("Distância do trajeto: ${format(distanceMeters.toDouble())} m • pontos: ${track.size}")
                                        Button(onClick = { clearTrack() }) { Text("Limpar trajeto local") }
                                        Button(onClick = { gpxLauncher.launch("lyriq-sense-trajeto.gpx") }) { Text("Exportar GPX") }
                                        Button(onClick = { kmlLauncher.launch("lyriq-sense-trajeto.kml") }) { Text("Exportar KML") }
                                    }
                                    Button(onClick = { permissionLauncher.launch(arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )) }) { Text("Autorizar localização") }
                                }
                            }
                        }
                        }
                        if (section == "Módulos") {
                            item {
                                SensePanel("Imagem", "Câmera", if (cameraPreview) "Prévia ativa • envio JPEG com MQTT ligado" else "Prévia desligada") {
                                    Text("Fotos JPEG e vídeo MP4 ficam no aparelho até serem enviados ou exportados.")
                                    Button(onClick = {
                                        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                                            hardwarePermissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                                        } else {
                                            cameraPreview = !cameraPreview
                                            if (!cameraPreview) { recording?.stop(); cameraController?.unbind() }
                                        }
                                    }, modifier = Modifier.fillMaxWidth()) {
                                        Text(if (cameraPreview) "Fechar câmera" else "Abrir câmera")
                                    }
                                    if (photoStatus.isNotEmpty()) Text(photoStatus)
                                    Text(videoStatus, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        if (cameraPreview) {
                            item {
                                SensePanel("Prévia", "Câmera ao vivo", "Quadros JPEG pelo MQTT quando a transmissão está ativa") {
                                AndroidView(
                                    factory = { context ->
                                        val controller = LifecycleCameraController(context)
                                        controller.setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.VIDEO_CAPTURE or CameraController.IMAGE_ANALYSIS)
                                        controller.setImageAnalysisOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                                        controller.setImageAnalysisAnalyzer(cameraAnalyzerExecutor) { frame -> publishPreviewFrame(frame) }
                                        cameraController = controller
                                        PreviewView(context).apply {
                                            this.controller = controller
                                            controller.bindToLifecycle(this@MainActivity)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().height(300.dp)
                                )
                                Button(onClick = { capturePhoto() }) { Text("Capturar foto JPEG") }
                                Button(onClick = {
                                    cameraController?.let { controller ->
                                        controller.cameraSelector = if (controller.cameraSelector == CameraSelector.DEFAULT_BACK_CAMERA)
                                            CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                                    }
                                }) { Text("Alternar câmera") }
                                Button(onClick = { toggleVideo() }) { Text(if (recording == null) "Gravar vídeo (sem áudio)" else "Parar vídeo") }
                                if (lastPhoto != null) {
                                    Button(onClick = { photoExport.launch(lastPhoto!!.name) }) { Text("Exportar foto") }
                                    Button(onClick = { mqtt.publishMedia(brokerTopic, lastPhoto!!, "image/jpeg") }) { Text("Reenviar foto por MQTT") }
                                }
                                if (lastVideo != null) {
                                    Button(onClick = { videoExport.launch(lastVideo!!.name) }) { Text("Exportar vídeo") }
                                    Button(onClick = { mqtt.publishMedia(brokerTopic, lastVideo!!, "video/mp4") }) { Text("Reenviar MP4 por MQTT") }
                                }
                                }
                            }
                        }
                            item {
                                SensePanel("Som", "Microfone", if (hardware.isAudioRunning) "Captura ativa" else "Desligado") {
                                    Text(audioInfo)
                                    Button(onClick = {
                                        if (hardware.isAudioRunning) {
                                            hardware.stopAudio()
                                            audioInfo = "Microfone desligado"
                                        } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                                            PackageManager.PERMISSION_GRANTED) audioInfo = hardware.startAudio()
                                        else audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }, modifier = Modifier.fillMaxWidth()) {
                                        Text(if (hardware.isAudioRunning) "Parar microfone" else "Iniciar microfone")
                                    }
                                    Button(onClick = { audioInfo = hardware.startWavCapture() },
                                        modifier = Modifier.fillMaxWidth(), enabled = hardware.isAudioRunning) {
                                        Text("Gravar amostra WAV de 10 s")
                                    }
                                    if (lastAudio != null) Button(onClick = { audioExport.launch(lastAudio!!.name) },
                                        modifier = Modifier.fillMaxWidth()) { Text("Exportar áudio WAV") }
                                }
                            }
                            item {
                                SensePanel("Redes", "Conectividade", networkInfo) {
                                    Text(scanInfo)
                                    Button(onClick = {
                                        if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED ||
                                            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                                            scanPermissionLauncher.launch(arrayOf(
                                                Manifest.permission.BLUETOOTH_SCAN,
                                                Manifest.permission.ACCESS_FINE_LOCATION
                                            ))
                                        } else scanInfo = hardware.startBleScan()
                                    }, modifier = Modifier.fillMaxWidth()) { Text("Testar Bluetooth BLE") }
                                    Button(onClick = { scanInfo = hardware.scanWifi() },
                                        modifier = Modifier.fillMaxWidth()) { Text("Testar Wi-Fi") }
                                    TextButton(onClick = {
                                        hardwarePermissionLauncher.launch(arrayOf(
                                            Manifest.permission.CAMERA,
                                            Manifest.permission.BLUETOOTH_CONNECT,
                                            Manifest.permission.READ_PHONE_STATE
                                        ))
                                    }) { Text("Atualizar rede móvel e permissões") }
                                }
                            }
                            item {
                                SensePanel("Proximidade", "NFC", nfcInfo) {
                                    Button(onClick = {
                                        nfcInfo = if (hardware.isNfcReading) {
                                            hardware.stopNfc()
                                            "Leitor NFC desligado"
                                        } else hardware.startNfc()
                                    }, modifier = Modifier.fillMaxWidth()) {
                                        Text(if (hardware.isNfcReading) "Parar leitura NFC" else "Iniciar leitura NFC")
                                    }
                                }
                            }
                            item {
                                SensePanel("Hardware", "Sistema", deviceInfo) {
                                    TextButton(onClick = { hardwarePermissionLauncher.launch(arrayOf(
                                        Manifest.permission.CAMERA, Manifest.permission.BLUETOOTH_CONNECT
                                    )) }) { Text("Atualizar diagnóstico") }
                                }
                            }
                        }
                        if (section == "MQTT") {
                            item {
                                SensePanel("Conexão segura", "Broker MQTT", "Configure o destino na VPS. A transmissão usa somente 4G/5G.") {
                                    OutlinedTextField(brokerHost, { brokerHost = it },
                                        label = { Text("Domínio ou IP do broker") }, singleLine = true,
                                        modifier = Modifier.fillMaxWidth())
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        OutlinedTextField(brokerPort, { brokerPort = it },
                                            label = { Text("Porta TLS") }, singleLine = true,
                                            modifier = Modifier.weight(1f))
                                        OutlinedTextField(brokerTopic, { brokerTopic = it },
                                            label = { Text("Tópico base") }, singleLine = true,
                                            modifier = Modifier.weight(2f))
                                    }
                                    OutlinedTextField(brokerUser, { brokerUser = it },
                                        label = { Text("Usuário") }, singleLine = true,
                                        modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(brokerPassword, { brokerPassword = it },
                                        label = { Text("Senha") }, visualTransformation = PasswordVisualTransformation(),
                                        singleLine = true, modifier = Modifier.fillMaxWidth())
                                    Button(onClick = {
                                        if (streamingRequested) {
                                            stopStreaming()
                                        } else {
                                            val port = brokerPort.toIntOrNull()
                                            if (port == null || brokerHost.isBlank() || brokerTopic.isBlank()) {
                                                mqttStatus = "Informe broker, porta e tópico"
                                            } else {
                                                pendingBroker = BrokerConfig(brokerHost, port, brokerTopic, brokerUser, brokerPassword)
                                                if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED)
                                                    requestCellularStreaming()
                                                else mobilePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
                                            }
                                        }
                                    }, modifier = Modifier.fillMaxWidth()) {
                                        Text(if (streamingRequested) "Parar transmissão" else "Transmitir só por 4G/5G")
                                    }
                                }
                            }
                            item {
                                SensePanel("Diagnóstico", "Estado da transmissão", mqttStatus) {
                                    Text("Na fila: ${mqtt.pendingCount}  •  descartadas: ${mqtt.droppedCount}",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("As leituras locais continuam disponíveis sem internet.",
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        if (section == "Sessões") {
                            item {
                                SensePanel("Registro local", "Sessão de sensores",
                                    sessionName?.let { "Gravando $it • ${sessions.sampleCount} amostras" }
                                        ?: "Nenhuma gravação ativa") {
                                    Button(onClick = {
                                        if (sessions.isRecording) {
                                            sessions.stop()
                                            sessionName = null
                                            savedSessions = sessions.list()
                                        } else {
                                            try { sessionName = sessions.start() }
                                            catch (error: Exception) {
                                                message = "Falha ao iniciar: ${error.localizedMessage}"
                                            }
                                        }
                                    }, modifier = Modifier.fillMaxWidth()) {
                                        Text(if (sessionName == null) "Iniciar gravação" else "Finalizar gravação")
                                    }
                                    if (message.isNotEmpty()) Text(message)
                                }
                            }
                            if (savedSessions.isNotEmpty()) item {
                                SenseSectionTitle("Arquivos salvos", "Toque para exportar uma sessão CSV.")
                            }
                            items(savedSessions) { name ->
                                Card(Modifier.fillMaxWidth().clickable {
                                    pendingExport = name
                                    exportLauncher.launch(name)
                                }) {
                                    Column(Modifier.padding(18.dp)) {
                                        Text(name, style = MaterialTheme.typography.titleMedium)
                                        Text("Exportar sessão", color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        if (section == "Sensores") {
                            item {
                                OutlinedTextField(value = sensorSearch, onValueChange = { sensorSearch = it },
                                    label = { Text("Buscar sensor") }, modifier = Modifier.fillMaxWidth(),
                                    singleLine = true)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("Todos", "Ligados", "Desligados").forEach { filter ->
                                        FilterChip(selected = sensorFilter == filter,
                                            onClick = { sensorFilter = filter },
                                            label = { Text(filter) })
                                    }
                                }
                            }
selected?.let { sensor ->
                            item {
                                Card(Modifier.fillMaxWidth(),
                                    colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color(0xFF231D31)),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF6A4C83))) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text("LEITURA EM FOCO", color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.labelMedium)
                                        Text(sensor.name, style = MaterialTheme.typography.titleLarge)
                                        if (showSensorDetails) {
                                            Text("Fabricante: ${sensor.vendor} • tipo: ${sensor.stringType}")
                                            Text("Resolução: ${sensor.resolution} • alcance: ${sensor.maximumRange}")
                                            Text("Consumo informado: ${sensor.power} mA")
                                            Text("Atraso mínimo: ${sensor.minDelay} µs • FIFO: ${sensor.fifoMaxEventCount}")
                                            Text("Wake-up: ${if (sensor.isWakeUpSensor) "sim" else "não"}")
                                        }
                                        Text("Valores: ${if (values.isEmpty()) "aguardando amostra" else values.joinToString { format(it.toDouble()) }}")
                                        Text("Unidade: ${sensorUnit(sensor.type)}")
                                        SensorChart(history)
                                        Text("Precisão: ${accuracy?.toString() ?: "indisponível"}")
                                        Text("Frequência solicitada: $requestedHz Hz • recebidas: $selectedSamples")
                                        Text("Frequência efetiva: ${frequency?.let { "${format(it)} Hz" } ?: "aguardando amostras"}")
                                        if (sensor.type in listOf(Sensor.TYPE_ACCELEROMETER,
                                                Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR))
                                            Column {
                                                Text("Orientação: $orientationText")
                                                androidx.compose.foundation.layout.Row {
                                                    TextButton(onClick = {
                                                        if (rawOrientation.size == 3) {
                                                            orientationCalibration.calibrate(sensor.type, rawOrientation.toDoubleArray())
                                                            orientationText = orientationLabel(sensor.type, rawOrientation.toDoubleArray())
                                                        }
                                                    }, enabled = rawOrientation.size == 3) { Text("Definir posição atual como zero") }
                                                    TextButton(onClick = {
                                                        orientationCalibration.clear(sensor.type)
                                                        if (rawOrientation.size == 3)
                                                            orientationText = orientationLabel(sensor.type, rawOrientation.toDoubleArray())
                                                    }) { Text("Limpar referência") }
                                                }
                                            }
                                        if (sensor.reportingMode != Sensor.REPORTING_MODE_ONE_SHOT) {
                                            androidx.compose.foundation.layout.Row {
                                                listOf(1, 10, 20, 50, 100).forEach { hz ->
                                                    TextButton(onClick = {
                                                        requestedHz = hz
                                                        select(sensor)
                                                    }) { Text("$hz") }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        items(sensors.filter { sensor ->
                            (sensorSearch.isBlank() || sensor.name.contains(sensorSearch, ignoreCase = true) ||
                                sensor.stringType.contains(sensorSearch, ignoreCase = true)) &&
                            (sensorFilter == "Todos" || (sensorFilter == "Ligados") == sensorEnabled(sensor))
                        }) { sensor ->
                            SenseSensorTile(sensor, sensorEnabled(sensor), selected == sensor,
                                showSensorDetails, sensorUnit(sensor.type), sensorPreviews[sensorKey(sensor)],
                                onView = { select(sensor) }, onToggle = { toggleSensor(sensor) })
                        }
                        }
                    }
                }
            }
        }
    }

    private fun publishPreviewFrame(frame: ImageProxy) {
        try {
            val now = SystemClock.elapsedRealtime()
            if (!mqtt.canAcceptFrame || now - lastFrameAt < 50L) return
            lastFrameAt = now
            val plane = frame.planes[0]
            val width = frame.width
            val height = frame.height
            if (width <= 0 || height <= 0 || width.toLong() * height > 12_000_000L) return
            val bytes = ByteArray(width * height * 4)
            val buffer = plane.buffer
            for (row in 0 until height) {
                buffer.position(row * plane.rowStride)
                buffer.get(bytes, row * width * 4, width * 4)
            }
            val full = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            full.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
            val targetWidth = 400
            val targetHeight = (height * targetWidth / width).coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(full, targetWidth, targetHeight, true)
            val angle = frame.imageInfo.rotationDegrees
            val upright = if (angle == 0) scaled else Bitmap.createBitmap(
                scaled, 0, 0, scaled.width, scaled.height,
                Matrix().apply { postRotate(angle.toFloat()) }, true
            )
            val output = ByteArrayOutputStream()
            upright.compress(Bitmap.CompressFormat.JPEG, 35, output)
            if (output.size() > 48_000) {
                output.reset()
                upright.compress(Bitmap.CompressFormat.JPEG, 25, output)
            }
            mqtt.publishFrame(brokerTopic, output.toByteArray(), upright.width, upright.height)
            if (upright !== scaled) upright.recycle()
            if (scaled !== full) scaled.recycle()
            full.recycle()
        } catch (_: Exception) {
            // A frame may be dropped while the camera changes or closes.
        } finally {
            frame.close()
        }
    }

    private fun toggleVideo() {
        recording?.let { it.stop(); recording = null; videoStatus = "Finalizando vídeo"; return }
        val controller = cameraController ?: return
        val folder = File(filesDir, "videos").apply { mkdirs() }
        val file = File(folder, "sense-${System.currentTimeMillis()}.mp4")
        val output = FileOutputOptions.Builder(file).setFileSizeLimit(95_000_000L).build()
        try {
            recording = controller.startRecording(output, AudioConfig.AUDIO_DISABLED, mainExecutor) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> videoStatus = "Gravando • limite de 60 s / 95 MB"
                    is VideoRecordEvent.Finalize -> {
                        recording = null
                        videoStatus = if (event.hasError()) "Falha no vídeo: ${event.error}"
                            else "Vídeo salvo: ${file.name}"
                        if (!event.hasError()) {
                            lastVideo = file
                            mqtt.publishMedia(brokerTopic, file, "video/mp4")
                        }
                        if (!event.hasError()) mqtt.publishPayload(brokerTopic, "camera_event",
                            JSONObject().put("video_file_name", file.name)
                                .put("size_bytes", file.length()))
                    }
                }
            }
            Handler(Looper.getMainLooper()).postDelayed({ recording?.stop() }, 60_000)
        } catch (error: Exception) {
            videoStatus = "Vídeo indisponível: ${error.localizedMessage}"
        }
    }

    private fun capturePhoto() {
        val controller = cameraController ?: return
        val directory = File(filesDir, "photos").apply { mkdirs() }
        val file = File(directory, "sense-${System.currentTimeMillis()}.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        controller.takePicture(options, mainExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                lastPhoto = file
                photoStatus = "Foto salva no armazenamento privado: ${file.name}"
                mqtt.publishMedia(brokerTopic, file, "image/jpeg")
                mqtt.publishPayload(brokerTopic, "camera_event",
                    JSONObject().put("file_name", file.name).put("size_bytes", file.length())
                        .put("elapsed_ns", SystemClock.elapsedRealtimeNanos()))
            }
            override fun onError(exception: ImageCaptureException) {
                photoStatus = "Falha na captura: ${exception.localizedMessage}"
            }
        })
    }

    private fun updateHardware() {
        val camera = hardware.camera()
        val connectivity = hardware.connectivity()
        val device = hardware.device()
        cameraInfo = camera.toString()
        networkInfo = connectivity.toString()
        deviceInfo = device.toString()
        mqtt.publishPayload(brokerTopic, "camera", camera)
        mqtt.publishPayload(brokerTopic, "connectivity", connectivity)
        mqtt.publishPayload(brokerTopic, "device", device)
    }

    @androidx.compose.runtime.Composable
    private fun SkyPlot(points: List<Triple<Float, Float, Boolean>>) {
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val radius = minOf(cx, cy) - 10f
            if (radius <= 0f) return@Canvas
            listOf(1f, .66f, .33f).forEach { fraction ->
                drawCircle(Color.DarkGray, radius * fraction,
                    center = androidx.compose.ui.geometry.Offset(cx, cy),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
            }
            points.forEach { (azimuth, elevation, used) ->
                val angle = Math.toRadians(azimuth.toDouble())
                val distance = radius * (90f - elevation.coerceIn(0f, 90f)) / 90f
                drawCircle(if (used) Color.Green else Color(0xFF8B5CF6), 4f,
                    androidx.compose.ui.geometry.Offset(
                        cx + kotlin.math.sin(angle).toFloat() * distance,
                        cy - kotlin.math.cos(angle).toFloat() * distance))
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun RoutePlot(points: List<Pair<Double, Double>>) {
        Canvas(Modifier.fillMaxWidth().height(100.dp)) {
            if (points.size < 2) return@Canvas
            val minLat = points.minOf { it.first }
            val maxLat = points.maxOf { it.first }
            val minLon = points.minOf { it.second }
            val maxLon = points.maxOf { it.second }
            val latRange = (maxLat - minLat).takeIf { it > 0 } ?: .00001
            val lonRange = (maxLon - minLon).takeIf { it > 0 } ?: .00001
            val path = Path()
            points.forEachIndexed { index, point ->
                val x = ((point.second - minLon) / lonRange * size.width).toFloat()
                val y = (size.height - (point.first - minLat) / latRange * size.height).toFloat()
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, Color.Cyan, style = androidx.compose.ui.graphics.drawscope.Stroke(3f))
        }
    }

    private fun sensorUnit(type: Int): String = when (type) {
        Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_GRAVITY -> "m/s²"
        Sensor.TYPE_GYROSCOPE -> "rad/s"
        Sensor.TYPE_MAGNETIC_FIELD -> "µT"
        Sensor.TYPE_LIGHT -> "lx"
        Sensor.TYPE_PRESSURE -> "hPa"
        Sensor.TYPE_PROXIMITY -> "cm"
        Sensor.TYPE_AMBIENT_TEMPERATURE -> "°C"
        Sensor.TYPE_RELATIVE_HUMIDITY -> "%"
        Sensor.TYPE_STEP_COUNTER -> "passos"
        else -> "conforme especificação do sensor"
    }

    @androidx.compose.runtime.Composable
    private fun SensorChart(samples: List<Float>) {
        Canvas(Modifier.fillMaxWidth().height(100.dp)) {
            if (samples.size < 2) return@Canvas
            val min = samples.minOrNull() ?: return@Canvas
            val max = samples.maxOrNull() ?: return@Canvas
            val range = (max - min).takeIf { it > 0f } ?: 1f
            val path = Path()
            samples.forEachIndexed { index, value ->
                val x = index.toFloat() / (samples.size - 1) * size.width
                val y = size.height - (value - min) / range * size.height
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, Color(0xFF8B5CF6), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f))
        }
    }

    private fun format(value: Double) = String.format(Locale.US, "%.4f", value)

    private fun select(sensor: Sensor) {
        if (!sensorEnabled(sensor)) return
        manager.unregisterListener(this)
        manager.cancelTriggerSensor(triggerListener, selected)
        selected = sensor
        selectedSamples = 0
        rawOrientation = emptyList()
        orientationText = "Indisponível"
        history = emptyList()
        values = emptyList()
        accuracy = null
        frequency = null
        lastTimestamp = 0L
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            registerSensor(sensor)
        }
    }

    private fun registerSensor(sensor: Sensor) {
        if (sensor.type in listOf(Sensor.TYPE_STEP_COUNTER, Sensor.TYPE_STEP_DETECTOR,
                Sensor.TYPE_SIGNIFICANT_MOTION) &&
            checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
            activityPermissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
            return
        }
        try {
        if (sensor.reportingMode == Sensor.REPORTING_MODE_ONE_SHOT) {
            message = if (manager.requestTriggerSensor(triggerListener, sensor))
                "Sensor armado: aguardando disparo" else "Sensor de disparo indisponível"
        } else {
            if (!manager.registerListener(this, sensor, 1_000_000 / requestedHz))
                message = "Não foi possível iniciar este sensor"
        }
        } catch (_: SecurityException) { message = "Permissão necessária para este sensor" }
    }

    override fun onStart() {
        super.onStart()
        selected?.let(::registerSensor)
        registerOverviewSensors()
        startLocation()
    }

    private fun requestCellularStreaming() {
        streamingRequested = true
        mqttStatus = "Aguardando dados móveis (4G/5G)…"
        cellular.request()
        telemetryHandler.removeCallbacks(telemetryTick)
        telemetryHandler.post(telemetryTick)
    }

    private fun is4g5g(): Boolean {
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return false
        return try {
            val phone = getSystemService(TELEPHONY_SERVICE) as TelephonyManager
            phone.dataNetworkType == TelephonyManager.NETWORK_TYPE_LTE ||
                phone.dataNetworkType == TelephonyManager.NETWORK_TYPE_NR
        } catch (_: SecurityException) { false }
    }

    private fun sensorKey(sensor: Sensor) = "${sensor.type}|${sensor.name}|${sensor.vendor}"

    private fun sensorEnabled(sensor: Sensor) = sensorKey(sensor) !in disabledSensors

    private fun registerOverviewSensors() {
        manager.unregisterListener(overviewListener)
        if (section != "Sensores" || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        sensors.filter { sensorEnabled(it) && (it.reportingMode == Sensor.REPORTING_MODE_CONTINUOUS ||
            it.reportingMode == Sensor.REPORTING_MODE_ON_CHANGE) }.forEach { sensor ->
            if (sensor.type in listOf(Sensor.TYPE_STEP_COUNTER, Sensor.TYPE_STEP_DETECTOR) &&
                checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) return@forEach
            try { manager.registerListener(overviewListener, sensor, 200_000) }
            catch (_: SecurityException) { /* Show unavailable until permission is granted. */ }
        }
    }

    private fun toggleSensor(sensor: Sensor) {
        val key = sensorKey(sensor)
        disabledSensors = if (key in disabledSensors) disabledSensors - key else disabledSensors + key
        getSharedPreferences("sensor_controls", MODE_PRIVATE).edit()
            .putStringSet("disabled", disabledSensors.toSet()).apply()
        if (!sensorEnabled(sensor) && selected == sensor) {
            manager.unregisterListener(this)
            manager.cancelTriggerSensor(triggerListener, sensor)
            selected = null
        }
        sensorPreviews = sensorPreviews - key
        previewLastNs.remove(key)
        registerOverviewSensors()
        if (mqtt.isRunning) registerStreamSensors()
    }

    private fun registerStreamSensors() {
        manager.unregisterListener(streamListener)
        sensors.filter { sensorEnabled(it) && ( it.reportingMode == Sensor.REPORTING_MODE_CONTINUOUS ||
            it.reportingMode == Sensor.REPORTING_MODE_ON_CHANGE) }.forEach {
            try {
                if (it.type !in listOf(Sensor.TYPE_STEP_COUNTER, Sensor.TYPE_STEP_DETECTOR,
                        Sensor.TYPE_SIGNIFICANT_MOTION) ||
                    checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED)
                    manager.registerListener(streamListener, it, SensorManager.SENSOR_DELAY_NORMAL)
            } catch (_: SecurityException) { /* unavailable without permission */ }
        }
    }

    private fun stopStreaming() {
        streamingRequested = false
        pendingBroker = null
        manager.unregisterListener(streamListener)
        telemetryHandler.removeCallbacks(telemetryTick)
        mqtt.stop()
        cellular.stop()
    }

    @Suppress("MissingPermission")
    private fun startLocation() {
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            locationStatus = "Permissão de localização precisa necessária"
            return
        }
        if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            locationStatus = "Ative o GPS nas configurações do dispositivo"
            return
        }
        try {
            locationManager.removeUpdates(this)
            locationManager.unregisterGnssStatusCallback(gnssCallback)
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this)
            locationManager.registerGnssStatusCallback(mainExecutor, gnssCallback)
            try { locationManager.registerGnssMeasurementsCallback(mainExecutor, measurementsCallback) }
            catch (_: RuntimeException) { /* Raw measurements unavailable */ }
            try { locationManager.addNmeaListener(mainExecutor, nmeaListener) }
            catch (_: RuntimeException) { /* NMEA unavailable */ }
            locationStatus = "Aguardando posição GPS"
        } catch (error: SecurityException) {
            locationStatus = "Acesso à localização negado"
        } catch (error: IllegalArgumentException) {
            locationStatus = "GPS indisponível neste dispositivo"
        }
    }

    override fun onStop() {
        manager.unregisterListener(overviewListener)
        manager.unregisterListener(this)
        manager.cancelTriggerSensor(triggerListener, selected)
        stopStreaming()
        hardware.stop()
        recording?.stop()
        recording = null
        cameraController?.unbind()
        cameraPreview = false
        audioInfo = "Microfone desligado"
        nfcInfo = "Leitor NFC desligado"
        locationManager.removeUpdates(this)
        locationManager.unregisterGnssStatusCallback(gnssCallback)
        locationManager.unregisterGnssMeasurementsCallback(measurementsCallback)
        locationManager.removeNmeaListener(nmeaListener)
        sessions.stop()
        sessionName = null
        savedSessions = sessions.list()
        super.onStop()
    }

    override fun onDestroy() {
        sessions.stop()
        super.onDestroy()
    }

    private fun restoreTrack() {
        val file = File(filesDir, "gps-track.csv")
        if (!file.exists()) return
        try {
            file.useLines { lines ->
                lines.take(10_000).forEach { row ->
                    val parts = row.split(',')
                    if (parts.size != 5) return@forEach
                    val lat = parts[1].toDoubleOrNull() ?: return@forEach
                    val lon = parts[2].toDoubleOrNull() ?: return@forEach
                    if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return@forEach
                    val point = Location(LocationManager.GPS_PROVIDER).apply {
                        time = parts[0].toLongOrNull() ?: 0L
                        latitude = lat
                        longitude = lon
                        altitude = parts[3].toDoubleOrNull() ?: 0.0
                        accuracy = parts[4].toFloatOrNull() ?: 0f
                    }
                    track.add(point)
                }
            }
            routePoints = track.takeLast(300).map { it.latitude to it.longitude }
            track.zipWithNext().forEach { (a, b) ->
                if (a.accuracy <= 50f && b.accuracy <= 50f) {
                    val segment = a.distanceTo(b)
                    if (segment < 1000f) distanceMeters += segment
                }
            }
            previousLocation = track.lastOrNull()
        } catch (_: Exception) { locationStatus = "Falha ao recuperar trajeto GPS" }
    }

    private fun clearTrack() {
        track.clear()
        routePoints = emptyList()
        previousLocation = null
        distanceMeters = 0f
        File(filesDir, "gps-track.csv").delete()
    }

    override fun onLocationChanged(newLocation: Location) {
        previousLocation?.let { previous ->
            if (previous.accuracy <= 50f && newLocation.accuracy <= 50f) {
                val segment = previous.distanceTo(newLocation)
                if (segment < 1000f) distanceMeters += segment
            }
        }
        previousLocation = newLocation
        if (track.size < 10000) {
            track.add(newLocation)
            try {
                File(filesDir, "gps-track.csv").appendText(
                    "${newLocation.time},${newLocation.latitude},${newLocation.longitude},${newLocation.altitude},${newLocation.accuracy}\n"
                )
            } catch (_: Exception) { locationStatus = "Trajeto em memória; falha ao salvar localmente" }
        }
        routePoints = (routePoints + (newLocation.latitude to newLocation.longitude)).takeLast(300)
        location = newLocation
        locationStatus = "Posição atualizada"
        val payload = listOf(newLocation.latitude, newLocation.longitude,
            if (newLocation.hasAltitude()) newLocation.altitude else null,
            if (newLocation.hasSpeed()) newLocation.speed else null,
            newLocation.accuracy).joinToString(";") { it?.toString() ?: "" }
        sessions.append(newLocation.elapsedRealtimeNanos, "gps", newLocation.provider ?: "gps",
            payload, newLocation.accuracy.toString())
        mqtt.publish(brokerTopic, "gps", newLocation.provider ?: "gps", newLocation.elapsedRealtimeNanos,
            doubleArrayOf(newLocation.latitude, newLocation.longitude,
                if (newLocation.hasAltitude()) newLocation.altitude else Double.NaN,
                if (newLocation.hasSpeed()) newLocation.speed.toDouble() else Double.NaN,
                newLocation.accuracy.toDouble()), newLocation.accuracy.toString())
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor != selected) return
        val elapsed = event.timestamp - lastTimestamp
        if (lastTimestamp != 0L && elapsed > 0L) frequency = 1_000_000_000.0 / elapsed
        lastTimestamp = event.timestamp
        values = event.values.toList()
        selectedSamples++
        event.values.firstOrNull()?.let { history = (history + it).takeLast(120) }
        orientationCalibration.angles(event.sensor.type, event.values)?.let { raw ->
            rawOrientation = raw.toList()
            orientationText = orientationLabel(event.sensor.type, raw)
        }
        accuracy = event.accuracy
        sessions.append(event.timestamp, "sensor", event.sensor.stringType,
            event.values.joinToString(";"), event.accuracy.toString())
    }

    private fun orientationLabel(type: Int, raw: DoubleArray): String {
        val relative = orientationCalibration.relative(type, raw)
        val prefix = if (orientationCalibration.hasReference(type)) "Relativa à referência" else "Sem referência"
        return if (type == Sensor.TYPE_ACCELEROMETER)
            "$prefix • pitch ${format(relative[1])}° • roll ${format(relative[2])}° (acelerômetro)"
        else
            "$prefix • yaw ${format(relative[0])}° • pitch ${format(relative[1])}° • roll ${format(relative[2])}°"
    }

    override fun onAccuracyChanged(sensor: Sensor?, newAccuracy: Int) {
        if (sensor == selected) accuracy = newAccuracy
    }
}
