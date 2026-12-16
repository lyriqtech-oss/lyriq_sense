package com.lyriq.sense

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.nfc.tech.Ndef
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.os.StatFs
import android.os.PowerManager
import android.os.Handler
import android.os.Looper
import android.telephony.TelephonyManager
import android.telephony.CellInfo
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt
import kotlin.math.cos
import kotlin.math.PI
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Public API discovery. No capture or network scan is started by discovery. */
class HardwareModules(private val activity: Activity, private val emit: (String, JSONObject) -> Unit) {
    private val cameraManager = activity.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val bluetooth = activity.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val wifi = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val battery = activity.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val nfc = NfcAdapter.getDefaultAdapter(activity)
    private var audioThread: Thread? = null
    @Volatile private var audioRunning = false
    val isAudioRunning: Boolean get() = audioRunning
    private var wavBuffer: ByteArrayOutputStream? = null
    private var wavUntilNs = 0L
    private var nfcReading = false
    val isNfcReading: Boolean get() = nfcReading
    private var bleScanning = false
    private var bleCount = 0
    private var bleStrongest = -127
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bleCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            bleCount++
            bleStrongest = maxOf(bleStrongest, result.rssi)
            emit("ble_scan", JSONObject().put("results", bleCount)
                .put("strongest_rssi_dbm", bleStrongest))
        }
        override fun onScanFailed(errorCode: Int) {
            emit("ble_scan", JSONObject().put("error_code", errorCode))
            bleScanning = false
        }
    }

    fun camera(): JSONObject {
        val cameras = JSONArray()
        try {
            for (id in cameraManager.cameraIdList) {
                val characteristics = cameraManager.getCameraCharacteristics(id)
                val item = JSONObject().put("id", id)
                    .put("facing", characteristics.get(CameraCharacteristics.LENS_FACING))
                    .put("orientation_degrees", characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION))
                characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.let {
                    item.put("focal_lengths_mm", JSONArray(it.toList()))
                }
                characteristics.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)?.let {
                    item.put("pixel_array", "${it.width}x${it.height}")
                }
                characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.let { ranges ->
                    item.put("ae_fps_ranges", JSONArray().apply { ranges.forEach { put("${it.lower}-${it.upper}") } })
                }
                characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.let { capabilities ->
                    item.put("raw_supported", capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW))
                    item.put("manual_sensor_supported", capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR))
                }
                cameras.put(item)
            }
        } catch (error: Exception) {
            return JSONObject().put("status", "indisponível: ${error.javaClass.simpleName}")
        }
        return JSONObject().put("status", "metadados; captura desativada").put("cameras", cameras)
    }

    fun connectivity(): JSONObject {
        val result = JSONObject()
        result.put("wifi_enabled", wifi.isWifiEnabled)
        val wifiInfo = JSONObject()
        if (activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            try {
                val info = wifi.connectionInfo
                wifiInfo.put("rssi_dbm", info.rssi)
                    .put("frequency_mhz", info.frequency)
                    .put("link_speed_mbps", info.linkSpeed)
            } catch (_: SecurityException) { wifiInfo.put("status", "permissão insuficiente") }
        } else {
            wifiInfo.put("status", "localização precisa necessária para detalhes da rede")
        }
        result.put("wifi", wifiInfo)
        result.put("bluetooth_supported", bluetooth.adapter != null)
        if (activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
            try { result.put("bluetooth_enabled", bluetooth.adapter?.isEnabled ?: false) }
            catch (_: SecurityException) { result.put("bluetooth_status", "permissão insuficiente") }
        } else {
            result.put("bluetooth_status", "permissão Bluetooth necessária")
        }
        val cellular = activity.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        if (activity.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            try {
                result.put("mobile_data_network_type", cellular.dataNetworkType)
                if (activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                    val registered = cellular.allCellInfo?.firstOrNull { it.isRegistered }
                    val signal = JSONObject()
                    when (registered) {
                        is CellInfoLte -> {
                            signal.put("radio", "LTE")
                            signal.put("rsrp_dbm", registered.cellSignalStrength.rsrp.takeIf { it != CellInfo.UNAVAILABLE } ?: JSONObject.NULL)
                            signal.put("rsrq_db", registered.cellSignalStrength.rsrq.takeIf { it != CellInfo.UNAVAILABLE } ?: JSONObject.NULL)
                            signal.put("sinr_db", registered.cellSignalStrength.rssnr.takeIf { it != CellInfo.UNAVAILABLE } ?: JSONObject.NULL)
                        }
                        is CellInfoNr -> {
                            signal.put("radio", "NR")
                            val nr = registered.cellSignalStrength as? android.telephony.CellSignalStrengthNr
                            signal.put("rsrp_dbm", nr?.ssRsrp?.takeIf { it != CellInfo.UNAVAILABLE } ?: JSONObject.NULL)
                            signal.put("rsrq_db", nr?.ssRsrq?.takeIf { it != CellInfo.UNAVAILABLE } ?: JSONObject.NULL)
                            signal.put("sinr_db", nr?.ssSinr?.takeIf { it != CellInfo.UNAVAILABLE } ?: JSONObject.NULL)
                        }
                        else -> signal.put("status", "sinal indisponível")
                    }
                    result.put("mobile_signal", signal)
                }
            }
            catch (_: SecurityException) { result.put("mobile_status", "permissão insuficiente") }
        } else result.put("mobile_status", "permissão de telefone necessária")
        result.put("uwb_supported", activity.packageManager.hasSystemFeature("android.hardware.uwb"))
        result.put("nfc_supported", nfc != null)
        result.put("nfc_enabled", nfc?.isEnabled ?: false)
        return result
    }

    fun device(): JSONObject {
        val memory = ActivityManager.MemoryInfo()
        (activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        val storage = StatFs(activity.filesDir.path)
        val thermal = (activity.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
        val batteryIntent = activity.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val voltageMv = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val currentUa = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val temperatureTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        return JSONObject()
        .put("memory_total_bytes", memory.totalMem)
        .put("memory_available_bytes", memory.availMem)
        .put("storage_available_bytes", storage.availableBytes)
        .put("thermal_status", thermal)
        .put("display_refresh_hz", activity.display?.refreshRate ?: JSONObject.NULL)
        .put("manufacturer", Build.MANUFACTURER)
        .put("model", Build.MODEL)
        .put("android_api", Build.VERSION.SDK_INT)
        .put("abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
        .put("battery_percent", battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            .takeIf { it >= 0 } ?: JSONObject.NULL)
        .put("battery_current_ua", currentUa.takeIf { it != Int.MIN_VALUE } ?: JSONObject.NULL)
        .put("battery_temperature_c", temperatureTenths.takeIf { it != Int.MIN_VALUE }?.div(10.0) ?: JSONObject.NULL)
        .put("battery_voltage_mv", voltageMv.takeIf { it > 0 } ?: JSONObject.NULL)
        .put("battery_power_mw", if (voltageMv > 0 && currentUa != Int.MIN_VALUE) voltageMv.toDouble() * currentUa / 1_000_000.0 else JSONObject.NULL)
        .put("battery_status", batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: JSONObject.NULL)
        .put("battery_plugged", batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: JSONObject.NULL)
    }

    fun startNfc(): String {
        val adapter = nfc ?: return "NFC indisponível"
        if (!adapter.isEnabled) return "Ative o NFC no dispositivo"
        if (nfcReading) return "Leitor NFC ativo"
        adapter.enableReaderMode(activity, { tag ->
            val payload = JSONObject()
                .put("technologies", JSONArray(tag.techList.toList()))
.put("technology_count", tag.techList.size)
            try {
                Ndef.get(tag)?.let { ndef ->
                    ndef.connect()
                    try {
                        val records = ndef.ndefMessage?.records.orEmpty()
                        payload.put("ndef_record_count", records.size)
                        payload.put("ndef_records", JSONArray().apply {
                            records.forEach { record ->
                                put(JSONObject().put("tnf", record.tnf.toInt())
                                    .put("type", String(record.type, Charsets.US_ASCII))
                                    .put("payload_bytes", record.payload.size))
                            }
                        })
                    } finally { ndef.close() }
                }
            } catch (error: Exception) {
                payload.put("ndef_status", error.javaClass.simpleName)
            }
            emit("nfc", payload)
        }, NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V, null)
        nfcReading = true
        return "Leitor NFC ativo: aproxime uma tag"
    }

    @Suppress("MissingPermission")
    fun startBleScan(): String {
        if (activity.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED ||
            activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return "Autorize Bluetooth Scan e localização precisa"
        }
        if (bleScanning) return "Busca BLE em andamento"
        val scanner = bluetooth.adapter?.bluetoothLeScanner ?: return "Scanner BLE indisponível"
        return try {
            bleCount = 0
            bleStrongest = -127
            scanner.startScan(bleCallback)
            bleScanning = true
            mainHandler.postDelayed({ stopBleScan() }, 10_000)
            "Busca BLE iniciada por 10 segundos"
        } catch (_: SecurityException) { "Busca BLE não autorizada" }
    }

    @Suppress("MissingPermission")
    fun stopBleScan() {
        if (bleScanning) {
            try { bluetooth.adapter?.bluetoothLeScanner?.stopScan(bleCallback) }
            catch (_: Exception) {}
        }
        bleScanning = false
    }

    @Suppress("MissingPermission")
    fun scanWifi(): String {
        if (activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return "Autorize localização precisa para buscar Wi-Fi"
        }
        return try {
            val started = wifi.startScan()
            mainHandler.postDelayed({
                try {
                    val results = wifi.scanResults
                    emit("wifi_scan", JSONObject().put("results", results.size)
                        .put("strongest_rssi_dbm", results.maxOfOrNull { it.level } ?: JSONObject.NULL))
                } catch (_: SecurityException) {}
            }, 3000)
            if (started) "Busca Wi-Fi iniciada" else "Busca limitada pelo Android; exibindo cache"
        } catch (_: SecurityException) { "Busca Wi-Fi não autorizada" }
    }

    fun stopNfc() {
        if (nfcReading) nfc?.disableReaderMode(activity)
        nfcReading = false
    }

    @Suppress("MissingPermission")
    fun startAudio(): String {
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return "Autorize o microfone"
        }
        if (audioRunning) return "Microfone ativo"
        val sampleRate = 16000
        val minimum = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) return "Formato de áudio indisponível"
        audioRunning = true
        audioThread = Thread {
            var record: AudioRecord? = null
            try {
                record = AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minimum * 2)
                if (record.state != AudioRecord.STATE_INITIALIZED) return@Thread
                record.startRecording()
                val samples = ShortArray(minimum / 2)
                while (audioRunning) {
                    val count = record.read(samples, 0, samples.size)
                    if (count > 0) {
                        synchronized(this@HardwareModules) {
                            wavBuffer?.let { buffer ->
                                for (i in 0 until count) {
                                    val sample = samples[i].toInt()
                                    buffer.write(sample and 0xff)
                                    buffer.write((sample ushr 8) and 0xff)
                                }
                                if (SystemClock.elapsedRealtimeNanos() >= wavUntilNs) finishWav()
                            }
                        }
                        var energy = 0.0
                        var peak = 0
                        for (i in 0 until count) {
                            val value = samples[i].toInt()
                            energy += value.toDouble() * value
                            peak = maxOf(peak, kotlin.math.abs(value))
                        }
                        val rms = sqrt(energy / count) / 32768.0
                        emit("audio", JSONObject().put("rms_relative", rms)
                            .put("peak_relative", peak / 32768.0)
                            .put("frequency_bands_hz", JSONArray(intArrayOf(125, 250, 500, 1000, 2000, 4000).toList()))
                            .put("frequency_bands_relative", audioBands(samples, count, sampleRate))
                            .put("sample_rate_hz", sampleRate)
                            .put("elapsed_ns", SystemClock.elapsedRealtimeNanos()))
                    }
                }
            } catch (error: Exception) {
                emit("audio_error", JSONObject().put("error", error.javaClass.simpleName))
            } finally {
                synchronized(this@HardwareModules) { finishWav() }
                try { record?.stop() } catch (_: Exception) {}
                record?.release()
                audioRunning = false
            }
        }.apply { name = "lyriq-audio"; start() }
        return "Microfone ativo • nível relativo, não dB SPL"
    }

    /** Hann-windowed Goertzel magnitudes, relative to full-scale PCM (not calibrated SPL). */
    private fun audioBands(samples: ShortArray, count: Int, sampleRate: Int): JSONArray {
        val result = JSONArray()
        if (count < 32) return result
        for (hz in intArrayOf(125, 250, 500, 1000, 2000, 4000)) {
            val omega = 2.0 * PI * hz / sampleRate
            val coefficient = 2.0 * cos(omega)
            var previous = 0.0
            var beforePrevious = 0.0
            for (i in 0 until count) {
                val window = 0.5 * (1.0 - cos(2.0 * PI * i / (count - 1)))
                val current = samples[i] * window + coefficient * previous - beforePrevious
                beforePrevious = previous
                previous = current
            }
            val power = previous * previous + beforePrevious * beforePrevious -
                coefficient * previous * beforePrevious
            result.put((2.0 * sqrt(power.coerceAtLeast(0.0)) / (count * 32768.0)).coerceIn(0.0, 1.0))
        }
        return result
    }

    @Synchronized
    fun startWavCapture(): String {
        if (!audioRunning) return "Inicie o microfone antes de gravar"
        if (wavBuffer != null) return "Gravação WAV em andamento"
        wavBuffer = ByteArrayOutputStream(320_000)
        wavUntilNs = SystemClock.elapsedRealtimeNanos() + 10_000_000_000L
        return "Gravando 10 segundos de áudio local"
    }

    private fun finishWav() {
        val pcm = wavBuffer?.toByteArray() ?: return
        wavBuffer = null
        if (pcm.isEmpty()) return
        try {
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(36 + pcm.size)
            header.put("WAVEfmt ".toByteArray(Charsets.US_ASCII)).putInt(16)
            header.putShort(1.toShort()).putShort(1.toShort())
            header.putInt(16000).putInt(32000).putShort(2.toShort()).putShort(16.toShort())
            header.put("data".toByteArray(Charsets.US_ASCII)).putInt(pcm.size)
            val folder = File(activity.filesDir, "audio").apply { mkdirs() }
            val file = File(folder, "sense-${System.currentTimeMillis()}.wav")
            file.outputStream().use { it.write(header.array()); it.write(pcm) }
            emit("audio_file", JSONObject().put("file_name", file.name).put("size_bytes", file.length()))
        } catch (error: Exception) {
            emit("audio_error", JSONObject().put("error", error.javaClass.simpleName))
        }
    }

    fun stopAudio() {
        audioRunning = false
        audioThread?.interrupt()
        audioThread = null
    }

    fun stop() {
        stopAudio()
        stopBleScan()
        stopNfc()
    }
}
