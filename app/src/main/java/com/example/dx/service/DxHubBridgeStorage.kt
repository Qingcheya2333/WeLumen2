package com.example.dx.service

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.dx.infra.DxConstants
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

object DxHubBridgeStorage {
    private val lock = Any()
    const val ACTION_HUB_SYNC = "io.github.fllbyx.dxwechat.ACTION_HUB_SYNC"
    const val EXTRA_HUB_SYNC_JSON = "dx_hub_sync_json"

    data class ParsedPickup(
        val code: String,
        val station: String,
        val carrier: String,
        val summary: String
    )

    private val OTP_EXCLUDE = listOf("验证码", "校验码", "动态密码", "登录密码", "支付密码", "授权码", "安全码", "切勿泄露")
    private val PARCEL_HINTS = listOf(
        "取件码", "取货码", "提货码", "取件密码", "驿站", "快递柜", "丰巢", "菜鸟",
        "兔喜", "妈妈驿站", "近邻宝", "蜜罐", "速递易", "小兵驿站", "代收点", "包裹", "快递已到", "凭码"
    )
    private val CARRIERS = listOf(
        "顺丰", "京东", "菜鸟", "丰巢", "中通", "圆通", "申通", "韵达", "极兔", "邮政", "EMS", "德邦", "兔喜"
    )
    private val EXPLICIT_CODE = Regex(
        "(?:取件码|取货码|提货码|取件密码|取件号|凭码|密码为|取件口令|凭)[：:\\s为是]*([A-Za-z0-9]{1,4}(?:[-—][A-Za-z0-9]{1,5}){1,3}|[A-Za-z]?\\d{4,8})"
    )
    private val SHELF_CODE = Regex("(?<![0-9A-Za-z])([A-Za-z]?\\d{1,3}-\\d{1,3}(?:-\\d{1,5})?)(?![0-9A-Za-z])")
    private val STATION_BRACKET = Regex("【([^】]{2,18})】")
    private val STATION_LOC = Regex(
        "(?:已到达|已存放在|已放入|已放至|请到|到|至|在)\\s*([^，,。！!\\n]{2,22}?(?:驿站|快递柜|丰巢|代收点|超市|丰巢柜|兔喜生活|妈妈驿站|近邻宝|小兵|服务站|柜))"
    )

    private fun resolveAppBridgeDir(ctx: Context): File =
        File(ctx.filesDir, "dx_hub_bridge").apply { mkdirs() }

    private fun resolveAppHubFile(ctx: Context): File =
        File(resolveAppBridgeDir(ctx), "personal_hub.json")

    private fun resolvePendingQueueFile(ctx: Context): File =
        File(resolveAppBridgeDir(ctx), "pending_sync.json")

