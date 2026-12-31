package com.example.dx.feature.personal

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.example.dx.infra.DxConstants
import com.example.dx.infra.DxLog
import com.example.dx.infra.FeatureState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.UUID

object PersonalDataStore {
    private const val TAG = "DxPersonalStore"
    private const val FILE_NAME = "personal_hub.json"

    data class QuickNote(
        val id: String,
        val content: String,
        val tag: String = "",
        val pinned: Boolean = false,
        val createdAt: Long = System.currentTimeMillis(),
        val updatedAt: Long = createdAt
    )

    data class AnniversaryItem(
        val id: String,
        val title: String,
        val targetDateIso: String,
        val isLunar: Boolean = false,
        val lunarMonth: Int = 1,
        val lunarDay: Int = 1,
        val repeatYearly: Boolean = false,
        val pinned: Boolean = false,
        val createdAt: Long = System.currentTimeMillis()
    )

    data class AnniversaryDisplay(
        val daysAbs: Int,
        val isCountdown: Boolean,
        val isToday: Boolean,
        val prefixLabel: String,
        val dateSubLabel: String
    )

    data class CourseItem(
        val id: String,
        val name: String,
        val room: String = "",
        val teacher: String = "",
        val dayOfWeek: Int,
        val startNode: Int,
        val step: Int = 2,
        val startWeek: Int = 1,
        val endWeek: Int = 20,
        val weekType: Int = 0,
        val accentIndex: Int = 0
    )

    data class TimetableMeta(
        val semesterName: String = "本学期课表",
        val semesterStartIso: String = defaultMondayIso(),
        val totalWeeks: Int = 20,
        val nodeTimes: List<Pair<String, String>> = DEFAULT_NODE_TIMES
    )

    data class LiveCourseStatus(
        val state: Int,
        val course: CourseItem?,
        val timeRange: String,
        val statusBadge: String
    )

    data class PickupCodeItem(
        val id: String,
        val code: String,
        val station: String,
        val carrier: String = "快递",
        val source: String = "manual",
        val rawText: String = "",
        val pickedUp: Boolean = false,
        val createdAt: Long = System.currentTimeMillis()
    )

    data class Snapshot(
        val notes: List<QuickNote> = emptyList(),
        val anniversaries: List<AnniversaryItem> = emptyList(),
        val courses: List<CourseItem> = emptyList(),
        val timetableMeta: TimetableMeta = TimetableMeta(),
        val pickups: List<PickupCodeItem> = emptyList()
    )

    val DEFAULT_NODE_TIMES: List<Pair<String, String>> = listOf(
        "08:00" to "08:45",
        "08:55" to "09:40",
        "10:00" to "10:45",
        "10:55" to "11:40",
        "14:00" to "14:45",
        "14:55" to "15:40",
        "16:00" to "16:45",
        "16:55" to "17:40",
        "19:00" to "19:45",
        "19:55" to "20:40",
        "20:50" to "21:35",
        "21:40" to "22:25"
    )

    private val lock = Any()
    @Volatile private var cachedSnapshot: Snapshot? = null
    @Volatile private var cachedFilePath: String? = null
    @Volatile private var cachedFileMtime: Long = -1L
    @Volatile private var lastDiskStatMs: Long = 0L
    @Volatile var dataVersion: Long = 1L
        private set

    fun resolveStoreFile(context: Context): File {
        val baseDir = FeatureState.resolveBaseDir(context)
        val stateDir = File(baseDir, "state")
        if (!stateDir.exists()) stateDir.mkdirs()
        return File(stateDir, FILE_NAME)
    }

    fun load(context: Context, forceDiskCheck: Boolean = false): Snapshot {
        val existingFast = cachedSnapshot
        val nowFast = System.currentTimeMillis()

        if (existingFast != null && !forceDiskCheck && (nowFast - lastDiskStatMs) < 2500L) {
            return existingFast
        }
        return synchronized(lock) {
            val nowMs = System.currentTimeMillis()
            val existing = cachedSnapshot
            if (existing != null && !forceDiskCheck && (nowMs - lastDiskStatMs) < 2500L) {
                return existing
            }
            val file = resolveStoreFile(context)
            if (existing != null && cachedFilePath == file.absolutePath) {
                lastDiskStatMs = nowMs
                val diskMtime = if (file.isFile) file.lastModified() else -1L
                if (diskMtime == cachedFileMtime) {
                    return existing
                }
            }
            lastDiskStatMs = nowMs
            val parsed = if (file.isFile) {
                try {
                    fromJson(JSONObject(file.readText(Charsets.UTF_8)))
                } catch (t: Throwable) {
                    DxLog.w(TAG, "Failed reading personal_hub.json: ${t.message}")
                    existing ?: Snapshot()
                }
            } else {
                Snapshot()
            }
            val changed = existing != null && parsed != existing
            cachedSnapshot = parsed
            cachedFilePath = file.absolutePath
            cachedFileMtime = if (file.isFile) file.lastModified() else -1L
            if (changed) dataVersion++
            parsed
        }
    }

