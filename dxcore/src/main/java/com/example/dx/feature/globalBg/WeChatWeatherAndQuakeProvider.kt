package com.example.dx.feature.globalBg

import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import com.example.dx.infra.DxLog
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.lang.reflect.Modifier
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal object WeChatWeatherAndQuakeProvider {
    private const val TAG = "WeChatRealData"
    private const val WEATHER_CACHE_FILE = "dx_location_weather_cache.json"
    private const val WEATHER_AUTO_REFRESH_MS = 60L * 60L * 1000L
    internal const val WEATHER_ALERT_COOLDOWN_MS = 3L * 60L * 60L * 1000L

    @Volatile private var cachedWeather: WeChatRealDataProvider.WeatherSnapshot = WeChatRealDataProvider.WeatherSnapshot(
        tempC = 0,
        condition = "定位中",
        advisory = "正在获取当前位置天气...",
        locationLabel = "定位中",
        kind = WeChatRealDataProvider.WeatherKind.PARTLY_CLOUDY,
        loaded = false
    )
    @Volatile private var lastWeatherFetchMs: Long = 0L
    @Volatile private var weatherFetching: Boolean = false
    @Volatile private var diskCacheHydrated: Boolean = false
    @Volatile private var persistedLat: Double = Double.NaN
    @Volatile private var persistedLon: Double = Double.NaN
    @Volatile private var persistedLocLabel: String = ""
    private val alertSeqCounter = AtomicLong(1L)
    @Volatile private var preTestWeatherBackup: WeChatRealDataProvider.WeatherSnapshot? = null

    fun getCachedWeather(ctx: Context? = null): WeChatRealDataProvider.WeatherSnapshot {
        if (ctx != null && !diskCacheHydrated) {
            hydrateWeatherCacheFromDisk(ctx.applicationContext)
        }
        return cachedWeather
    }

    internal fun shouldTriggerWeatherBannerAlert(
        alert: WeChatRealDataProvider.WeatherAlert?,
        lastShownMs: Long,
        lastAlertKey: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (alert == null) return false
        if (alert.isTest || alert.isExtreme || alert.severity >= 3) return true
        if (lastShownMs <= 0L) return true
        val elapsed = nowMs - lastShownMs
        if (elapsed >= WEATHER_ALERT_COOLDOWN_MS) return true

        val key = "${alert.severity}:${alert.title}"
        val prevSev = lastAlertKey.substringBefore(':').toIntOrNull() ?: 0
        if (alert.severity > prevSev && key != lastAlertKey) return true
        return false
    }

    fun refreshWeatherAsync(
        ctx: Context,
        force: Boolean = false,
        onUpdated: (WeChatRealDataProvider.WeatherSnapshot) -> Unit
    ) {
        val appCtx = ctx.applicationContext
        if (!diskCacheHydrated) {
            hydrateWeatherCacheFromDisk(appCtx)
        }
        val now = System.currentTimeMillis()
        if (!force && cachedWeather.loaded && now - lastWeatherFetchMs < WEATHER_AUTO_REFRESH_MS) {
            WeChatRealDataProvider.mainHandler.post { onUpdated(cachedWeather) }
            return
        }
        if (weatherFetching) {
            if (cachedWeather.loaded) {
                WeChatRealDataProvider.mainHandler.post { onUpdated(cachedWeather) }
            }
            return
        }
        weatherFetching = true

        WeChatRealDataProvider.ioPool.execute {
            try {
                val coords = readAccurateLocationCoords(appCtx)
                if (coords == null) {
                    DxLog.w(TAG, "All 5 location layers returned null; keeping fallback state")
                    if (!cachedWeather.loaded) {
                        val fallback = WeChatRealDataProvider.WeatherSnapshot(
                            0, "未定位", "请允许微信获取定位以同步天气", "未获取定位",
                            WeChatRealDataProvider.WeatherKind.PARTLY_CLOUDY, loaded = false
                        )
                        cachedWeather = fallback
                        WeChatRealDataProvider.mainHandler.post { onUpdated(fallback) }
                    } else {
                        WeChatRealDataProvider.mainHandler.post { onUpdated(cachedWeather) }
                    }
                    return@execute
                }
                val (lat, lon, source) = coords
                val locLabel = reverseGeocodeCityDistrict(appCtx, lat, lon).ifBlank {
                    persistedLocLabel.ifBlank { String.format(Locale.US, "%.2f°N %.2f°E", lat, lon) }
                }
                val urlStr = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
                        "&current=temperature_2m,weather_code,wind_speed_10m,wind_gusts_10m,precipitation" +
                        "&hourly=temperature_2m,precipitation_probability,weather_code,wind_gusts_10m" +
                        "&daily=temperature_2m_max,temperature_2m_min&forecast_days=2&timezone=auto",
                    lat, lon
                )
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6500
                    readTimeout = 6500
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "WeChat-DX-DLUI/1.0")
                }
                try {
                    if (conn.responseCode == 200) {
                        val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                        val rootJson = JSONObject(body)
                        val current = rootJson.optJSONObject("current")
                        if (current != null) {
                            val temp = kotlin.math.round(current.optDouble("temperature_2m", 0.0)).toInt()
                            val code = current.optInt("weather_code", 0)
                            val windKmh = kotlin.math.round(current.optDouble("wind_speed_10m", 0.0)).toInt().coerceAtLeast(0)
                            val gustKmh = kotlin.math.round(current.optDouble("wind_gusts_10m", 0.0)).toInt().coerceAtLeast(windKmh)
                            val curPrecipMm = current.optDouble("precipitation", 0.0)
                            val (cond, kind, tip) = mapWmoWeather(code, temp)

                            val parsedSeries = parseOpenMeteoForecast(rootJson, temp, code, windKmh, gustKmh, curPrecipMm)
                            val seismicAlert = checkRecentSeismicTsunamiHazard(lat, lon)
                            val prevAlert = cachedWeather.alert
                            val nextAlert = seismicAlert ?: parsedSeries.alert
                            val seq = if (nextAlert != null &&
                                (prevAlert == null || prevAlert.title != nextAlert.title || prevAlert.detail != nextAlert.detail)
                            ) {
                                alertSeqCounter.incrementAndGet()
                            } else {
                                cachedWeather.alertSeq
                            }

                            val snap = WeChatRealDataProvider.WeatherSnapshot(
                                tempC = temp,
                                condition = cond,
                                advisory = tip,
                                locationLabel = locLabel,
                                kind = kind,
                                loaded = true,
                                hourlyTemps = parsedSeries.hourlyTemps,
                                todayMinC = parsedSeries.todayMinC,
                                todayMaxC = parsedSeries.todayMaxC,
                                windKmh = windKmh,
                                precipProbPct = parsedSeries.maxPrecipProbPct,
                                alert = nextAlert,
                                alertSeq = seq
                            )
                            cachedWeather = snap
                            lastWeatherFetchMs = System.currentTimeMillis()

                            val isHardwareOrWeChat = !source.startsWith("IP:")
                            if (isHardwareOrWeChat || !isValidCoord(persistedLat, persistedLon)) {
                                persistedLat = lat
                                persistedLon = lon
                                persistedLocLabel = locLabel
                            }
                            saveWeatherCacheToDisk(appCtx, lat, lon, snap)
                            val safeLogLoc = if (locLabel.contains("°")) "region-resolved" else locLabel
                            DxLog.i(
                                TAG,
                                String.format(
                                    Locale.US,
                                    "Live weather synced (%s, %s): %d°C %s (code=%d, pts=%d, alert=%s)",
                                    source, safeLogLoc, temp, cond, code,
                                    snap.hourlyTemps.size, snap.alert?.title ?: "none"
                                )
                            )
                            WeChatRealDataProvider.mainHandler.post { onUpdated(snap) }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (t: Throwable) {
                DxLog.w(TAG, "refreshWeatherAsync failed: ${t.message}")
                if (cachedWeather.loaded) {
                    WeChatRealDataProvider.mainHandler.post { onUpdated(cachedWeather) }
                }
            } finally {
                weatherFetching = false
            }
        }
    }

    private fun hydrateWeatherCacheFromDisk(ctx: Context) {
        diskCacheHydrated = true
        try {
            val f = File(ctx.filesDir, WEATHER_CACHE_FILE)
            if (!f.isFile) return
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val lat = obj.optDouble("lat", Double.NaN)
            val lon = obj.optDouble("lon", Double.NaN)
            val locLabel = obj.optString("locLabel", "")
            if (isValidCoord(lat, lon)) {
                persistedLat = lat
                persistedLon = lon
                persistedLocLabel = locLabel
            }
            val updatedAt = obj.optLong("updatedAtMs", 0L)
            val temp = obj.optInt("tempC", Int.MIN_VALUE)
            val cond = obj.optString("condition", "")
            val tip = obj.optString("advisory", "")
            val kindName = obj.optString("kind", WeChatRealDataProvider.WeatherKind.PARTLY_CLOUDY.name)
            val kind = try {
                WeChatRealDataProvider.WeatherKind.valueOf(kindName)
            } catch (_: Throwable) {
                WeChatRealDataProvider.WeatherKind.PARTLY_CLOUDY
            }
            if (temp != Int.MIN_VALUE && cond.isNotBlank() && locLabel.isNotBlank()) {
                val ageMs = System.currentTimeMillis() - updatedAt
                if (ageMs in 0..(12 * 60 * 60 * 1000L)) {
                    val pts = ArrayList<WeChatRealDataProvider.HourlyTempPoint>()
                    obj.optJSONArray("hourlyTemps")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val itObj = arr.optJSONObject(i) ?: continue
                            val hl = itObj.optString("h", "")
                            if (hl.isNotEmpty()) {
                                pts.add(WeChatRealDataProvider.HourlyTempPoint(hl, itObj.optInt("t", temp)))
                            }
                        }
                    }
                    val alertObj = obj.optJSONObject("alert")
                    val cachedAlert = if (alertObj != null && alertObj.optString("title").isNotBlank()) {
                        val sev = alertObj.optInt("severity", 1)
                        WeChatRealDataProvider.WeatherAlert(
                            title = alertObj.optString("title"),
                            detail = alertObj.optString("detail"),
                            severity = sev,
                            isTest = false,
                            isExtreme = alertObj.optBoolean("isExtreme", sev >= 3)
                        )
                    } else {
                        null
                    }
                    cachedWeather = WeChatRealDataProvider.WeatherSnapshot(
                        tempC = temp,
                        condition = cond,
                        advisory = tip,
                        locationLabel = locLabel,
                        kind = kind,
                        loaded = true,
                        hourlyTemps = pts,
                        todayMinC = obj.optInt("todayMinC", temp),
                        todayMaxC = obj.optInt("todayMaxC", temp),
                        windKmh = obj.optInt("windKmh", 0),
                        precipProbPct = obj.optInt("precipProbPct", 0),
                        alert = cachedAlert,
                        alertSeq = if (cachedAlert != null) alertSeqCounter.incrementAndGet() else 0L
                    )

                    if (ageMs < WEATHER_AUTO_REFRESH_MS && pts.size >= 6) {
                        lastWeatherFetchMs = updatedAt
                    }
                    DxLog.i(TAG, "Hydrated cached weather from disk: ${temp}°C $cond ($locLabel, pts=${pts.size})")
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun saveWeatherCacheToDisk(
        ctx: Context,
        lat: Double,
        lon: Double,
        snap: WeChatRealDataProvider.WeatherSnapshot
    ) {
        try {
            val ptsArr = org.json.JSONArray()
            for (pt in snap.hourlyTemps) {
                ptsArr.put(JSONObject().put("h", pt.hourLabel).put("t", pt.tempC))
            }
            val obj = JSONObject()
                .put("lat", lat)
                .put("lon", lon)
                .put("locLabel", snap.locationLabel)
                .put("tempC", snap.tempC)
                .put("condition", snap.condition)
                .put("advisory", snap.advisory)
                .put("kind", snap.kind.name)
                .put("todayMinC", snap.todayMinC)
                .put("todayMaxC", snap.todayMaxC)
                .put("windKmh", snap.windKmh)
                .put("precipProbPct", snap.precipProbPct)
                .put("hourlyTemps", ptsArr)
                .put("updatedAtMs", System.currentTimeMillis())
            val a = snap.alert
            if (a != null && !a.isTest) {
                obj.put(
                    "alert",
                    JSONObject()
                        .put("title", a.title)
                        .put("detail", a.detail)
                        .put("severity", a.severity)
                        .put("isExtreme", a.isExtreme)
                )
            }
            File(ctx.filesDir, WEATHER_CACHE_FILE).writeText(obj.toString(), Charsets.UTF_8)
        } catch (_: Throwable) {
        }
    }

    private data class ParsedForecastExtras(
        val hourlyTemps: List<WeChatRealDataProvider.HourlyTempPoint>,
        val todayMinC: Int,
        val todayMaxC: Int,
        val maxPrecipProbPct: Int,
        val alert: WeChatRealDataProvider.WeatherAlert?
    )

    private fun parseOpenMeteoForecast(
        rootJson: JSONObject,
        curTempC: Int,
        curCode: Int,
        curWindKmh: Int,
        curGustKmh: Int,
        curPrecipMm: Double
    ): ParsedForecastExtras {
        val daily = rootJson.optJSONObject("daily")
        val dailyMinArr = daily?.optJSONArray("temperature_2m_min")
        val dailyMaxArr = daily?.optJSONArray("temperature_2m_max")
        var minC = if (dailyMinArr != null && dailyMinArr.length() > 0) {
            kotlin.math.round(dailyMinArr.optDouble(0, curTempC.toDouble())).toInt()
        } else curTempC
        var maxC = if (dailyMaxArr != null && dailyMaxArr.length() > 0) {
            kotlin.math.round(dailyMaxArr.optDouble(0, curTempC.toDouble())).toInt()
        } else curTempC

        val hourly = rootJson.optJSONObject("hourly")
        val times = hourly?.optJSONArray("time")
        val temps = hourly?.optJSONArray("temperature_2m")
        val probs = hourly?.optJSONArray("precipitation_probability")
        val codes = hourly?.optJSONArray("weather_code")
        val gusts = hourly?.optJSONArray("wind_gusts_10m")

        val points = ArrayList<WeChatRealDataProvider.HourlyTempPoint>(8)
        val curHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        var maxProb12h = 0
        var maxGust12h = curGustKmh
        val next12hCodes = ArrayList<Int>(12)
        val next12hTemps = ArrayList<Int>(12)

        if (times != null && temps != null && times.length() >= 8) {

            val startIdx = curHour.coerceIn(0, (times.length() - 1).coerceAtLeast(0))
            for (offset in 0 until 12) {
                val idx = startIdx + offset
                if (idx >= temps.length()) break
                val tVal = kotlin.math.round(temps.optDouble(idx, curTempC.toDouble())).toInt()
                next12hTemps.add(tVal)
                if (probs != null && idx < probs.length()) {
                    maxProb12h = maxOf(maxProb12h, probs.optInt(idx, 0))
                }
                if (gusts != null && idx < gusts.length()) {
                    maxGust12h = maxOf(maxGust12h, kotlin.math.round(gusts.optDouble(idx, 0.0)).toInt())
                }
                if (codes != null && idx < codes.length()) {
                    next12hCodes.add(codes.optInt(idx, curCode))
                }
            }

            for (step in 0 until 6) {
                val idx = (startIdx + step * 4).coerceAtMost(temps.length() - 1)
                val tVal = if (step == 0) curTempC else kotlin.math.round(temps.optDouble(idx, curTempC.toDouble())).toInt()
                val rawTime = times.optString(idx, "")
                val label = if (step == 0) {
                    "现在"
                } else {
                    val tPart = rawTime.substringAfter("T", "")
                    if (tPart.length >= 2) "${tPart.substring(0, 2)}时" else "+${step * 4}h"
                }
                points.add(WeChatRealDataProvider.HourlyTempPoint(label, tVal))
                if (tVal < minC) minC = tVal
                if (tVal > maxC) maxC = tVal
            }
        }

        val alert = detectAbnormalWeatherAlert(
            curTempC = curTempC,
            todayMinC = minC,
            todayMaxC = maxC,
            curCode = curCode,
            curWindKmh = curWindKmh,
            maxGust12hKmh = maxGust12h,
            curPrecipMm = curPrecipMm,
            maxPrecipProb12h = maxProb12h,
            next12hCodes = next12hCodes,
            next12hTemps = next12hTemps
        )
        return ParsedForecastExtras(points, minC, maxC, maxProb12h, alert)
    }

    internal fun detectAbnormalWeatherAlert(
        curTempC: Int,
        todayMinC: Int,
        todayMaxC: Int,
        curCode: Int,
        curWindKmh: Int,
        maxGust12hKmh: Int,
        curPrecipMm: Double,
        maxPrecipProb12h: Int,
        next12hCodes: List<Int> = emptyList(),
        next12hTemps: List<Int> = emptyList()
    ): WeChatRealDataProvider.WeatherAlert? {
        val allCodes = listOf(curCode) + next12hCodes
        val tempDrop12h = if (next12hTemps.isNotEmpty()) curTempC - (next12hTemps.minOrNull() ?: curTempC) else 0
        return when {
            maxGust12hKmh >= 90 || curWindKmh >= 62 -> WeChatRealDataProvider.WeatherAlert(
                title = "台风/狂风红色预警",
                detail = "预计出现极端狂风（阵风达${maxGust12hKmh}km/h），请立即停留在安全室内并远离窗户",
                severity = 3,
                isExtreme = true
            )
            curPrecipMm >= 30.0 -> WeChatRealDataProvider.WeatherAlert(
                title = "特大暴雨红色预警",
                detail = "小时强降水超过30mm，请警惕内涝滑坡并立即转移至安全高处",
                severity = 3,
                isExtreme = true
            )
            allCodes.any { it == 96 || it == 99 } -> WeChatRealDataProvider.WeatherAlert(
                title = "强雷暴冰雹预警",
                detail = "预计未来12小时有强对流雷暴伴冰雹，请减少外出并注意防雷避险",
                severity = 2
            )
            allCodes.any { it == 95 } -> WeChatRealDataProvider.WeatherAlert(
                title = "雷电强对流预警",
                detail = "当前或未来12小时有雷阵雨天气，出行请远离空旷高处",
                severity = 2
            )
            allCodes.any { it == 66 || it == 67 } -> WeChatRealDataProvider.WeatherAlert(
                title = "冻雨结冰预警",
                detail = "出现冻雨天气，道路湿滑易结冰，驾车与步行务必减速慢行",
                severity = 2
            )
            allCodes.any { it == 65 || it == 82 } || curPrecipMm >= 6.0 -> WeChatRealDataProvider.WeatherAlert(
                title = "强降雨预警",
                detail = "短时降水量较大（降水概率${maxPrecipProb12h}%），低洼路段注意积水防滑",
                severity = 2
            )
            allCodes.any { it == 75 || it == 86 } -> WeChatRealDataProvider.WeatherAlert(
                title = "强降雪预警",
                detail = "强降雪导致道路积雪湿滑，请注意防寒保暖与出行安全",
                severity = 2
            )
            maxGust12hKmh >= 55 || curWindKmh >= 42 -> WeChatRealDataProvider.WeatherAlert(
                title = "大风蓝色预警",
                detail = "阵风可达${maxGust12hKmh}km/h，请关好门窗并远离高空广告牌",
                severity = 2
            )
            curTempC >= 37 || todayMaxC >= 37 -> WeChatRealDataProvider.WeatherAlert(
                title = "高温橙色预警",
                detail = "最高气温达${maxOf(curTempC, todayMaxC)}°C，午后尽量减少户外活动并及时补水",
                severity = 2
            )
            curTempC <= -10 || todayMinC <= -12 -> WeChatRealDataProvider.WeatherAlert(
                title = "寒潮严寒预警",
                detail = "最低气温降至${minOf(curTempC, todayMinC)}°C，户外注意防冻保暖",
                severity = 2
            )
            tempDrop12h >= 10 -> WeChatRealDataProvider.WeatherAlert(
                title = "剧烈降温提醒",
                detail = "未来12小时降温幅度达${tempDrop12h}°C，请及时增添衣物防着凉",
                severity = 1
            )
            curTempC >= 35 || todayMaxC >= 35 -> WeChatRealDataProvider.WeatherAlert(
                title = "高温黄色提醒",
                detail = "今日最高${maxOf(curTempC, todayMaxC)}°C，户外注意防晒防暑",
                severity = 1
            )
            allCodes.any { it == 45 || it == 48 } -> WeChatRealDataProvider.WeatherAlert(
                title = "大雾低能见度提醒",
                detail = "局部有浓雾或冻雾，能见度较低，出行请开启雾灯谨慎驾驶",
                severity = 1
            )
            maxGust12hKmh >= 42 -> WeChatRealDataProvider.WeatherAlert(
                title = "大风提醒",
                detail = "未来12小时阵风约${maxGust12hKmh}km/h，外出注意防风",
                severity = 1
            )
            else -> null
        }
    }

    private fun checkRecentSeismicTsunamiHazard(lat: Double, lon: Double): WeChatRealDataProvider.WeatherAlert? {
        return try {
            val cal = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
            cal.add(Calendar.HOUR_OF_DAY, -3)
            val startIso = String.format(
                Locale.US,
                "%04d-%02d-%02dT%02d:%02d:%02d",
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH),
                cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), cal.get(Calendar.SECOND)
            )
            val urlStr = String.format(
                Locale.US,
                "https://earthquake.usgs.gov/fdsnws/event/1/query?format=geojson&starttime=%s&latitude=%.3f&longitude=%.3f&maxradiuskm=300&minmagnitude=5.0&limit=1",
                startIso, lat, lon
            )
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 2500
                readTimeout = 2500
                requestMethod = "GET"
                setRequestProperty("User-Agent", "WeChat-DX-DLUI/1.0")
            }
            try {
                if (conn.responseCode != 200) return null
                val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val feats = JSONObject(body).optJSONArray("features") ?: return null
                if (feats.length() == 0) return null
                val props = feats.optJSONObject(0)?.optJSONObject("properties") ?: return null
                val mag = props.optDouble("mag", 0.0)
                val place = props.optString("place", "周边区域")
                val tsunami = props.optInt("tsunami", 0) == 1
                if (tsunami) {
                    WeChatRealDataProvider.WeatherAlert(
                        title = "海啸地震红色预警",
                        detail = String.format(Locale.US, "附近海域监测到 M%.1f 地震并伴海啸风险（%s），请立即撤离至高地", mag, place),
                        severity = 3,
                        isExtreme = true
                    )
                } else if (mag >= 5.0) {
                    WeChatRealDataProvider.WeatherAlert(
                        title = "地震紧急预警",
                        detail = String.format(Locale.US, "周边300km内发生 M%.1f 地震（%s），请注意余震与应急避险", mag, place),
                        severity = 3,
                        isExtreme = true
                    )
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun triggerTestWeatherAlert(ctx: Context? = null): WeChatRealDataProvider.WeatherSnapshot {
        val current = getCachedWeather(ctx)
        val realBase = preTestWeatherBackup ?: current.takeUnless { it.alert?.isTest == true } ?: current.copy(alert = null)
        preTestWeatherBackup = realBase
        val seq = alertSeqCounter.incrementAndGet()
        val loc = realBase.locationLabel.takeIf { it.isNotBlank() && it != "定位中" } ?: "当前区域"
        val testAlert = WeChatRealDataProvider.WeatherAlert(
            title = "强对流大风预警(测试)",
            detail = "${loc}未来2小时阵风7级伴短时强降雨，外出注意避风防滑",
            severity = 2,
            isTest = true
        )
        val snap = realBase.copy(alert = testAlert, alertSeq = seq)
        cachedWeather = snap
        DxLog.i(TAG, "Triggered test weather alert seq=$seq: ${testAlert.title}")
        return snap
    }

    fun clearTestWeatherAlert(): WeChatRealDataProvider.WeatherSnapshot {
        val backup = preTestWeatherBackup
        preTestWeatherBackup = null
        if (backup != null) {
            cachedWeather = backup
            return backup
        }
        val cur = cachedWeather
        if (cur.alert?.isTest == true) {
            val cleaned = cur.copy(alert = null)
            cachedWeather = cleaned
            return cleaned
        }
        return cur
    }

    private fun readAccurateLocationCoords(ctx: Context): Triple<Double, Double, String>? {
        val lm = try { ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager } catch (_: Throwable) { null }

        if (lm != null) {
            try {
                val providers = ArrayList<String>()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    providers.add(LocationManager.FUSED_PROVIDER)
                }
                providers.add(LocationManager.GPS_PROVIDER)
                providers.add(LocationManager.NETWORK_PROVIDER)
                providers.add(LocationManager.PASSIVE_PROVIDER)

                var bestLoc: Location? = null
                var bestProv = "LocationManager"
                for (p in providers) {
                    val loc = try {
                        @Suppress("MissingPermission")
                        lm.getLastKnownLocation(p)
                    } catch (_: Throwable) {
                        null
                    }
                    if (loc != null && isValidCoord(loc.latitude, loc.longitude)) {
                        if (bestLoc == null || loc.time > bestLoc.time) {
                            bestLoc = loc
                            bestProv = "LM:$p"
                        }
                    }
                }
                if (bestLoc != null) {
                    return Triple(bestLoc.latitude, bestLoc.longitude, bestProv)
                }
            } catch (t: Throwable) {
                DxLog.d(TAG, "LocationManager lastKnown probe skipped: ${t.message}")
            }
        }

        readWeChatLocationGeo(ctx)?.let { return it }

        if (lm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val activeProviders = ArrayList<String>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                activeProviders.add(LocationManager.FUSED_PROVIDER)
            }
            activeProviders.add(LocationManager.NETWORK_PROVIDER)
            activeProviders.add(LocationManager.GPS_PROVIDER)
            for (p in activeProviders) {
                try {
                    if (!lm.isProviderEnabled(p)) continue
                    val ref = AtomicReference<Location?>(null)
                    val latch = CountDownLatch(1)
                    val cancel = CancellationSignal()
                    @Suppress("MissingPermission")
                    lm.getCurrentLocation(p, cancel, { r -> r.run() }) { loc ->
                        ref.set(loc)
                        latch.countDown()
                    }
                    if (!latch.await(3500L, TimeUnit.MILLISECONDS)) {
                        cancel.cancel()
                    }
                    val loc = ref.get()
                    if (loc != null && isValidCoord(loc.latitude, loc.longitude)) {
                        return Triple(loc.latitude, loc.longitude, "LM-Active:$p")
                    }
                } catch (_: Throwable) {
                }
            }
        }

        if (isValidCoord(persistedLat, persistedLon)) {
            return Triple(persistedLat, persistedLon, "DiskGPS")
        }

        readIpGeolocationCoords()?.let { return it }

        return null
    }

    private fun readWeChatLocationGeo(ctx: Context): Triple<Double, Double, String>? {
        return try {
            val cl = WeChatRealDataProvider.currentHostClassLoader() ?: ctx.classLoader
            val candidates = WeChatRealDataProvider.findClassesForTag("LocationGeo")
            for (clsName in candidates) {
                val cls = try { Class.forName(clsName, false, cl) } catch (_: Throwable) { continue }
                val getter = cls.declaredMethods.firstOrNull { m ->
                    Modifier.isStatic(m.modifiers) && m.parameterTypes.isEmpty() && m.returnType == cls
                } ?: continue
                getter.isAccessible = true
                val instance = getter.invoke(null) ?: continue
                val vals = ArrayList<Double>()
                var cur: Class<*>? = cls
                while (cur != null && cur != Any::class.java) {
                    for (f in cur.declaredFields) {
                        if (Modifier.isStatic(f.modifiers)) continue
                        if (f.type == Double::class.javaPrimitiveType || f.type == Float::class.javaPrimitiveType) {
                            f.isAccessible = true
                            val v = (f.get(instance) as? Number)?.toDouble() ?: continue
                            if (!v.isNaN() && !v.isInfinite() && v != 0.0 && kotlin.math.abs(v - kotlin.math.round(v)) > 0.0001) {
                                vals.add(v)
                            }
                        }
                    }
                    cur = cur.superclass
                }
                for (i in 0 until vals.size - 1) {
                    val a = vals[i]; val b = vals[i + 1]
                    if (isChinaOrGlobalLat(a) && isChinaOrGlobalLon(b)) return Triple(a, b, "LocationGeo")
                    if (isChinaOrGlobalLat(b) && isChinaOrGlobalLon(a)) return Triple(b, a, "LocationGeo")
                }
            }
            null
        } catch (t: Throwable) {
            DxLog.d(TAG, "LocationGeo fallback skipped: ${t.message}")
            null
        }
    }

    private fun readIpGeolocationCoords(): Triple<Double, Double, String>? {
        val endpoints = listOf(
            "https://ipwho.is/" to ("latitude" to "longitude"),
            "https://ipapi.co/json/" to ("latitude" to "longitude")
        )
        for ((urlStr, keys) in endpoints) {
            try {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4500
                    readTimeout = 4500
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "WeChat-DX-M3/1.0")
                }
                try {
                    if (conn.responseCode == 200) {
                        val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                        val obj = JSONObject(body)
                        val lat = obj.optDouble(keys.first, Double.NaN)
                        val lon = obj.optDouble(keys.second, Double.NaN)
                        if (isValidCoord(lat, lon)) {
                            return Triple(lat, lon, "IP:geo")
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun isValidCoord(lat: Double, lon: Double): Boolean =
        !lat.isNaN() && !lon.isNaN() && lat in -85.0..85.0 && lon in -180.0..180.0 &&
            (kotlin.math.abs(lat) > 0.5 || kotlin.math.abs(lon) > 0.5)

    private fun isChinaOrGlobalLat(v: Double): Boolean = v in 3.0..55.0 || v in -55.0..-3.0
    private fun isChinaOrGlobalLon(v: Double): Boolean = v in 72.0..136.0 || v in -175.0..-60.0

    private fun reverseGeocodeCityDistrict(ctx: Context, lat: Double, lon: Double): String {

        try {
            if (Geocoder.isPresent()) {
                val geo = Geocoder(ctx, Locale.SIMPLIFIED_CHINESE)
                @Suppress("DEPRECATION")
                val list = geo.getFromLocation(lat, lon, 1)
                val addr = list?.firstOrNull()
                if (addr != null) {
                    val city = addr.locality?.trim().orEmpty()
                    val district = addr.subLocality?.trim().orEmpty()
                    val formatted = formatCityDistrict(city, district)
                    if (formatted.isNotEmpty()) return formatted
                }
            }
        } catch (_: Throwable) {
        }

        try {
            val urlStr = String.format(
                Locale.US,
                "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=%.4f&longitude=%.4f&localityLanguage=zh",
                lat, lon
            )
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "WeChat-DX-M3/1.0")
            }
            try {
                if (conn.responseCode == 200) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    val obj = JSONObject(body)
                    val city = obj.optString("city").trim()
                    val locality = obj.optString("locality").trim()
                    val formatted = formatCityDistrict(city, locality)
                    if (formatted.isNotEmpty()) return formatted
                }
            } finally {
                conn.disconnect()
            }
        } catch (_: Throwable) {
        }

        try {
            val urlStr = String.format(
                Locale.US,
                "https://nominatim.openstreetmap.org/reverse?format=json&lat=%.4f&lon=%.4f&zoom=12&accept-language=zh-CN",
                lat, lon
            )
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "WeChat-DX-M3/1.0")
            }
            try {
                if (conn.responseCode == 200) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    val addr = JSONObject(body).optJSONObject("address")
                    if (addr != null) {
                        val city = addr.optString("city").ifBlank { addr.optString("prefecture") }.trim()
                        val district = addr.optString("county")
                            .ifBlank { addr.optString("district") }
                            .ifBlank { addr.optString("suburb") }.trim()
                        val formatted = formatCityDistrict(city, district)
                        if (formatted.isNotEmpty()) return formatted
                    }
                }
            } finally {
                conn.disconnect()
            }
        } catch (_: Throwable) {
        }

        return String.format(Locale.US, "%.2f°N %.2f°E", lat, lon)
    }

    private fun formatCityDistrict(city: String, district: String): String {
        val c = city.trim()
        val d = district.trim()
        return when {
            c.isNotEmpty() && d.isNotEmpty() && c != d && !d.contains(c) -> "$c · $d"
            d.isNotEmpty() && c.isNotEmpty() && d.contains(c) -> d
            c.isNotEmpty() -> c
            d.isNotEmpty() -> d
            else -> ""
        }
    }

    private fun mapWmoWeather(code: Int, tempC: Int): Triple<String, WeChatRealDataProvider.WeatherKind, String> {
        return when (code) {
            0 -> Triple("晴", WeChatRealDataProvider.WeatherKind.SUN, "${tempC}°C，天气晴朗，适合出行")
            1, 2 -> Triple("多云", WeChatRealDataProvider.WeatherKind.PARTLY_CLOUDY, "${tempC}°C，云层轻柔，体感舒适")
            3 -> Triple("阴", WeChatRealDataProvider.WeatherKind.CLOUDY, "${tempC}°C，阴天微凉，注意保暖")
            45, 48 -> Triple("雾", WeChatRealDataProvider.WeatherKind.FOG, "${tempC}°C，出行留意能见度")
            51, 53, 55, 56, 57 -> Triple("细雨", WeChatRealDataProvider.WeatherKind.RAIN, "${tempC}°C，细雨蒙蒙，备好雨伞")
            61, 63, 65, 66, 67, 80, 81, 82 -> Triple("雨", WeChatRealDataProvider.WeatherKind.RAIN, "${tempC}°C，降雨天气，出行带伞")
            71, 73, 75, 77, 85, 86 -> Triple("雪", WeChatRealDataProvider.WeatherKind.SNOW, "${tempC}°C，降雪路滑，注意防寒")
            95, 96, 99 -> Triple("雷阵雨", WeChatRealDataProvider.WeatherKind.THUNDER, "${tempC}°C，雷雨天气，注意安全")
            else -> Triple("多云", WeChatRealDataProvider.WeatherKind.PARTLY_CLOUDY, "${tempC}°C，气候宜人")
        }
    }
}
