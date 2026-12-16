package com.lyriq.sense

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import kotlin.math.atan2
import kotlin.math.sqrt

/** Relative orientation reference. This does not calibrate the physical sensor or compass. */
class OrientationCalibration(context: Context) {
    private val prefs = context.getSharedPreferences("orientation_reference", Context.MODE_PRIVATE)

    fun angles(type: Int, values: FloatArray): DoubleArray? = when (type) {
        Sensor.TYPE_ACCELEROMETER -> {
            if (values.size < 3) null else {
                val x = values[0].toDouble()
                val y = values[1].toDouble()
                val z = values[2].toDouble()
                doubleArrayOf(Double.NaN, Math.toDegrees(atan2(-x, sqrt(y * y + z * z))),
                    Math.toDegrees(atan2(y, z)))
            }
        }
        Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR -> {
            val matrix = FloatArray(9)
            val angles = FloatArray(3)
            SensorManager.getRotationMatrixFromVector(matrix, values)
            SensorManager.getOrientation(matrix, angles)
            doubleArrayOf(Math.toDegrees(angles[0].toDouble()),
                Math.toDegrees(angles[1].toDouble()), Math.toDegrees(angles[2].toDouble()))
        }
        else -> null
    }

    fun calibrate(type: Int, angles: DoubleArray) {
        val edit = prefs.edit()
        angles.forEachIndexed { index, angle ->
            if (angle.isFinite()) edit.putLong("$type:$index", angle.toBits())
        }
        edit.apply()
    }

    fun clear(type: Int) {
        val edit = prefs.edit()
        (0..2).forEach { edit.remove("$type:$it") }
        edit.apply()
    }

    fun hasReference(type: Int): Boolean = prefs.contains("$type:1")

    fun relative(type: Int, angles: DoubleArray): DoubleArray =
        DoubleArray(3) { index ->
            val angle = angles[index]
            if (!angle.isFinite()) Double.NaN else {
                val key = "$type:$index"
                val zero = if (prefs.contains(key)) Double.fromBits(prefs.getLong(key, 0L)) else 0.0
                ((angle - zero + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
            }
        }
}
