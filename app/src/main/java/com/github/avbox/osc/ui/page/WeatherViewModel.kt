package com.github.avbox.osc.ui.page

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.roundToInt

internal enum class Sky { SUN, CLOUD, FOG, RAIN, SNOW, STORM }
internal data class Conditions(val sky: Sky, val degrees: Int, val day: Boolean, val time: Long)
internal enum class WeatherIssue { PERMISSION, DISABLED, NO_FIX, NETWORK }
internal data class WeatherState(val data: Conditions? = null, val issue: WeatherIssue? = null, val busy: Boolean = false)

internal fun parseConditions(raw: String, now: Long): Conditions {
    val data = JSONObject(raw).getJSONObject("current")
    val temp = data.getDouble("temperature_2m")
    val time = data.getLong("time")
    val day = data.getInt("is_day")
    require(temp in -100.0..65.0 && time in (now - 7200)..(now + 900) && day in 0..1)
    val sky = when (data.getInt("weather_code")) {
        0, 1 -> Sky.SUN
        2, 3 -> Sky.CLOUD
        45, 48 -> Sky.FOG
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> Sky.RAIN
        71, 73, 75, 77, 85, 86 -> Sky.SNOW
        95, 96, 99 -> Sky.STORM
        else -> error("weather_code")
    }
    return Conditions(sky, temp.roundToInt(), day == 1, time)
}

internal fun weatherUrl(latitude: Double, longitude: Double): String {
    require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
    val lat = (latitude * 10).roundToInt() / 10.0
    val lon = (longitude * 10).roundToInt() / 10.0
    return "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
        "&current=temperature_2m,weather_code,is_day&timezone=auto&forecast_days=1&timeformat=unixtime"
}

internal fun Context.weatherAllowed() = ContextCompat.checkSelfPermission(this,
    Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

internal class WeatherViewModel(app: Application) : AndroidViewModel(app) {
    private val state = MutableStateFlow(WeatherState(issue = WeatherIssue.PERMISSION))
    val weather = state.asStateFlow()
    private val client by lazy { OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false).build() }
    private var lastSuccess = -1L

    @SuppressLint("MissingPermission")
    private suspend fun locate(manager: LocationManager): Location? {
        val providers = manager.getProviders(true).filter { it == "fused" || it == LocationManager.NETWORK_PROVIDER }
        val previous = (providers + LocationManager.PASSIVE_PROVIDER).mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.elapsedRealtimeNanos }
        if (previous != null && SystemClock.elapsedRealtimeNanos() - previous.elapsedRealtimeNanos in 0L..900_000_000_000L) return previous
        for (provider in providers) {
            val fix = withTimeoutOrNull(6500L) {
                suspendCancellableCoroutine<Location?> { pending ->
                    val cancel = android.os.CancellationSignal()
                    pending.invokeOnCancellation { cancel.cancel() }
                    LocationManagerCompat.getCurrentLocation(manager, provider, cancel,
                        ContextCompat.getMainExecutor(getApplication<Application>())) { pending.resume(it) }
                }
            }
            if (fix != null) return fix
        }
        return null
    }

    private fun unavailable(issue: WeatherIssue) {
        lastSuccess = -1
        state.value = WeatherState(issue = issue)
    }

    suspend fun refresh(force: Boolean) {
        val context = getApplication<Application>()
        if (!context.weatherAllowed()) return unavailable(WeatherIssue.PERMISSION)
        val manager = context.getSystemService(LocationManager::class.java)
            ?: return unavailable(WeatherIssue.NO_FIX)
        if (!LocationManagerCompat.isLocationEnabled(manager)) return unavailable(WeatherIssue.DISABLED)
        if (!force && lastSuccess >= 0 && SystemClock.elapsedRealtime() - lastSuccess < 900_000) return
        state.value = state.value.copy(busy = true)
        var issue = WeatherIssue.NO_FIX
        try {
            val location = withContext(Dispatchers.IO) { locate(manager) }
                ?: return unavailable(WeatherIssue.NO_FIX)
            if (!context.weatherAllowed()) return unavailable(WeatherIssue.PERMISSION)
            issue = WeatherIssue.NETWORK
            val reading = withContext(Dispatchers.IO) {
                val request = Request.Builder().url(weatherUrl(location.latitude, location.longitude)).build()
                val call = client.newCall(request)
                try {
                    runInterruptible {
                        call.execute().use {
                            check(it.isSuccessful)
                            parseConditions(it.peekBody(16384).string(), System.currentTimeMillis() / 1000)
                        }
                    }
                } finally { call.cancel() }
            }
            if (!context.weatherAllowed()) return unavailable(WeatherIssue.PERMISSION)
            lastSuccess = SystemClock.elapsedRealtime()
            state.value = WeatherState(reading)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            unavailable(if (context.weatherAllowed()) issue else WeatherIssue.PERMISSION)
        } finally {
            state.value = state.value.copy(busy = false)
        }
    }
}