    private fun resolveExternalHostHubFile(): File? {
        return try {
            val hostPkg = DxConstants.hostPackage()
            val extRoot = Environment.getExternalStorageDirectory()
            val mediaStateDir = File(extRoot, "Android/media/$hostPkg/dx/state")
            if (mediaStateDir.exists() && mediaStateDir.canWrite()) {
                File(mediaStateDir, "personal_hub.json")
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun parsePickupText(rawText: String, titleHint: String = ""): ParsedPickup? {
        val text = rawText.trim()
        if (text.length < 6) return null
        val combined = if (titleHint.isNotBlank()) "$titleHint $text" else text
        if (OTP_EXCLUDE.any { combined.contains(it) } && !combined.contains("取件码") && !combined.contains("驿站")) {
            return null
        }
        if (PARCEL_HINTS.none { combined.contains(it, ignoreCase = true) }) return null

        val rawCode = EXPLICIT_CODE.find(combined)?.groupValues?.getOrNull(1)?.replace("—", "-")
            ?: SHELF_CODE.find(combined)?.groupValues?.getOrNull(1)
            ?: return null
        val code = rawCode.trim().uppercase()
        if (code.matches(Regex("^20\\d{2}-\\d{1,2}(-\\d{1,2})?$"))) return null
        if (code.length < 3 || code.length > 16) return null

        val carrier = CARRIERS.firstOrNull { combined.contains(it, ignoreCase = true) } ?: "快递"
        val station = STATION_LOC.find(combined)?.groupValues?.getOrNull(1)?.trim()
            ?.replace(Regex("^[的在到至]"), "")?.trim()?.takeIf { it.length in 2..22 }
            ?: STATION_BRACKET.find(combined)?.groupValues?.getOrNull(1)?.trim()
                ?.takeIf { it.length in 2..16 && !it.contains("移动") && !it.contains("联通") && !it.contains("电信") }
            ?: titleHint.trim().takeIf { it.length in 2..16 }
            ?: "${carrier}驿站"

        return ParsedPickup(code, station, carrier, text.replace("\n", " ").take(100))
    }

    private fun readRootJson(file: File): JSONObject {
        if (!file.isFile) return JSONObject().put("schema", 1)
        return try {
            JSONObject(file.readText(Charsets.UTF_8))
        } catch (_: Throwable) {
            JSONObject().put("schema", 1)
        }
    }

    private fun writeRootJson(file: File, root: JSONObject): Boolean {
        return try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(root.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun enqueueAndPushSync(ctx: Context, deltaPayload: JSONObject) {
        val seq = System.currentTimeMillis()
        deltaPayload.put("seq", seq)

        val qFile = resolvePendingQueueFile(ctx)
        val qRoot = readRootJson(qFile)
        val events = qRoot.optJSONArray("events") ?: JSONArray()
        val nextEvents = JSONArray()
        val type = deltaPayload.optString("type", "")

        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            if (type == "schedule" && ev.optString("type") == "schedule") continue
            nextEvents.put(ev)
        }
        nextEvents.put(deltaPayload)
        while (nextEvents.length() > 45) {
            nextEvents.remove(0)
        }
        qRoot.put("seq", seq)
        qRoot.put("events", nextEvents)
        writeRootJson(qFile, qRoot)

        try {
            val intent = Intent(ACTION_HUB_SYNC).apply {
                setPackage(DxConstants.hostPackage())
                putExtra(EXTRA_HUB_SYNC_JSON, deltaPayload.toString())
            }
            ctx.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    fun readPendingSyncQueue(ctx: Context): Pair<Long, String> = synchronized(lock) {
        val qFile = resolvePendingQueueFile(ctx)
        if (!qFile.isFile) return 0L to ""
        val root = readRootJson(qFile)
        val events = root.optJSONArray("events")
        if (events == null || events.length() == 0) return 0L to ""
        root.optLong("seq", 0L) to root.toString()
    }

    fun ackPendingSyncQueue(ctx: Context, ackSeq: Long): Unit = synchronized(lock) {
        val qFile = resolvePendingQueueFile(ctx)
        if (!qFile.isFile) return@synchronized
        val root = readRootJson(qFile)
        val curSeq = root.optLong("seq", 0L)
        if (ackSeq <= 0L || ackSeq >= curSeq) {
            qFile.delete()
        } else {
            val events = root.optJSONArray("events") ?: return@synchronized
            val kept = JSONArray()
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                if (ev.optLong("seq", 0L) > ackSeq) kept.put(ev)
            }
            if (kept.length() == 0) {
                qFile.delete()
            } else {
                root.put("events", kept)
                writeRootJson(qFile, root)
            }
        }
    }

    fun mergePickupCode(
        ctx: Context,
        parsed: ParsedPickup,
        source: String = "notification",
        allowDuplicatePush: Boolean = false
    ): Boolean = synchronized(lock) {
        val appFile = resolveAppHubFile(ctx)
        val root = readRootJson(appFile)
        val arr = root.optJSONArray("pickups") ?: JSONArray()

        if (!allowDuplicatePush) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("code").equals(parsed.code, ignoreCase = true) &&
                    o.optString("station") == parsed.station
                ) {
                    return false
                }
            }
        }

        val itemObj = JSONObject()
            .put("id", UUID.randomUUID().toString().substring(0, 12))
            .put("code", parsed.code)
            .put("station", parsed.station)
            .put("carrier", parsed.carrier)
            .put("source", source)
            .put("rawText", parsed.summary)
            .put("pickedUp", false)
            .put("createdAt", System.currentTimeMillis())

        val nextArr = JSONArray()
        nextArr.put(itemObj)
        for (i in 0 until minOf(arr.length(), 79)) {
            val o = arr.optJSONObject(i) ?: continue
            if (!o.optBoolean("pickedUp", false) &&
                o.optString("code").equals(parsed.code, ignoreCase = true) &&
                o.optString("station") == parsed.station
            ) {
                continue
            }
            nextArr.put(o)
        }
        root.put("pickups", nextArr)
        val ok = writeRootJson(appFile, root)

        resolveExternalHostHubFile()?.let { extFile ->
            val extRoot = readRootJson(extFile)
            val extArr = extRoot.optJSONArray("pickups") ?: JSONArray()
            val merged = JSONArray().put(itemObj)
            for (i in 0 until minOf(extArr.length(), 79)) {
                extArr.optJSONObject(i)?.let { merged.put(it) }
            }
            extRoot.put("pickups", merged)
            writeRootJson(extFile, extRoot)
        }

        enqueueAndPushSync(
            ctx,
            JSONObject()
                .put("type", "pickup")
                .put("item", itemObj)
        )
        ok
    }

    fun countPendingPickups(ctx: Context): Int = synchronized(lock) {
        val extFile = resolveExternalHostHubFile()
        val file = if (extFile != null && extFile.isFile) extFile else resolveAppHubFile(ctx)
        val root = readRootJson(file)
        val arr = root.optJSONArray("pickups") ?: return 0
        var c = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (!o.optBoolean("pickedUp", false)) c++
        }
        c
    }

    fun saveEduImportedSchedule(
        ctx: Context,
        coursesJson: String,
        configJson: String?,
        schoolLabel: String,
        presetTimeSlotsJson: String? = null
    ): Pair<Boolean, String> = synchronized(lock) {
        return try {
            val rawCourses = JSONArray(coursesJson)
            val dxCourses = JSONArray()
            val colorMap = HashMap<String, Int>()
            for (i in 0 until rawCourses.length()) {
                val o = rawCourses.optJSONObject(i) ?: continue
                val name = o.optString("name", o.optString("courseName", "")).trim()
                if (name.isEmpty()) continue
                val room = o.optString("position", o.optString("room", o.optString("location", ""))).trim()
                val teacher = o.optString("teacher", "").trim()
                val day = o.optInt("day", o.optInt("dayOfWeek", 1)).coerceIn(1, 7)
                val startSec = o.optInt("startSection", o.optInt("startNode", 1)).coerceIn(1, 14)
                val endSec = o.optInt("endSection", startSec + o.optInt("step", 2) - 1).coerceAtLeast(startSec)
                val step = (endSec - startSec + 1).coerceIn(1, 8)

                var startW = o.optInt("startWeek", 1).coerceIn(1, 30)
                var endW = o.optInt("endWeek", 20).coerceIn(startW, 30)
                var weekType = o.optInt("type", 0).coerceIn(0, 2)
                val weeksArr = o.optJSONArray("weeks")
                if (weeksArr != null && weeksArr.length() > 0) {
                    val ws = ArrayList<Int>(weeksArr.length())
                    for (k in 0 until weeksArr.length()) {
                        val w = weeksArr.optInt(k, -1)
                        if (w in 1..30) ws.add(w)
                    }
                    if (ws.isNotEmpty()) {
                        ws.sort()
                        startW = ws.first()
                        endW = ws.last()
                        weekType = when {
                            ws.size >= 2 && ws.all { it % 2 == 1 } -> 1
                            ws.size >= 2 && ws.all { it % 2 == 0 } -> 2
                            else -> 0
                        }
                    }
                }
                val accent = colorMap.getOrPut(name) { colorMap.size % 6 }
                dxCourses.put(
                    JSONObject()
                        .put("id", "edu_${i}_${System.currentTimeMillis() % 10000}")
                        .put("name", name)
                        .put("room", room)
                        .put("teacher", teacher)
                        .put("dayOfWeek", day)
                        .put("startNode", startSec)
                        .put("step", step)
                        .put("startWeek", startW)
                        .put("endWeek", endW)
                        .put("weekType", weekType)
                        .put("accentIndex", accent)
                )
            }
            if (dxCourses.length() == 0) {
                return false to "未从教务脚本中解析到有效课程"
            }

            val appFile = resolveAppHubFile(ctx)
            val root = readRootJson(appFile)
            root.put("courses", dxCourses)

            val meta = root.optJSONObject("timetableMeta") ?: JSONObject()
            meta.put("semesterName", schoolLabel.ifBlank { "教务导入课表" })
            if (!configJson.isNullOrBlank()) {
                try {
                    val cfgObj = JSONObject(configJson)
                    val startDate = cfgObj.optString("semesterStartDate", cfgObj.optString("startDate", "")).trim()
                    if (startDate.length >= 8) meta.put("semesterStartIso", startDate.take(10))
                    val totalW = cfgObj.optInt("semesterTotalWeeks", cfgObj.optInt("maxWeek", 20))
                    if (totalW in 1..30) meta.put("totalWeeks", totalW)
                    val slots = cfgObj.optJSONArray("timeSlots") ?: cfgObj.optJSONArray("nodeTimes")
                    if (slots != null && slots.length() >= 4) {
                        val dxTimes = JSONArray()
                        for (k in 0 until slots.length()) {
                            val sObj = slots.optJSONObject(k) ?: continue
                            val st = sObj.optString("startTime", sObj.optString("s", ""))
                            val et = sObj.optString("endTime", sObj.optString("e", ""))
                            if (st.contains(":") && et.contains(":")) {
                                dxTimes.put(JSONObject().put("s", st).put("e", et))
                            }
                        }
                        if (dxTimes.length() >= 4) meta.put("nodeTimes", dxTimes)
                    }
                } catch (_: Throwable) {
                }
            }
            if (!presetTimeSlotsJson.isNullOrBlank()) {
                try {
                    val slots = JSONArray(presetTimeSlotsJson)
                    val dxTimes = JSONArray()
                    for (k in 0 until slots.length()) {
                        val sObj = slots.optJSONObject(k) ?: continue
                        val st = sObj.optString("startTime", sObj.optString("s", ""))
                        val et = sObj.optString("endTime", sObj.optString("e", ""))
                        if (st.contains(":") && et.contains(":")) {
                            dxTimes.put(JSONObject().put("s", st).put("e", et))
                        }
                    }
                    if (dxTimes.length() >= 4) meta.put("nodeTimes", dxTimes)
                } catch (_: Throwable) {
                }
            }
            root.put("timetableMeta", meta)
            val ok = writeRootJson(appFile, root)

            resolveExternalHostHubFile()?.let { extFile ->
                val extRoot = readRootJson(extFile)
                extRoot.put("courses", dxCourses)
                extRoot.put("timetableMeta", meta)
                writeRootJson(extFile, extRoot)
            }

            enqueueAndPushSync(
                ctx,
                JSONObject()
                    .put("type", "schedule")
                    .put("courses", dxCourses)
                    .put("timetableMeta", meta)
            )
            if (ok) {
                true to "已成功导入 ${dxCourses.length()} 节课程并同步至微信个人页！"
            } else {
                false to "写入本地缓存失败"
            }
        } catch (t: Throwable) {
            false to "教务课表解析失败：${t.message}"
        }
    }

    const val V2_SCAN_DIR_PATH = "/storage/emulated/0/Download/DX_2"
    const val V2_SCAN_DIR_DISPLAY = "/sdcard/Download/DX_2"

    const val MAX_V2_ZIP_BYTES: Long = 40L * 1024L * 1024L
    private const val MAX_V2_DECOMPRESSED_BYTES: Long = 96L * 1024L * 1024L
    private const val MAX_V2_ZIP_ENTRIES: Int = 512
    private const val MAX_V2_MANIFEST_BYTES: Int = 512 * 1024

    data class ScannedV2Candidate(
        val displayName: String,
        val sizeBytes: Long,
        val filePath: String?,
        val contentUri: Uri?
    )

    private fun isV2ArchiveFileName(name: String): Boolean {
        val lower = name.trim().lowercase(java.util.Locale.ROOT)
        return lower.endsWith(".zip") || lower.endsWith(".dxtheme")
    }

    fun scanV2DirectoryOnly(context: Context): List<ScannedV2Candidate> {
        val byName = LinkedHashMap<String, ScannedV2Candidate>()

        val scanDir = File(V2_SCAN_DIR_PATH)
        runCatching {
            if (!scanDir.exists()) scanDir.mkdirs()
        }

        if (scanDir.isDirectory && scanDir.canRead()) {
            val files = runCatching { scanDir.listFiles() }.getOrNull()
            if (files != null) {
                for (f in files) {
                    if (!f.isFile || !f.canRead()) continue
                    val name = f.name?.trim() ?: continue
                    if (name.isEmpty() || !isV2ArchiveFileName(name)) continue
                    val key = name.lowercase(java.util.Locale.ROOT)
                    if (!byName.containsKey(key)) {
                        byName[key] = ScannedV2Candidate(
                            displayName = name,
                            sizeBytes = f.length().coerceAtLeast(0L),
                            filePath = f.absolutePath,
                            contentUri = null
                        )
                    }
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val projection = arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.RELATIVE_PATH
                )
                val selection =
                    "(${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?)"
                val selectionArgs = arrayOf("Download/DX_2/", "Download/DX_2")
                val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                context.contentResolver.query(
                    collection,
                    projection,
                    selection,
                    selectionArgs,
                    sortOrder
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                    val relCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                    while (cursor.moveToNext()) {
                        val rel = cursor.getString(relCol)?.trim() ?: continue
                        if (rel != "Download/DX_2/" && rel != "Download/DX_2") continue
                        val name = cursor.getString(nameCol)?.trim() ?: continue
                        if (name.isEmpty() || name.contains('/') || name.contains('\\')) continue
                        if (!isV2ArchiveFileName(name)) continue
                        val id = cursor.getLong(idCol)
                        val size = cursor.getLong(sizeCol).coerceAtLeast(0L)
                        val uri = ContentUris.withAppendedId(collection, id)
                        val key = name.lowercase(java.util.Locale.ROOT)
                        val existing = byName[key]
                        if (existing == null) {
                            byName[key] = ScannedV2Candidate(
                                displayName = name,
                                sizeBytes = size,
                                filePath = null,
                                contentUri = uri
                            )
                        } else if (existing.contentUri == null) {
                            byName[key] = existing.copy(contentUri = uri)
                        }
                    }
                }
            }
        }

        return byName.values.sortedBy { it.displayName.lowercase(java.util.Locale.ROOT) }
    }

    private val V2_ALLOWED_TAKEOVER_MODES = setOf("skin", "slot", "headless")
    private val V2_FORBIDDEN_EXTS = setOf(
        "dex", "so", "apk", "jar", "class", "sh", "odex", "oat", "vdex",
        "elf", "exe", "dll", "bat", "cmd", "ps1", "py", "js", "wasm"
    )
    private val V2_ID_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9_.\\-]{1,47}$")

