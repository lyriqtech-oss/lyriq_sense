package com.lyriq.sense

import android.app.Activity
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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

class MainActivity : ComponentActivity(), SensorEventListener {
    private lateinit var manager: SensorManager
    private var sensors by mutableStateOf<List<Sensor>>(emptyList())
    private var selected by mutableStateOf<Sensor?>(null)
    private var values by mutableStateOf<List<Float>>(emptyList())
    private var accuracy by mutableStateOf<Int?>(null)
    private var frequency by mutableStateOf<Double?>(null)
    private var lastTimestamp = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        manager = getSystemService(SENSOR_SERVICE) as SensorManager
        sensors = manager.getSensorList(Sensor.TYPE_ALL).sortedWith(compareBy({ it.name }, { it.type }))
        setContent {
            MaterialTheme {
                Scaffold { padding ->
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Text("Lyriq Sense", style = MaterialTheme.typography.headlineMedium)
                            Text("${sensors.size} sensores acessíveis • toque para medir")
                        }
                        selected?.let { sensor ->
                            item {
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text(sensor.name, style = MaterialTheme.typography.titleLarge)
                                        Text("Fabricante: ${sensor.vendor} • tipo: ${sensor.stringType}")
                                        Text("Resolução: ${sensor.resolution} • alcance: ${sensor.maximumRange}")
                                        Text("Consumo informado: ${sensor.power} mA")
                                        Text("Atraso mínimo: ${sensor.minDelay} µs • FIFO: ${sensor.fifoMaxEventCount}")
                                        Text("Wake-up: ${if (sensor.isWakeUpSensor) "sim" else "não"}")
                                        Text("Valores: ${if (values.isEmpty()) "aguardando amostra" else values.joinToString { String.format(Locale.US, "%.4f", it) }}")
                                        Text("Precisão: ${accuracy?.toString() ?: "indisponível"}")
                                        Text("Frequência efetiva: ${frequency?.let { String.format(Locale.US, "%.1f Hz", it) } ?: "aguardando amostras"}")
                                    }
                                }
                            }
                        }
                        items(sensors, key = { "${it.type}:${it.name}:${it.vendor}" }) { sensor ->
                            Card(Modifier.fillMaxWidth().clickable { select(sensor) }) {
                                Row(Modifier.padding(16.dp)) {
                                    Column {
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
    }

    private fun select(sensor: Sensor) {
        manager.unregisterListener(this)
        selected = sensor
        values = emptyList()
        accuracy = null
        frequency = null
        lastTimestamp = 0L
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onStart() {
        super.onStart()
        selected?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    override fun onStop() {
        manager.unregisterListener(this)
        super.onStop()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor != selected) return
        val elapsed = event.timestamp - lastTimestamp
        if (lastTimestamp != 0L && elapsed > 0L) frequency = 1_000_000_000.0 / elapsed
        lastTimestamp = event.timestamp
        values = event.values.toList()
        accuracy = event.accuracy
    }

    override fun onAccuracyChanged(sensor: Sensor?, newAccuracy: Int) {
        if (sensor == selected) accuracy = newAccuracy
    }
}
