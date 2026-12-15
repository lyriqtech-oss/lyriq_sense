package com.lyriq.sense

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale

class MainActivity : ComponentActivity(), SensorEventListener, LocationListener {
    private lateinit var manager: SensorManager
    private lateinit var locationManager: LocationManager
    private lateinit var sessions: SessionStore
    private var sensors by mutableStateOf<List<Sensor>>(emptyList())
    private var selected by mutableStateOf<Sensor?>(null)
    private var values by mutableStateOf<List<Float>>(emptyList())
    private var accuracy by mutableStateOf<Int?>(null)
    private var frequency by mutableStateOf<Double?>(null)
    private var lastTimestamp = 0L
    private var location by mutableStateOf<Location?>(null)
    private var satellites by mutableStateOf("Aguardando GNSS")
    private var locationStatus by mutableStateOf("Permissão de localização necessária")
    private var sessionName by mutableStateOf<String?>(null)
    private var savedSessions by mutableStateOf<List<String>>(emptyList())
    private var message by mutableStateOf("")
    private var pendingExport: String? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { startLocation() }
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
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        manager = getSystemService(SENSOR_SERVICE) as SensorManager
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        sessions = SessionStore(this)
        savedSessions = sessions.list()
        sensors = manager.getSensorList(Sensor.TYPE_ALL)
            .sortedWith(compareBy({ it.name }, { it.type }))
        setContent {
            MaterialTheme {
                Scaffold { padding ->
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Text("Lyriq Sense", style = MaterialTheme.typography.headlineMedium)
                            Text("${sensors.size} sensores acessíveis")
                        }
                        item {
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("GPS e GNSS", style = MaterialTheme.typography.titleLarge)
                                    Text(locationStatus)
                                    Text(satellites)
                                    location?.let {
                                        Text("Latitude: ${format(it.latitude)} • Longitude: ${format(it.longitude)}")
                                        Text("Precisão horizontal: ${it.accuracy} m • provedor: ${it.provider}")
                                        Text("Altitude: ${if (it.hasAltitude()) "${format(it.altitude)} m" else "indisponível"}")
                                        Text("Velocidade: ${if (it.hasSpeed()) "${format(it.speed * 3.6)} km/h" else "indisponível"}")
                                        Text("Direção: ${if (it.hasBearing()) "${format(it.bearing.toDouble())}°" else "indisponível"}")
                                    }
                                    Button(onClick = { permissionLauncher.launch(arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )) }) { Text("Autorizar localização") }
                                }
                            }
                        }
                        item {
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Sessões", style = MaterialTheme.typography.titleLarge)
                                    Text(sessionName?.let { "Gravando: $it • ${sessions.sampleCount} amostras" }
                                        ?: "Nenhuma gravação ativa")
                                    Button(onClick = {
                                        if (sessions.isRecording) {
                                            sessions.stop()
                                            sessionName = null
                                            savedSessions = sessions.list()
                                        } else {
                                            try {
                                                sessionName = sessions.start()
                                            } catch (error: Exception) {
                                                message = "Falha ao iniciar: ${error.localizedMessage}"
                                            }
                                        }
                                    }) { Text(if (sessionName == null) "Iniciar gravação" else "Finalizar gravação") }
                                    if (message.isNotEmpty()) Text(message)
                                }
                            }
                        }
                        items(savedSessions) { name ->
                            Card(Modifier.fillMaxWidth().clickable {
                                pendingExport = name
                                exportLauncher.launch(name)
                            }) {
                                Text("Exportar $name", Modifier.padding(16.dp))
                            }
                        }
                        selected?.let { sensor ->
                            item {
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text(sensor.name, style = MaterialTheme.typography.titleLarge)
                                        Text("Fabricante: ${sensor.vendor} • tipo: ${sensor.stringType}")
                                        Text("Resolução: ${sensor.resolution} • alcance: ${sensor.maximumRange}")
                                        Text("Consumo informado: ${sensor.power} mA")
                                        Text("Atraso mínimo: ${sensor.minDelay} µs • FIFO: ${sensor.fifoMaxEventCount}")
                                        Text("Wake-up: ${if (sensor.isWakeUpSensor) "sim" else "não"}")
                                        Text("Valores: ${if (values.isEmpty()) "aguardando amostra" else values.joinToString { format(it.toDouble()) }}")
                                        Text("Precisão: ${accuracy?.toString() ?: "indisponível"}")
                                        Text("Frequência efetiva: ${frequency?.let { "${format(it)} Hz" } ?: "aguardando amostras"}")
                                    }
                                }
                            }
                        }
                        items(sensors) { sensor ->
                            Card(Modifier.fillMaxWidth().clickable { select(sensor) }) {
                                Column(Modifier.padding(16.dp)) {
                                    Text(sensor.name, style = MaterialTheme.typography.titleMedium)
                                    Text(sensor.stringType)
                                    Text(sensor.vendor)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun format(value: Double) = String.format(Locale.US, "%.4f", value)

    private fun select(sensor: Sensor) {
        manager.unregisterListener(this)
        selected = sensor
        values = emptyList()
        accuracy = null
        frequency = null
        lastTimestamp = 0L
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            registerSensor(sensor)
        }
    }

    private fun registerSensor(sensor: Sensor) {
        if (sensor.reportingMode == Sensor.REPORTING_MODE_ONE_SHOT) {
            message = "Sensor de disparo único ainda não possui leitura nesta tela"
        } else {
            manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onStart() {
        super.onStart()
        selected?.let(::registerSensor)
        startLocation()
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
            locationManager.registerGnssStatusCallback(gnssCallback, mainExecutor)
            locationStatus = "Aguardando posição GPS"
        } catch (error: SecurityException) {
            locationStatus = "Acesso à localização negado"
        } catch (error: IllegalArgumentException) {
            locationStatus = "GPS indisponível neste dispositivo"
        }
    }

    override fun onStop() {
        manager.unregisterListener(this)
        locationManager.removeUpdates(this)
        locationManager.unregisterGnssStatusCallback(gnssCallback)
        sessions.stop()
        sessionName = null
        savedSessions = sessions.list()
        super.onStop()
    }

    override fun onDestroy() {
        sessions.stop()
        super.onDestroy()
    }

    override fun onLocationChanged(newLocation: Location) {
        location = newLocation
        locationStatus = "Posição atualizada"
        val payload = listOf(newLocation.latitude, newLocation.longitude,
            if (newLocation.hasAltitude()) newLocation.altitude else null,
            if (newLocation.hasSpeed()) newLocation.speed else null,
            newLocation.accuracy).joinToString(";") { it?.toString() ?: "" }
        sessions.append(newLocation.elapsedRealtimeNanos, "gps", newLocation.provider ?: "gps",
            payload, newLocation.accuracy.toString())
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor != selected) return
        val elapsed = event.timestamp - lastTimestamp
        if (lastTimestamp != 0L && elapsed > 0L) frequency = 1_000_000_000.0 / elapsed
        lastTimestamp = event.timestamp
        values = event.values.toList()
        accuracy = event.accuracy
        sessions.append(event.timestamp, "sensor", event.sensor.stringType,
            event.values.joinToString(";"), event.accuracy.toString())
    }

    override fun onAccuracyChanged(sensor: Sensor?, newAccuracy: Int) {
        if (sensor == selected) accuracy = newAccuracy
    }
}