    data class V2PackValidationResult(
        val valid: Boolean,
        val error: String? = null,
        val packId: String = "",
        val packName: String = "",
        val packVersion: String = "1.0.0",
        val takeoverMode: String = "skin",
        val engineSchema: Int = 2,
        val sha256: String = "",
        val sizeBytes: Long = 0L,
        val iconCount: Int = 0,
        val bubbleCount: Int = 0,
        val fontCount: Int = 0,
        val hasWallpaper: Boolean = false,
        val summary: String = ""
    )

    data class V2PackState(
        val installed: Boolean = false,
        val enabled: Boolean = false,
        val packId: String = "",
        val packName: String = "",
        val packVersion: String = "",
        val takeoverMode: String = "skin",
        val sha256: String = "",
        val sizeBytes: Long = 0L,
        val importedAt: Long = 0L,
        val trippedReason: String = "",
        val trippedAt: Long = 0L,
        val clearTripSeq: Long = 0L,
        val iconCount: Int = 0,
        val bubbleCount: Int = 0,
        val fontCount: Int = 0,
        val hasWallpaper: Boolean = false,
        val runtimeDiagSummary: String = ""
    ) {
        val isTripped: Boolean get() = trippedReason.isNotBlank()
        val shortSha: String get() = if (sha256.length >= 8) sha256.substring(0, 8) else sha256

        fun toJson(): JSONObject = JSONObject()
            .put("installed", installed)
            .put("enabled", enabled)
            .put("packId", packId)
            .put("packName", packName)
            .put("packVersion", packVersion)
            .put("takeoverMode", takeoverMode)
            .put("sha256", sha256)
            .put("sizeBytes", sizeBytes)
            .put("importedAt", importedAt)
            .put("trippedReason", trippedReason)
            .put("trippedAt", trippedAt)
            .put("clearTripSeq", clearTripSeq)
            .put("iconCount", iconCount)
            .put("bubbleCount", bubbleCount)
            .put("fontCount", fontCount)
            .put("hasWallpaper", hasWallpaper)
    }

