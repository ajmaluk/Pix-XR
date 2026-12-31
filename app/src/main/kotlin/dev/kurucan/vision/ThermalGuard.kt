package dev.kurucan.vision

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager

/** As the phone heats up, first reduces load, then closes VR on its own at dangerous levels. */
class ThermalGuard(private val context: Context, private val onChange: (Level) -> Unit) {
    enum class Level { COOL, WARM, HOT, CRITICAL }

    private val power = context.getSystemService(PowerManager::class.java)
    @Volatile private var status = -1

    @Volatile var batteryTemp = 0f; private set
    @Volatile var batteryPercent = -1; private set
    @Volatile var thermalHeadroom: Float? = null; private set
    var level = Level.COOL; private set
    val thermalStatus: Int get() = status

    private val listener = PowerManager.OnThermalStatusChangedListener { status = it; evaluate() }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent) = readBattery(i)
    }

    fun start() {
        status = runCatching { power.currentThermalStatus }.getOrDefault(-1)
        refreshHeadroom()
        runCatching { power.addThermalStatusListener(context.mainExecutor, listener) }
            .onFailure { android.util.Log.w("Pix", "thermal listener unavailable", it) }
        runCatching {
            context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
                ?.let(::readBattery)
        }.onFailure { android.util.Log.w("Pix", "battery receiver unavailable", it) }
    }

    fun stop() {
        runCatching { power.removeThermalStatusListener(listener) }
        runCatching { context.unregisterReceiver(receiver) }
    }

    /** Optional API 30+ thermal headroom query; call infrequently (e.g. <= 1 Hz). */
    fun refreshHeadroom() {
        thermalHeadroom = runCatching {
            power.getThermalHeadroom(10).takeIf { it.isFinite() && it >= 0f }
        }.getOrNull()
    }

    private fun readBattery(i: Intent) {
        batteryTemp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
        batteryPercent = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        evaluate()
    }

    private fun evaluate() {
        val next = classify(status, batteryTemp, level)
        if (next != level) {
            level = next
            onChange(next)
        }
    }

    companion object {
        /** [current] is for hysteresis: a level doesn't drop until 1.5 degrees below its threshold. */
        fun classify(status: Int, temp: Float, current: Level): Level {
            fun over(limit: Float, l: Level) = temp >= if (current >= l) limit - 1.5f else limit
            return when {
                status >= PowerManager.THERMAL_STATUS_CRITICAL || over(47f, Level.CRITICAL) -> Level.CRITICAL
                status >= PowerManager.THERMAL_STATUS_SEVERE || over(43f, Level.HOT) -> Level.HOT
                status >= PowerManager.THERMAL_STATUS_MODERATE || over(39f, Level.WARM) -> Level.WARM
                else -> Level.COOL
            }
        }
    }
}