    fun save(context: Context, snapshot: Snapshot): Boolean = synchronized(lock) {
        val file = resolveStoreFile(context)
        return try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(toJson(snapshot).toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(toJson(snapshot).toString(2), Charsets.UTF_8)
                tmp.delete()
            }
            cachedSnapshot = snapshot
            cachedFilePath = file.absolutePath
            cachedFileMtime = file.lastModified()
            lastDiskStatMs = System.currentTimeMillis()
            dataVersion++
            true
        } catch (t: Throwable) {
            DxLog.e(TAG, "Failed saving personal_hub.json: ${t.message}", t)
            false
        }
    }

    fun update(context: Context, transform: (Snapshot) -> Snapshot): Snapshot = synchronized(lock) {
        val next = transform(load(context))
        save(context, next)
        next
    }

    fun addOrUpdateNote(context: Context, content: String, tag: String = "", editId: String? = null, pinned: Boolean = false): Snapshot {
        val clean = content.trim()
        if (clean.isEmpty()) return load(context)
        val now = System.currentTimeMillis()
        return update(context) { snap ->
            val list = snap.notes.toMutableList()
            val idx = if (editId != null) list.indexOfFirst { it.id == editId } else -1
            if (idx >= 0) {
                val old = list[idx]
                list[idx] = old.copy(content = clean, tag = tag.trim(), pinned = pinned, updatedAt = now)
            } else {
                list.add(0, QuickNote(id = newId(), content = clean, tag = tag.trim(), pinned = pinned, createdAt = now, updatedAt = now))
            }
            snap.copy(notes = sortNotes(list))
        }
    }

    fun toggleNotePin(context: Context, id: String): Snapshot = update(context) { snap ->
        val next = snap.notes.map { if (it.id == id) it.copy(pinned = !it.pinned) else it }
        snap.copy(notes = sortNotes(next))
    }

    fun deleteNote(context: Context, id: String): Snapshot = update(context) { snap ->
        snap.copy(notes = snap.notes.filterNot { it.id == id })
    }

    fun addOrUpdateAnniversary(context: Context, item: AnniversaryItem): Snapshot = update(context) { snap ->
        val list = snap.anniversaries.toMutableList()
        val idx = list.indexOfFirst { it.id == item.id }
        if (idx >= 0) list[idx] = item else list.add(0, item)
        snap.copy(anniversaries = list)
    }

    fun deleteAnniversary(context: Context, id: String): Snapshot = update(context) { snap ->
        snap.copy(anniversaries = snap.anniversaries.filterNot { it.id == id })
    }

    fun addOrUpdateCourse(context: Context, course: CourseItem): Snapshot = update(context) { snap ->
        val list = snap.courses.toMutableList()
        val idx = list.indexOfFirst { it.id == course.id }
        if (idx >= 0) list[idx] = course else list.add(course)
        snap.copy(courses = list)
    }

    fun deleteCourse(context: Context, id: String): Snapshot = update(context) { snap ->
        snap.copy(courses = snap.courses.filterNot { it.id == id })
    }

    fun replaceSchedule(context: Context, courses: List<CourseItem>, meta: TimetableMeta?): Snapshot = update(context) { snap ->
        snap.copy(
            courses = courses,
            timetableMeta = meta ?: snap.timetableMeta
        )
    }

    fun updateTimetableMeta(context: Context, meta: TimetableMeta): Snapshot = update(context) { snap ->
        snap.copy(timetableMeta = meta)
    }

    fun addOrMergePickupCode(
        context: Context,
        code: String,
        station: String,
        carrier: String = "快递",
        source: String = "manual",
        rawText: String = ""
    ): Pair<Snapshot, Boolean> {
        val cleanCode = code.trim().uppercase()
        if (cleanCode.isEmpty()) return load(context) to false
        val cleanStation = station.trim().ifBlank { "${carrier}驿站" }
        var added = false
        val next = update(context) { snap ->
            val dup = snap.pickups.any {
                it.code.equals(cleanCode, ignoreCase = true) && it.station == cleanStation && !it.pickedUp
            }
            if (dup) {
                snap
            } else {
                added = true
                val list = snap.pickups.toMutableList()
                list.add(
                    0,
                    PickupCodeItem(
                        id = newId(),
                        code = cleanCode,
                        station = cleanStation,
                        carrier = carrier.trim().ifBlank { "快递" },
                        source = source,
                        rawText = rawText.take(120),
                        pickedUp = false,
                        createdAt = System.currentTimeMillis()
                    )
                )
                snap.copy(pickups = list.take(80))
            }
        }
        return next to added
    }

    fun togglePickupPicked(context: Context, id: String): Snapshot = update(context) { snap ->
        snap.copy(pickups = snap.pickups.map { if (it.id == id) it.copy(pickedUp = !it.pickedUp) else it })
    }

    fun deletePickupCode(context: Context, id: String): Snapshot = update(context) { snap ->
        snap.copy(pickups = snap.pickups.filterNot { it.id == id })
    }

    fun clearPickedUpCodes(context: Context): Snapshot = update(context) { snap ->
        snap.copy(pickups = snap.pickups.filterNot { it.pickedUp })
    }

    fun newId(): String = UUID.randomUUID().toString().substring(0, 12)

    fun sortNotes(notes: List<QuickNote>): List<QuickNote> =
        notes.sortedWith(compareByDescending<QuickNote> { it.pinned }.thenByDescending { it.updatedAt })

    fun parseIsoDateToEpochDay(iso: String): Long? {
        val parts = iso.trim().split("-", "/", ".")
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        if (y !in 1900..2100 || m !in 1..12 || d !in 1..31) return null
        return ChineseLunarCalendar.solarToEpochDay(y, m, d)
    }

    fun formatEpochDayIso(epochDay: Long): String {
        val (y, m, d) = ChineseLunarCalendar.epochDayToSolar(epochDay)
        return String.format(Locale.US, "%04d-%02d-%02d", y, m, d)
    }

    fun defaultMondayIso(todayEpochDay: Long = ChineseLunarCalendar.todayEpochDay()): String {
        val dow = dayOfWeekMon1Sun7(todayEpochDay)
        return formatEpochDayIso(todayEpochDay - (dow - 1))
    }

    fun dayOfWeekMon1Sun7(epochDay: Long): Int {
        val mod = ((epochDay + 3) % 7 + 7) % 7
        return mod.toInt() + 1
    }

    fun dayOfWeekShortLabel(dayOfWeek: Int): String = when (dayOfWeek) {
        1 -> "周一"
        2 -> "周二"
        3 -> "周三"
        4 -> "周四"
        5 -> "周五"
        6 -> "周六"
        7 -> "周日"
        else -> "周一"
    }

    fun computeAnniversaryDisplay(
        item: AnniversaryItem,
        todayEpochDay: Long = ChineseLunarCalendar.todayEpochDay()
    ): AnniversaryDisplay {
        if (item.isLunar) {
            val nextEd = ChineseLunarCalendar.nextYearlyLunarEpochDay(item.lunarMonth, item.lunarDay, todayEpochDay)
            val delta = (nextEd - todayEpochDay).toInt()
            val solarNext = formatEpochDayIso(nextEd)
            val lunarText = ChineseLunarCalendar.formatLunarLabel(item.lunarMonth, item.lunarDay)
            return when {
                delta == 0 -> AnniversaryDisplay(0, isCountdown = true, isToday = true, prefixLabel = "就是今天", dateSubLabel = "$lunarText · $solarNext")
                else -> AnniversaryDisplay(delta, isCountdown = true, isToday = false, prefixLabel = "还有", dateSubLabel = "$lunarText · $solarNext")
            }
        }

        val targetEd = parseIsoDateToEpochDay(item.targetDateIso) ?: todayEpochDay
        if (item.repeatYearly) {
            val (_, tm, td) = ChineseLunarCalendar.epochDayToSolar(targetEd)
            val (cy, _, _) = ChineseLunarCalendar.epochDayToSolar(todayEpochDay)
            var nextEd = ChineseLunarCalendar.solarToEpochDay(cy, tm, td.coerceAtMost(daysInSolarMonth(cy, tm)))
            if (nextEd < todayEpochDay) {
                nextEd = ChineseLunarCalendar.solarToEpochDay(cy + 1, tm, td.coerceAtMost(daysInSolarMonth(cy + 1, tm)))
            }
            val delta = (nextEd - todayEpochDay).toInt()
            val sub = "${formatEpochDayIso(nextEd)} · 每年"
            return if (delta == 0) {
                AnniversaryDisplay(0, isCountdown = true, isToday = true, prefixLabel = "就是今天", dateSubLabel = sub)
            } else {
                AnniversaryDisplay(delta, isCountdown = true, isToday = false, prefixLabel = "还有", dateSubLabel = sub)
            }
        }

        val delta = (targetEd - todayEpochDay).toInt()
        return when {
            delta == 0 -> AnniversaryDisplay(0, isCountdown = true, isToday = true, prefixLabel = "就是今天", dateSubLabel = item.targetDateIso)
            delta > 0 -> AnniversaryDisplay(delta, isCountdown = true, isToday = false, prefixLabel = "还有", dateSubLabel = item.targetDateIso)
            else -> AnniversaryDisplay(-delta, isCountdown = false, isToday = false, prefixLabel = "已过", dateSubLabel = item.targetDateIso)
        }
    }

    private fun daysInSolarMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) 29 else 28
        else -> 30
    }

    fun computeSemesterWeek(
        meta: TimetableMeta,
        todayEpochDay: Long = ChineseLunarCalendar.todayEpochDay()
    ): Int {
        val startEd = parseIsoDateToEpochDay(meta.semesterStartIso) ?: return 1

        val startDow = dayOfWeekMon1Sun7(startEd)
        val mondayEd = startEd - (startDow - 1)
        val diff = todayEpochDay - mondayEd
        if (diff < 0) return 1
        return ((diff / 7L).toInt() + 1).coerceIn(1, meta.totalWeeks.coerceAtLeast(1))
    }

    fun isCourseActiveInWeek(course: CourseItem, week: Int): Boolean {
        if (week < course.startWeek || week > course.endWeek) return false
        return when (course.weekType) {
            1 -> week % 2 == 1
            2 -> week % 2 == 0
            else -> true
        }
    }

    fun coursesForDay(courses: List<CourseItem>, dayOfWeek: Int, week: Int): List<CourseItem> =
        courses.filter { it.dayOfWeek == dayOfWeek && isCourseActiveInWeek(it, week) }
            .sortedBy { it.startNode }

    fun nodeTimeRange(course: CourseItem, nodeTimes: List<Pair<String, String>> = DEFAULT_NODE_TIMES): Pair<String, String> {
        val list = if (nodeTimes.isNotEmpty()) nodeTimes else DEFAULT_NODE_TIMES
        val startIdx = (course.startNode - 1).coerceIn(0, list.lastIndex)
        val endIdx = (course.startNode + course.step - 2).coerceIn(startIdx, list.lastIndex)
        return list[startIdx].first to list[endIdx].second
    }

    fun parseClockToMinutes(hhmm: String): Int {
        val parts = hhmm.trim().split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: 8
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return h * 60 + m
    }

    fun currentMinutesOfDay(): Int {
        val cal = Calendar.getInstance()
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    fun findLiveOrNextCourse(
        todayCourses: List<CourseItem>,
        nodeTimes: List<Pair<String, String>> = DEFAULT_NODE_TIMES,
        nowMinutes: Int = currentMinutesOfDay()
    ): LiveCourseStatus {
        if (todayCourses.isEmpty()) {
            return LiveCourseStatus(0, null, "", "今日无课")
        }
        for (c in todayCourses.sortedBy { it.startNode }) {
            val (sStr, eStr) = nodeTimeRange(c, nodeTimes)
            val sMin = parseClockToMinutes(sStr)
            val eMin = parseClockToMinutes(eStr)
            if (nowMinutes in sMin..eMin) {
                val left = (eMin - nowMinutes).coerceAtLeast(1)
                return LiveCourseStatus(1, c, "$sStr–$eStr", "上课中 · 余 ${left}分")
            }
            if (nowMinutes < sMin) {
                val wait = sMin - nowMinutes
                val waitStr = if (wait >= 60) "${wait / 60}小时${wait % 60}分后" else "${wait}分钟后"
                return LiveCourseStatus(2, c, "$sStr–$eStr", "下一节 · $waitStr")
            }
        }
        return LiveCourseStatus(0, null, "", "今日课程已结束")
    }

    fun toJson(snap: Snapshot): JSONObject {
        val notesArr = JSONArray()
        for (n in snap.notes) {
            notesArr.put(
                JSONObject()
                    .put("id", n.id)
                    .put("content", n.content)
                    .put("tag", n.tag)
                    .put("pinned", n.pinned)
                    .put("createdAt", n.createdAt)
                    .put("updatedAt", n.updatedAt)
            )
        }
        val annArr = JSONArray()
        for (a in snap.anniversaries) {
            annArr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("title", a.title)
                    .put("targetDateIso", a.targetDateIso)
                    .put("isLunar", a.isLunar)
                    .put("lunarMonth", a.lunarMonth)
                    .put("lunarDay", a.lunarDay)
                    .put("repeatYearly", a.repeatYearly)
                    .put("pinned", a.pinned)
                    .put("createdAt", a.createdAt)
            )
        }
        val courseArr = JSONArray()
        for (c in snap.courses) {
            courseArr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("name", c.name)
                    .put("room", c.room)
                    .put("teacher", c.teacher)
                    .put("dayOfWeek", c.dayOfWeek)
                    .put("startNode", c.startNode)
                    .put("step", c.step)
                    .put("startWeek", c.startWeek)
                    .put("endWeek", c.endWeek)
                    .put("weekType", c.weekType)
                    .put("accentIndex", c.accentIndex)
            )
        }
        val timesArr = JSONArray()
        for ((s, e) in snap.timetableMeta.nodeTimes) {
            timesArr.put(JSONObject().put("s", s).put("e", e))
        }
        val pickupsArr = JSONArray()
        for (p in snap.pickups) {
            pickupsArr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("code", p.code)
                    .put("station", p.station)
                    .put("carrier", p.carrier)
                    .put("source", p.source)
                    .put("rawText", p.rawText)
                    .put("pickedUp", p.pickedUp)
                    .put("createdAt", p.createdAt)
            )
        }
        val metaObj = JSONObject()
            .put("semesterName", snap.timetableMeta.semesterName)
            .put("semesterStartIso", snap.timetableMeta.semesterStartIso)
            .put("totalWeeks", snap.timetableMeta.totalWeeks)
            .put("nodeTimes", timesArr)
        return JSONObject()
            .put("schema", 1)
            .put("notes", notesArr)
            .put("anniversaries", annArr)
            .put("courses", courseArr)
            .put("pickups", pickupsArr)
            .put("timetableMeta", metaObj)
    }

    fun candidateCompanionPackages(): List<String> =
        listOf(DxConstants.MODULE_PACKAGE, "io.github.fllbyx.dxwechat").distinct()

    fun resolveCompanionLaunchIntent(context: Context): Intent? {
        val pm = context.packageManager
        for (pkg in candidateCompanionPackages()) {
            try {
                pm.getLaunchIntentForPackage(pkg)?.let { return it }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun candidateBridgeUris(): List<Pair<String, Uri>> =
        candidateCompanionPackages().map { pkg -> pkg to Uri.parse("content://$pkg.hub_bridge") }

    internal enum class BridgeApplyOutcome {

        APPLIED,

        DUPLICATE_NOOP,

        FAILED
    }

    fun applyBridgeDeltaJson(context: Context, jsonStr: String): Boolean =
        applyBridgeDeltaJsonDetailed(context, jsonStr) == BridgeApplyOutcome.APPLIED

    internal fun applyBridgeDeltaJsonDetailed(context: Context, jsonStr: String): BridgeApplyOutcome {
        if (jsonStr.isBlank()) return BridgeApplyOutcome.FAILED
        return try {
            val root = JSONObject(jsonStr)
            val events = root.optJSONArray("events")
            val list = ArrayList<JSONObject>(4)
            if (events != null) {
                for (i in 0 until events.length()) {
                    events.optJSONObject(i)?.let { list.add(it) }
                }
            } else {
                list.add(root)
            }
            if (list.isEmpty()) return BridgeApplyOutcome.FAILED
            var cur = load(context, forceDiskCheck = true)
            var changed = false
            var recognizedEvents = 0
            for (ev in list) {
                when (ev.optString("type", "")) {
                    "schedule" -> {
                        val parsed = fromJson(ev)
                        if (parsed.courses.isNotEmpty()) {
                            recognizedEvents++
                            cur = cur.copy(
                                courses = parsed.courses,
                                timetableMeta = if (ev.has("timetableMeta")) parsed.timetableMeta else cur.timetableMeta
                            )
                            changed = true
                        }
                    }
                    "pickup" -> {
                        val itemObj = ev.optJSONObject("item") ?: continue
                        val code = itemObj.optString("code", "").trim()
                        if (code.isEmpty()) continue
                        recognizedEvents++
                        val station = itemObj.optString("station", "快递驿站")
                        val carrier = itemObj.optString("carrier", "快递")
                        val dup = cur.pickups.any {
                            !it.pickedUp && it.code.equals(code, ignoreCase = true) && it.station == station
                        }
                        if (!dup) {
                            val item = PickupCodeItem(
                                id = itemObj.optString("id", newId()),
                                code = code,
                                station = station,
                                carrier = carrier,
                                source = itemObj.optString("source", "notification"),
                                rawText = itemObj.optString("rawText", ""),
                                pickedUp = false,
                                createdAt = itemObj.optLong("createdAt", System.currentTimeMillis())
                            )
                            cur = cur.copy(pickups = (listOf(item) + cur.pickups).take(80))
                            changed = true
                        }
                    }
                }
            }
            if (recognizedEvents == 0) {
                DxLog.w(TAG, "applyBridgeDeltaJsonDetailed: payload contained 0 recognized events; preserving queue")
                return BridgeApplyOutcome.FAILED
            }
            if (changed) {
                val persisted = save(context, cur)
                if (!persisted) {
                    DxLog.w(TAG, "applyBridgeDeltaJsonDetailed: local save() failed; preserving queue for retry")
                    return BridgeApplyOutcome.FAILED
                }
                BridgeApplyOutcome.APPLIED
            } else {
                BridgeApplyOutcome.DUPLICATE_NOOP
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "applyBridgeDeltaJsonDetailed failed: ${t.message}")
            BridgeApplyOutcome.FAILED
        }
    }

    data class LsposedBridgeStatus(
        val available: Boolean = false,
        val smsGranted: Boolean = false,
        val smsEnabled: Boolean = true,
        val notifGranted: Boolean = false,
        val notifConnected: Boolean = false,
        val notifEnabled: Boolean = true,
        val sensitiveBlocked: Boolean = false,
        val pendingCount: Int = 0
    )

    fun queryLsposedPickupStatus(context: Context): LsposedBridgeStatus {
        for ((_, uri) in candidateBridgeUris()) {
            try {
                val res = context.contentResolver.call(uri, "status", null, null) ?: continue
                return LsposedBridgeStatus(
                    available = true,
                    smsGranted = res.getBoolean("smsGranted", false),
                    smsEnabled = res.getBoolean("smsEnabled", true),
                    notifGranted = res.getBoolean("notifGranted", false),
                    notifConnected = res.getBoolean("notifConnected", false),
                    notifEnabled = res.getBoolean("notifEnabled", true),
                    sensitiveBlocked = res.getBoolean("sensitiveBlocked", false),
                    pendingCount = res.getInt("pendingCount", 0)
                )
            } catch (_: Throwable) {
            }
        }
        return LsposedBridgeStatus(available = false)
    }

    fun triggerLsposedSmsScan(context: Context): Pair<Boolean, Int> {
        for ((pkg, uri) in candidateBridgeUris()) {
            try {
                val res = context.contentResolver.call(uri, "scan_sms", null, null) ?: continue
                val added = res.getInt("added", 0)
                val seq = res.getLong("seq", 0L)
                val json = res.getString("json").orEmpty()
                var applied = false
                if (seq > 0L && json.isNotBlank()) {
                    val outcome = applyBridgeDeltaJsonDetailed(context, json)
                    if (outcome == BridgeApplyOutcome.APPLIED || outcome == BridgeApplyOutcome.DUPLICATE_NOOP) {
                        applied = outcome == BridgeApplyOutcome.APPLIED
                        try {
                            context.contentResolver.call(uri, "ack", seq.toString(), Bundle().apply { putLong("seq", seq) })
                        } catch (ackErr: Throwable) {
                            DxLog.w(TAG, "Bridge ACK after scan_sms failed for $pkg (seq=$seq): ${ackErr.message}")
                        }
                    } else {
                        DxLog.w(TAG, "Skipping bridge ACK after scan_sms for $pkg (seq=$seq): local parse/persist failed")
                    }
                }
                return true to if (added > 0) added else if (applied) 1 else 0
            } catch (_: Throwable) {
            }
        }
        return false to 0
    }

    fun pullPendingFromDxAppProvider(context: Context): Boolean {
        var anyApplied = false
        val stateDir = resolveStoreFile(context).parentFile

        try {
            val toggleFile = if (stateDir != null) File(stateDir, "zygisk_hub_toggles.prop") else null
            if (toggleFile != null && toggleFile.isFile && toggleFile.length() > 0L) {
                val cfg = com.example.dx.infra.DxConfig.fromContext(context)
                for (rawLine in toggleFile.readLines(Charsets.UTF_8)) {
                    val eq = rawLine.indexOf('=')
                    if (eq <= 0) continue
                    val k = rawLine.substring(0, eq).trim()
                    val v = rawLine.substring(eq + 1).trim() == "1"
                    when (k) {
                        "SCHEDULE_ENABLED" -> {
                            cfg.setMeHubScheduleEnabled(v)
                            if (v) cfg.setMeHubEnabled(true)
                        }
                        "PICKUP_AUTO_ENABLED" -> {
                            cfg.setMeHubPickupEnabled(v)
                            cfg.setPickupAutoWeChatScanEnabled(v)
                            if (v) cfg.setMeHubEnabled(true)
                        }
                    }
                }
                toggleFile.delete()
                anyApplied = true
            }
        } catch (_: Throwable) {
        }

        try {
            val schedFile = if (stateDir != null) File(stateDir, "zygisk_schedule_inbox.json") else null
            if (schedFile != null && schedFile.isFile && schedFile.length() > 0L) {
                val raw = schedFile.readText(Charsets.UTF_8)
                val curMeta = load(context, forceDiskCheck = true).timetableMeta
                val parsedRes = ScheduleImportParser.parseAuto(raw, curMeta)
                if (parsedRes.courses.isNotEmpty()) {
                    val nextSnap = load(context, forceDiskCheck = true).copy(
                        courses = parsedRes.courses,
                        timetableMeta = parsedRes.meta ?: curMeta
                    )
                    if (save(context, nextSnap)) {
                        val cfg = com.example.dx.infra.DxConfig.fromContext(context)
                        cfg.setMeHubEnabled(true)
                        cfg.setMeHubScheduleEnabled(true)
                        DxLog.i(TAG, "Ingested ${parsedRes.courses.size} courses from Zygisk WebUI schedule inbox")
                        schedFile.delete()
                        anyApplied = true
                    } else {
                        DxLog.w(TAG, "Preserving zygisk_schedule_inbox.json because local save() failed")
                    }
                } else {
                    DxLog.w(TAG, "Skipping delete of zygisk_schedule_inbox.json: 0 courses parsed")
                }
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "Failed ingesting zygisk_schedule_inbox.json: ${t.message}")
        }

        try {
            val inboxFile = if (stateDir != null) File(stateDir, "zygisk_pickup_inbox.tsv") else null
            if (inboxFile != null && inboxFile.isFile && inboxFile.length() > 0L) {
                val lines = inboxFile.readLines(Charsets.UTF_8)
                var addedCount = 0
                for (line in lines) {
                    val parts = line.trim().split("|")
                    val code = parts.getOrNull(0)?.trim().orEmpty()
                    val station = parts.getOrNull(1)?.trim().orEmpty().ifBlank { "快递驿站" }
                    val carrier = parts.getOrNull(2)?.trim().orEmpty().ifBlank { "快递" }
                    if (code.isNotEmpty()) {
                        val (_, added) = addOrMergePickupCode(context, code, station, carrier = carrier, source = "zygisk_sms")
                        if (added) addedCount++
                    }
                }
                inboxFile.delete()
                if (addedCount > 0) {
                    DxLog.i(TAG, "Ingested $addedCount pickup code(s) from Zygisk WebUI inbox")
                    anyApplied = true
                }
            }
        } catch (_: Throwable) {
        }

        for ((pkg, uri) in candidateBridgeUris()) {
            try {
                val res = context.contentResolver.call(uri, "read_pending", null, null) ?: continue
                val seq = res.getLong("seq", 0L)
                val json = res.getString("json").orEmpty()
                if (seq > 0L && json.isNotBlank()) {
                    val outcome = applyBridgeDeltaJsonDetailed(context, json)
                    if (outcome == BridgeApplyOutcome.APPLIED || outcome == BridgeApplyOutcome.DUPLICATE_NOOP) {
                        try {
                            context.contentResolver.call(uri, "ack", seq.toString(), Bundle().apply { putLong("seq", seq) })
                        } catch (ackErr: Throwable) {
                            DxLog.w(TAG, "Bridge ACK failed for $pkg (seq=$seq): ${ackErr.message}")
                        }
                        if (outcome == BridgeApplyOutcome.APPLIED) {
                            DxLog.i(TAG, "Pulled pending hub sync from $pkg provider (seq=$seq)")
                            anyApplied = true
                        }
                    } else {
                        DxLog.w(TAG, "Skipping bridge ACK for $pkg (seq=$seq): parse or local persist failed; keeping queue item for retry")
                    }
                }
                break
            } catch (_: Throwable) {
            }
        }
        return anyApplied
    }

    fun fromJson(obj: JSONObject): Snapshot {
        val notes = ArrayList<QuickNote>()
        val notesArr = obj.optJSONArray("notes")
        if (notesArr != null) {
            for (i in 0 until notesArr.length()) {
                val o = notesArr.optJSONObject(i) ?: continue
                val content = o.optString("content", "").trim()
                if (content.isEmpty()) continue
                notes.add(
                    QuickNote(
                        id = o.optString("id", newId()),
                        content = content,
                        tag = o.optString("tag", ""),
                        pinned = o.optBoolean("pinned", false),
                        createdAt = o.optLong("createdAt", 0L),
                        updatedAt = o.optLong("updatedAt", 0L)
                    )
                )
            }
        }
        val anns = ArrayList<AnniversaryItem>()
        val annArr = obj.optJSONArray("anniversaries")
        if (annArr != null) {
            for (i in 0 until annArr.length()) {
                val o = annArr.optJSONObject(i) ?: continue
                val title = o.optString("title", "").trim()
                if (title.isEmpty()) continue
                anns.add(
                    AnniversaryItem(
                        id = o.optString("id", newId()),
                        title = title,
                        targetDateIso = o.optString("targetDateIso", ""),
                        isLunar = o.optBoolean("isLunar", false),
                        lunarMonth = o.optInt("lunarMonth", 1).coerceIn(1, 12),
                        lunarDay = o.optInt("lunarDay", 1).coerceIn(1, 30),
                        repeatYearly = o.optBoolean("repeatYearly", false),
                        pinned = o.optBoolean("pinned", false),
                        createdAt = o.optLong("createdAt", 0L)
                    )
                )
            }
        }
        val courses = ArrayList<CourseItem>()
        val courseArr = obj.optJSONArray("courses")
        if (courseArr != null) {
            for (i in 0 until courseArr.length()) {
                val o = courseArr.optJSONObject(i) ?: continue
                val name = o.optString("name", "").trim()
                if (name.isEmpty()) continue
                courses.add(
                    CourseItem(
                        id = o.optString("id", newId()),
                        name = name,
                        room = o.optString("room", ""),
                        teacher = o.optString("teacher", ""),
                        dayOfWeek = o.optInt("dayOfWeek", 1).coerceIn(1, 7),
                        startNode = o.optInt("startNode", 1).coerceIn(1, 14),
                        step = o.optInt("step", 2).coerceIn(1, 8),
                        startWeek = o.optInt("startWeek", 1).coerceIn(1, 30),
                        endWeek = o.optInt("endWeek", 20).coerceIn(1, 30),
                        weekType = o.optInt("weekType", 0).coerceIn(0, 2),
                        accentIndex = o.optInt("accentIndex", 0)
                    )
                )
            }
        }
        val metaObj = obj.optJSONObject("timetableMeta")
        val meta = if (metaObj != null) {
            val times = ArrayList<Pair<String, String>>()
            val tArr = metaObj.optJSONArray("nodeTimes")
            if (tArr != null) {
                for (i in 0 until tArr.length()) {
                    val t = tArr.optJSONObject(i) ?: continue
                    val s = t.optString("s", "")
                    val e = t.optString("e", "")
                    if (s.isNotEmpty() && e.isNotEmpty()) times.add(s to e)
                }
            }
            TimetableMeta(
                semesterName = metaObj.optString("semesterName", "本学期课表"),
                semesterStartIso = metaObj.optString("semesterStartIso", defaultMondayIso()),
                totalWeeks = metaObj.optInt("totalWeeks", 20).coerceIn(1, 30),
                nodeTimes = if (times.size >= 4) times else DEFAULT_NODE_TIMES
            )
        } else {
            TimetableMeta()
        }
        val pickups = ArrayList<PickupCodeItem>()
        val pickupsArr = obj.optJSONArray("pickups")
        if (pickupsArr != null) {
            for (i in 0 until pickupsArr.length()) {
                val o = pickupsArr.optJSONObject(i) ?: continue
                val code = o.optString("code", "").trim()
                if (code.isEmpty()) continue
                pickups.add(
                    PickupCodeItem(
                        id = o.optString("id", newId()),
                        code = code,
                        station = o.optString("station", "快递驿站"),
                        carrier = o.optString("carrier", "快递"),
                        source = o.optString("source", "manual"),
                        rawText = o.optString("rawText", ""),
                        pickedUp = o.optBoolean("pickedUp", false),
                        createdAt = o.optLong("createdAt", 0L)
                    )
                )
            }
        }
        return Snapshot(
            notes = sortNotes(notes),
            anniversaries = anns,
            courses = courses,
            timetableMeta = meta,
            pickups = pickups.sortedWith(compareBy<PickupCodeItem> { it.pickedUp }.thenByDescending { it.createdAt })
        )
    }
}