    fun resolveV2Dir(ctx: Context): File =
        File(ctx.filesDir, "dx_v2").apply { mkdirs() }

    fun resolveV2ActiveZipFile(ctx: Context): File =
        File(resolveV2Dir(ctx), "active_v2.zip")

    private fun resolveV2StateFile(ctx: Context): File =
        File(resolveV2Dir(ctx), "v2_state.json")

    private fun resolveExternalV2Dir(): File? {
        return try {
            val hostPkg = try {
                DxConstants.hostPackage().takeIf { it.isNotBlank() } ?: "com.tencent.mm"
            } catch (_: Throwable) {
                "com.tencent.mm"
            }
            val extRoot = Environment.getExternalStorageDirectory()
            val mediaRoot = File(extRoot, "Android/media/$hostPkg")
            if (!mediaRoot.exists()) return null
            val v2Dir = File(mediaRoot, "dx/v2")
            if (!v2Dir.exists()) v2Dir.mkdirs()
            if (v2Dir.isDirectory && v2Dir.canWrite()) v2Dir else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveReadableExternalV2Dir(): File? {
        return try {
            val hostPkg = try {
                DxConstants.hostPackage().takeIf { it.isNotBlank() } ?: "com.tencent.mm"
            } catch (_: Throwable) {
                "com.tencent.mm"
            }
            val v2Dir = File(Environment.getExternalStorageDirectory(), "Android/media/$hostPkg/dx/v2")
            if (v2Dir.isDirectory && v2Dir.canRead()) v2Dir else null
        } catch (_: Throwable) {
            null
        }
    }

    fun validateV2ZipFile(file: File): V2PackValidationResult {
        if (!file.isFile || !file.canRead()) {
            return V2PackValidationResult(false, "所选 V2 压缩包不存在或不可读取")
        }
        val sizeBytes = file.length()
        if (sizeBytes < 22L) {
            return V2PackValidationResult(false, "文件体积过小（$sizeBytes B），不是合法的 ZIP 压缩包")
        }
        if (sizeBytes > MAX_V2_ZIP_BYTES) {
            val mb = String.format(java.util.Locale.ROOT, "%.1f", sizeBytes / (1024.0 * 1024.0))
            return V2PackValidationResult(false, "V2 主题包超出 40MB 安全上限（当前 ${mb}MB）")
        }

        val md = MessageDigest.getInstance("SHA-256")
        val header = ByteArray(4)
        var headerRead = 0
        try {
            file.inputStream().use { ins ->
                val buf = ByteArray(65536)
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    if (headerRead < 4) {
                        val copyLen = minOf(4 - headerRead, n)
                        System.arraycopy(buf, 0, header, headerRead, copyLen)
                        headerRead += copyLen
                    }
                    md.update(buf, 0, n)
                }
            }
        } catch (t: Throwable) {
            return V2PackValidationResult(false, "读取压缩包失败：${t.message}")
        }
        if (headerRead < 4 ||
            header[0] != 0x50.toByte() ||
            header[1] != 0x4B.toByte() ||
            header[2] != 0x03.toByte() ||
            header[3] != 0x04.toByte()
        ) {
            return V2PackValidationResult(false, "文件头校验失败（非标准 ZIP / .dxtheme 魔数 PK\\x03\\x04）")
        }
        val sha256 = md.digest().joinToString("") { "%02x".format(it) }

        var manifestJsonText: String? = null
        var entryCount = 0
        var totalDecompressed = 0L
        var iconCount = 0
        var bubbleCount = 0
        var fontCount = 0
        var hasWallpaper = false
        val seenEntries = HashSet<String>()

        try {
            ZipInputStream(file.inputStream().buffered()).use { zis ->
                val buf = ByteArray(16384)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > MAX_V2_ZIP_ENTRIES) {
                        return V2PackValidationResult(false, "压缩包条目数量超过安全上限 ($MAX_V2_ZIP_ENTRIES)")
                    }
                    val rawName = entry.name ?: ""
                    val normalized = rawName.trimEnd('/')
                    if (entry.isDirectory) {
                        if (normalized.isNotEmpty()) {
                            val dirErr = validateZipEntryPath(normalized, isDirectory = true)
                            if (dirErr != null) return V2PackValidationResult(false, dirErr)
                        }
                        zis.closeEntry()
                        continue
                    }

                    val pathErr = validateZipEntryPath(normalized, isDirectory = false)
                    if (pathErr != null) return V2PackValidationResult(false, pathErr)
                    if (!seenEntries.add(normalized)) {
                        return V2PackValidationResult(false, "压缩包存在重复路径：$normalized")
                    }

                    val isManifest = normalized == "manifest.json"
                    val manifestOut = if (isManifest) ByteArrayOutputStream() else null
                    var entryBytes = 0L
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        entryBytes += n
                        totalDecompressed += n
                        if (totalDecompressed > MAX_V2_DECOMPRESSED_BYTES) {
                            return V2PackValidationResult(false, "压缩包解压总大小超过 96MB 上限（疑似压缩炸弹）")
                        }
                        if (isManifest) {
                            if (entryBytes > MAX_V2_MANIFEST_BYTES) {
                                return V2PackValidationResult(false, "manifest.json 体积超过 512KB 上限")
                            }
                            manifestOut?.write(buf, 0, n)
                        }
                    }
                    if (isManifest) {
                        manifestJsonText = manifestOut?.toString(Charsets.UTF_8.name())
                    }

                    val lower = normalized.lowercase(java.util.Locale.ROOT)
                    when {
                        lower.startsWith("assets/icons/") &&
                            (lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".svg")) -> iconCount++
                        lower.startsWith("assets/bubbles/") &&
                            (lower.endsWith(".9.png") || lower.endsWith(".png") || lower.endsWith(".webp")) -> bubbleCount++
                        lower.startsWith("assets/fonts/") &&
                            (lower.endsWith(".ttf") || lower.endsWith(".otf") || lower.endsWith(".ttc")) -> fontCount++
                        lower.startsWith("assets/wallpaper.") &&
                            (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".webp")) -> {
                            hasWallpaper = true
                        }
                    }
                    zis.closeEntry()
                }
            }
        } catch (t: Throwable) {
            return V2PackValidationResult(false, "ZIP 结构损坏或无法解压：${t.message}")
        }

        if (manifestJsonText.isNullOrBlank()) {
            return V2PackValidationResult(false, "缺少必需的根目录 manifest.json 清单文件")
        }

        return try {
            val root = JSONObject(manifestJsonText!!)
            val mObj = root.optJSONObject("manifest") ?: root
            val packId = mObj.optString("id", "").trim()
            if (packId.isEmpty() || !V2_ID_REGEX.matches(packId)) {
                return V2PackValidationResult(false, "manifest.json 中主题 id 不合法：$packId")
            }
            val packName = mObj.optString("name", "").trim()
            if (packName.isEmpty() || packName.length > 64) {
                return V2PackValidationResult(false, "manifest.json 缺少有效的主题名称 name")
            }
            val packVersion = mObj.optString("version", "1.0.0").trim().ifBlank { "1.0.0" }.take(32)
            val engineSchema = mObj.optInt("engineSchema", root.optInt("engineSchema", 1))
            if (engineSchema !in 1..2) {
                return V2PackValidationResult(
                    false,
                    "不支持的 engineSchema=$engineSchema（仅支持 1..2）"
                )
            }
            val takeoverMode = mObj.optString("takeoverMode", root.optString("takeoverMode", "skin"))
                .trim()
                .lowercase(java.util.Locale.ROOT)
                .ifBlank { "skin" }
            if (takeoverMode !in V2_ALLOWED_TAKEOVER_MODES) {
                return V2PackValidationResult(
                    false,
                    "无效的 takeoverMode='$takeoverMode'（仅允许 skin / slot / headless）"
                )
            }

            val assetsObj = root.optJSONObject("assets") ?: mObj.optJSONObject("assets")
            if (assetsObj != null) {
                if (!hasWallpaper && assetsObj.optString("wallpaper", "").trim().isNotEmpty()) {
                    val wp = assetsObj.optString("wallpaper", "").trim()
                    if (wp in seenEntries) hasWallpaper = true
                }
            }

            val sizeKb = (sizeBytes / 1024L).coerceAtLeast(1L)
            val summary = "校验通过 ✓ · $packName v$packVersion [$takeoverMode] · " +
                "${sizeKb}KB · 图标 $iconCount / 气泡 $bubbleCount / 字体 $fontCount / 壁纸 ${if (hasWallpaper) "有" else "无"}"
            V2PackValidationResult(
                valid = true,
                packId = packId,
                packName = packName,
                packVersion = packVersion,
                takeoverMode = takeoverMode,
                engineSchema = engineSchema,
                sha256 = sha256,
                sizeBytes = sizeBytes,
                iconCount = iconCount,
                bubbleCount = bubbleCount,
                fontCount = fontCount,
                hasWallpaper = hasWallpaper,
                summary = summary
            )
        } catch (t: Throwable) {
            V2PackValidationResult(false, "manifest.json 解析失败：${t.message}")
        }
    }

    private fun validateZipEntryPath(path: String, isDirectory: Boolean): String? {
        if (path.isBlank() || path.length > 180) return "压缩包包含非法空路径或超长路径：$path"
        if (path.startsWith("/") || path.startsWith("\\")) return "安全拦截：禁止绝对路径（$path）"
        if (path.contains('\\') || path.contains('\u0000') || path.contains(':')) {
            return "安全拦截：路径包含非法字符（$path）"
        }
        val lower = path.lowercase(java.util.Locale.ROOT)
        if (lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c")) {
            return "安全拦截：禁止 URL 编码路径穿越（$path）"
        }
        val segments = path.split('/')
        if (segments.size > 8) return "路径层级过深：$path"
        for (seg in segments) {
            if (seg.isEmpty() || seg == "." || seg == "..") {
                return "安全拦截：禁止路径穿越 ..（$path）"
            }
            if (seg.any { it.code < 0x20 }) {
                return "安全拦截：路径含控制字符（$path）"
            }
        }
        if (!isDirectory) {
            val fileName = segments.last()
            val ext = fileName.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
            if (ext in V2_FORBIDDEN_EXTS) {
                return "安全拦截：V2 主题包禁止携带可执行/脚本文件（.$ext：$path）"
            }
        }
        return null
    }

    private fun commitValidatedV2TempFile(ctx: Context, tmpFile: File): V2PackValidationResult {
        val check = validateV2ZipFile(tmpFile)
        if (!check.valid) {
            tmpFile.delete()
            return check
        }

        val destZip = resolveV2ActiveZipFile(ctx)
        if (destZip.exists()) destZip.delete()
        if (!tmpFile.renameTo(destZip)) {
            tmpFile.copyTo(destZip, overwrite = true)
            tmpFile.delete()
        }

        val now = System.currentTimeMillis()
        val state = V2PackState(
            installed = true,
            enabled = true,
            packId = check.packId,
            packName = check.packName,
            packVersion = check.packVersion,
            takeoverMode = check.takeoverMode,
            sha256 = check.sha256,
            sizeBytes = check.sizeBytes,
            importedAt = now,
            trippedReason = "",
            trippedAt = 0L,
            clearTripSeq = now,
            iconCount = check.iconCount,
            bubbleCount = check.bubbleCount,
            fontCount = check.fontCount,
            hasWallpaper = check.hasWallpaper
        )
        writeRootJson(resolveV2StateFile(ctx), state.toJson())
        mirrorV2StateToExternal(destZip, state, clearTripFiles = true)
        return check
    }

    fun importV2PackFromFile(context: Context, file: File): V2PackValidationResult = synchronized(lock) {
        if (!file.isFile || !file.canRead()) {
            return V2PackValidationResult(false, "所选 V2 压缩包不存在或无权限读取：${file.name}")
        }
        val sizeBytes = file.length()
        if (sizeBytes > MAX_V2_ZIP_BYTES) {
            val mb = String.format(java.util.Locale.ROOT, "%.1f", sizeBytes / (1024.0 * 1024.0))
            return V2PackValidationResult(false, "V2 主题包超出 40MB 安全上限（当前 ${mb}MB）")
        }
        val dir = resolveV2Dir(context)
        val tmpFile = File(dir, "import_${System.nanoTime()}.tmp")
        try {
            var total = 0L
            file.inputStream().use { input ->
                FileOutputStream(tmpFile).use { fos ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_V2_ZIP_BYTES) {
                            return V2PackValidationResult(false, "V2 压缩包超出 40MB 上限，已拒绝导入")
                        }
                        fos.write(buf, 0, n)
                    }
                    fos.flush()
                }
            }
            commitValidatedV2TempFile(context, tmpFile)
        } catch (t: Throwable) {
            try { tmpFile.delete() } catch (_: Throwable) {}
            V2PackValidationResult(false, "导入 V2 主题包失败：${t.message}")
        } finally {
            if (tmpFile.exists()) {
                try { tmpFile.delete() } catch (_: Throwable) {}
            }
        }
    }

    fun importV2PackFromUri(ctx: Context, uri: Uri): V2PackValidationResult = synchronized(lock) {
        val dir = resolveV2Dir(ctx)
        val tmpFile = File(dir, "import_${System.nanoTime()}.tmp")
        try {
            val ins: InputStream = ctx.contentResolver.openInputStream(uri)
                ?: return V2PackValidationResult(false, "无法打开所选文件流")
            var total = 0L
            ins.use { input ->
                FileOutputStream(tmpFile).use { fos ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_V2_ZIP_BYTES) {
                            return V2PackValidationResult(false, "V2 压缩包超出 40MB 上限，已拒绝导入")
                        }
                        fos.write(buf, 0, n)
                    }
                    fos.flush()
                }
            }
            commitValidatedV2TempFile(ctx, tmpFile)
        } catch (t: Throwable) {
            try { tmpFile.delete() } catch (_: Throwable) {}
            V2PackValidationResult(false, "导入 V2 主题包失败：${t.message}")
        } finally {
            if (tmpFile.exists()) {
                try { tmpFile.delete() } catch (_: Throwable) {}
            }
        }
    }

    fun readV2PackState(ctx: Context): V2PackState = synchronized(lock) {
        val stateFile = resolveV2StateFile(ctx)
        val zipFile = resolveV2ActiveZipFile(ctx)
        if (!stateFile.isFile || !zipFile.isFile) {
            return V2PackState(installed = false)
        }
        val obj = readRootJson(stateFile)
        var trippedReason = obj.optString("trippedReason", "")
        var trippedAt = obj.optLong("trippedAt", 0L)
        val clearTripSeq = obj.optLong("clearTripSeq", 0L)
        var runtimeDiag = ""

        resolveReadableExternalV2Dir()?.let { extDir ->
            try {
                val tripFile = File(extDir, "v2_tripped.json")
                if (tripFile.isFile) {
                    val tObj = JSONObject(tripFile.readText(Charsets.UTF_8))
                    if (tObj.optBoolean("tripped", false)) {
                        val extTs = tObj.optLong("ts", 0L)
                        if (extTs >= clearTripSeq) {
                            trippedReason = tObj.optString("reason", "连续两次启动未稳定，已自动熔断并回退默认 DL-UI")
                            trippedAt = extTs
                        }
                    }
                }
            } catch (_: Throwable) {
            }
            try {
                val diagFile = File(extDir, "v2_runtime_diag.json")
                if (diagFile.isFile) {
                    val dObj = JSONObject(diagFile.readText(Charsets.UTF_8))
                    runtimeDiag = dObj.optString("summary", "")
                }
            } catch (_: Throwable) {
            }
        }

        V2PackState(
            installed = true,
            enabled = obj.optBoolean("enabled", true),
            packId = obj.optString("packId", ""),
            packName = obj.optString("packName", obj.optString("packId", "")),
            packVersion = obj.optString("packVersion", "1.0.0"),
            takeoverMode = obj.optString("takeoverMode", "skin"),
            sha256 = obj.optString("sha256", ""),
            sizeBytes = obj.optLong("sizeBytes", zipFile.length()),
            importedAt = obj.optLong("importedAt", zipFile.lastModified()),
            trippedReason = trippedReason,
            trippedAt = trippedAt,
            clearTripSeq = clearTripSeq,
            iconCount = obj.optInt("iconCount", 0),
            bubbleCount = obj.optInt("bubbleCount", 0),
            fontCount = obj.optInt("fontCount", 0),
            hasWallpaper = obj.optBoolean("hasWallpaper", false),
            runtimeDiagSummary = runtimeDiag
        )
    }

    fun setV2PackEnabled(ctx: Context, enabled: Boolean): Boolean = synchronized(lock) {
        val cur = readV2PackState(ctx)
        if (!cur.installed) return false
        val now = System.currentTimeMillis()
        val next = cur.copy(
            enabled = enabled,
            trippedReason = if (enabled) "" else cur.trippedReason,
            trippedAt = if (enabled) 0L else cur.trippedAt,
            clearTripSeq = if (enabled) now else cur.clearTripSeq
        )
        val ok = writeRootJson(resolveV2StateFile(ctx), next.toJson())
        mirrorV2StateToExternal(resolveV2ActiveZipFile(ctx), next, clearTripFiles = enabled)
        ok
    }

    fun clearV2Trip(ctx: Context): Boolean = synchronized(lock) {
        val cur = readV2PackState(ctx)
        if (!cur.installed) return false
        val now = System.currentTimeMillis()
        val next = cur.copy(
            trippedReason = "",
            trippedAt = 0L,
            clearTripSeq = now
        )
        val ok = writeRootJson(resolveV2StateFile(ctx), next.toJson())
        mirrorV2StateToExternal(resolveV2ActiveZipFile(ctx), next, clearTripFiles = true)
        ok
    }

    fun reportV2Trip(
        ctx: Context,
        packId: String,
        packName: String,
        reason: String,
        ts: Long
    ): Boolean = synchronized(lock) {
        val cur = readV2PackState(ctx)
        if (!cur.installed) return false
        val effectiveTs = if (ts > 0L) ts else System.currentTimeMillis()
        if (effectiveTs < cur.clearTripSeq) return false
        val next = cur.copy(
            packId = packId.ifBlank { cur.packId },
            packName = packName.ifBlank { cur.packName },
            trippedReason = reason.ifBlank { "连续两次启动未稳定，已自动熔断并回退默认 DL-UI" },
            trippedAt = effectiveTs
        )
        writeRootJson(resolveV2StateFile(ctx), next.toJson())
    }

    fun removeV2Pack(ctx: Context): Boolean = synchronized(lock) {
        val zipFile = resolveV2ActiveZipFile(ctx)
        val stateFile = resolveV2StateFile(ctx)
        runCatching { if (zipFile.exists()) zipFile.delete() }
        runCatching { if (stateFile.exists()) stateFile.delete() }
        resolveExternalV2Dir()?.let { extDir ->
            for (name in listOf("active_v2.zip", "v2_meta.json", "v2_tripped.json", "v2_boot_guard.json")) {
                runCatching { File(extDir, name).delete() }
            }
        }
        true
    }

    private fun mirrorV2StateToExternal(
        activeZip: File,
        state: V2PackState,
        clearTripFiles: Boolean
    ) {
        val extDir = resolveExternalV2Dir() ?: return
        try {
            if (activeZip.isFile) {
                val dstZip = File(extDir, "active_v2.zip")
                val tmpZip = File(extDir, "active_v2.zip.tmp")
                activeZip.copyTo(tmpZip, overwrite = true)
                if (!tmpZip.renameTo(dstZip)) {
                    tmpZip.copyTo(dstZip, overwrite = true)
                    tmpZip.delete()
                }
            }
            val meta = JSONObject()
                .put("enabled", state.enabled)
                .put("packId", state.packId)
                .put("packName", state.packName)
                .put("packVersion", state.packVersion)
                .put("takeoverMode", state.takeoverMode)
                .put("sha256", state.sha256)
                .put("sizeBytes", state.sizeBytes)
                .put("importedAt", state.importedAt)
                .put("clearTripSeq", state.clearTripSeq)
                .put("source", "lsposed_app")
            writeRootJson(File(extDir, "v2_meta.json"), meta)
            if (clearTripFiles) {
                runCatching { File(extDir, "v2_tripped.json").delete() }
                runCatching { File(extDir, "v2_boot_guard.json").delete() }
            }
        } catch (_: Throwable) {
        }
    }
}
