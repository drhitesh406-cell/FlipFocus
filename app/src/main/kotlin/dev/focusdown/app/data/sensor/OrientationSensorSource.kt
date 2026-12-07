package dev.focusdown.app.data.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import dev.focusdown.app.domain.model.OrientationState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlin.math.sqrt

/**
 * Gyroscope-driven lift detection (no proximity sensor).
 *
 * - **Lift** = significant rotation only: angular speed above [LIFT_SPEED_RAD_S], or enough
 *   accumulated rotation ([LIFT_ANGLE_RAD], about 25 degrees) before the phone goes still.
 *   Small bed/mattress wobble never reaches either.
 * - **Face down** = the phone is still (gyro quiet for [QUIET_NANOS]) while the accelerometer
 *   says the screen points down. A gyroscope measures rotation, not which way is down, so the
 *   accelerometer is used for that one fact only and never to detect a lift.
 */
class OrientationSensorSource(
    context: Context,
) {
    private val sensorManager = context.applicationContext
        .getSystemService(Context.SENSOR_SERVICE) as SensorManager

    fun observe(): Flow<OrientationState> = callbackFlow {
        val gyro = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (gyro == null || accel == null) {
            close(IllegalStateException("Device needs a gyroscope and an accelerometer"))
            return@callbackFlow
        }

        // Both listeners run on the main thread.
        var screenDown = false
        var lastState = OrientationState.FACE_UP
        var lastGyroNanos = 0L
        var quietSinceNanos = 0L
        // Net rotation as a vector: back-and-forth wobble cancels out, a real tilt adds up.
        var ax = 0f
        var ay = 0f
        var az = 0f

        fun emit(state: OrientationState) {
            if (state != lastState) {
                lastState = state
                trySend(state)
            }
        }

        val gyroListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val now = event.timestamp
                val dt = if (lastGyroNanos == 0L) 0f else (now - lastGyroNanos) / 1e9f
                lastGyroNanos = now
                val (x, y, z) = event.values
                val speed = sqrt(x * x + y * y + z * z) // rad/s

                if (speed < QUIET_SPEED_RAD_S) {
                    if (quietSinceNanos == 0L) quietSinceNanos = now
                } else {
                    quietSinceNanos = 0L
                }
                val quietLongEnough = quietSinceNanos != 0L && now - quietSinceNanos >= QUIET_NANOS

                if (lastState == OrientationState.FACE_DOWN) {
                    ax += x * dt
                    ay += y * dt
                    az += z * dt
                    val angle = sqrt(ax * ax + ay * ay + az * az)
                    if (speed > LIFT_SPEED_RAD_S || angle > LIFT_ANGLE_RAD) {
                        ax = 0f; ay = 0f; az = 0f
                        emit(OrientationState.FACE_UP)
                    } else if (quietLongEnough) {
                        ax = 0f; ay = 0f; az = 0f // settled again: tiny drifts never add up
                    }
                } else if (screenDown && quietLongEnough) {
                    ax = 0f; ay = 0f; az = 0f
                    emit(OrientationState.FACE_DOWN)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        val accelListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                // Used only to know the screen points down; never to decide a lift.
                screenDown = event.values[2] < SCREEN_DOWN_Z
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        sensorManager.registerListener(gyroListener, gyro, SensorManager.SENSOR_DELAY_GAME)
        sensorManager.registerListener(accelListener, accel, SensorManager.SENSOR_DELAY_UI)
        trySend(lastState)

        awaitClose {
            sensorManager.unregisterListener(gyroListener)
            sensorManager.unregisterListener(accelListener)
        }
    }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    private companion object {
        const val LIFT_SPEED_RAD_S = 0.9f   // a deliberate pick-up speed
        const val LIFT_ANGLE_RAD = 0.44f    // ~25 degrees of net rotation (slow lift)
        const val QUIET_SPEED_RAD_S = 0.05f // below this (~3 deg/s) the phone counts as still; a slow lift is faster
        const val QUIET_NANOS = 500_000_000L
        const val SCREEN_DOWN_Z = -8.0f     // m/s^2; resting face down reads about -9.8
    }
}
