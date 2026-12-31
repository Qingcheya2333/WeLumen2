package com.example.dx.feature.personal

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

object ScheduleImportParser {

    data class ImportResult(
        val format: String,
        val courses: List<PersonalDataStore.CourseItem>,
        val meta: PersonalDataStore.TimetableMeta?,
        val message: String
    )

    fun parseAuto(rawText: String, fallbackMeta: PersonalDataStore.TimetableMeta = PersonalDataStore.TimetableMeta()): ImportResult {
        val text = rawText.trim().removePrefix("\uFEFF")
        if (text.isEmpty()) {
            return ImportResult("empty", emptyList(), null, "文件内容为空")
        }
        if (text.contains("BEGIN:VCALENDAR") || text.contains("BEGIN:VEVENT")) {
            return parseIcs(text, fallbackMeta)
        }
        val nonEmptyLines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (nonEmptyLines.size >= 5 && nonEmptyLines[3].startsWith("[") && nonEmptyLines[4].startsWith("[")) {
            val wakeup = parseWakeUp(nonEmptyLines, fallbackMeta)
            if (wakeup.courses.isNotEmpty()) return wakeup
        }
        if (text.startsWith("{")) {
            val dxJson = parseDxJson(text, fallbackMeta)
            if (dxJson.courses.isNotEmpty()) return dxJson
        }
        return ImportResult("unknown", emptyList(), null, "未识别的课表格式，支持 .wakeup_schedule、.ics 与 DX JSON")
    }

    internal fun parseWakeUp(
        lines: List<String>,
        fallbackMeta: PersonalDataStore.TimetableMeta
    ): ImportResult {
        return try {
            val timeNodes = ArrayList<Pair<Int, Pair<String, String>>>()
            val line1 = JSONArray(lines[1])
            for (i in 0 until line1.length()) {
                val o = line1.optJSONObject(i) ?: continue
                val node = o.optInt("node", i + 1)
                val s = o.optString("startTime", "")
                val e = o.optString("endTime", "")
                if (s.contains(":") && e.contains(":")) {
                    timeNodes.add(node to (s to e))
                }
            }
            val sortedTimes = timeNodes.sortedBy { it.first }.map { it.second }

            val tableObj = JSONObject(lines[2])
            val tableName = tableObj.optString("tableName", "").ifBlank { fallbackMeta.semesterName }
            val startDate = normalizeDateIso(tableObj.optString("startDate", "")) ?: fallbackMeta.semesterStartIso
            val maxWeek = tableObj.optInt("maxWeek", fallbackMeta.totalWeeks).coerceIn(1, 30)

            val meta = PersonalDataStore.TimetableMeta(
                semesterName = tableName,
                semesterStartIso = startDate,
                totalWeeks = maxWeek,
                nodeTimes = if (sortedTimes.size >= 4) sortedTimes else fallbackMeta.nodeTimes
            )

            val baseById = HashMap<Int, Pair<String, Int>>()
            val baseArr = JSONArray(lines[3])
            for (i in 0 until baseArr.length()) {
                val o = baseArr.optJSONObject(i) ?: continue
                val id = o.optInt("id", i)
                val name = o.optString("courseName", "").trim()
                if (name.isNotEmpty()) {
                    baseById[id] = name to (i % 6)
                }
            }

            val courses = ArrayList<PersonalDataStore.CourseItem>()
            val detailArr = JSONArray(lines[4])
            for (i in 0 until detailArr.length()) {
                val o = detailArr.optJSONObject(i) ?: continue
                val id = o.optInt("id", -1)
                val base = baseById[id] ?: continue
                val day = o.optInt("day", 1).coerceIn(1, 7)
                val startNode = o.optInt("startNode", 1).coerceIn(1, 14)
                val step = o.optInt("step", 2).coerceIn(1, 8)
                val startWeek = o.optInt("startWeek", 1).coerceIn(1, maxWeek)
                val endWeek = o.optInt("endWeek", maxWeek).coerceIn(startWeek, maxWeek)
                val weekType = o.optInt("type", 0).coerceIn(0, 2)
                courses.add(
                    PersonalDataStore.CourseItem(
                        id = "wk_${id}_${i}",
                        name = base.first,
                        room = o.optString("room", "").trim(),
                        teacher = o.optString("teacher", "").trim(),
                        dayOfWeek = day,
                        startNode = startNode,
                        step = step,
                        startWeek = startWeek,
                        endWeek = endWeek,
                        weekType = weekType,
                        accentIndex = base.second
                    )
                )
            }
            ImportResult(
                format = "wakeup_schedule",
                courses = courses,
                meta = meta,
                message = "已从 WakeUp 课表导入 ${courses.size} 节课程（$tableName）"
            )
        } catch (t: Throwable) {
            ImportResult("wakeup_error", emptyList(), null, "WakeUp 文件解析失败：${t.message}")
        }
    }

    internal fun parseIcs(
        rawText: String,
        fallbackMeta: PersonalDataStore.TimetableMeta
    ): ImportResult {
        return try {

            val unfolded = rawText.replace("\r\n", "\n")
                .replace(Regex("\n[ \t]"), "")
            val lines = unfolded.lines()

            data class RawEvent(
                val summary: String,
                val location: String,
                val description: String,
                val epochDay: Long,
                val startMin: Int,
                val endMin: Int,
                val rrule: String
            )

            val events = ArrayList<RawEvent>()
            var inEvent = false
            var summary = ""
            var location = ""
            var desc = ""
            var dtStart = ""
            var dtEnd = ""
            var rrule = ""

            for (rawLine in lines) {
                val line = rawLine.trim()
                when {
                    line == "BEGIN:VEVENT" -> {
                        inEvent = true
                        summary = ""; location = ""; desc = ""; dtStart = ""; dtEnd = ""; rrule = ""
                    }
                    line == "END:VEVENT" -> {
                        inEvent = false
                        val parsedStart = parseIcsDateTime(dtStart)
                        if (summary.isNotBlank() && parsedStart != null) {
                            val parsedEnd = parseIcsDateTime(dtEnd)
                            val endMin = parsedEnd?.second?.takeIf { it > parsedStart.second } ?: (parsedStart.second + 90)
                            events.add(
                                RawEvent(
                                    summary = unescapeIcs(summary),
                                    location = unescapeIcs(location),
                                    description = unescapeIcs(desc),
                                    epochDay = parsedStart.first,
                                    startMin = parsedStart.second,
                                    endMin = endMin,
                                    rrule = rrule
                                )
                            )
                        }
                    }
                    inEvent -> {
                        val colonIdx = line.indexOf(':')
                        if (colonIdx > 0) {
                            val key = line.substring(0, colonIdx).substringBefore(';').uppercase(Locale.US)
                            val value = line.substring(colonIdx + 1).trim()
                            when (key) {
                                "SUMMARY" -> summary = value
                                "LOCATION" -> location = value
                                "DESCRIPTION" -> desc = value
                                "DTSTART" -> dtStart = value
                                "DTEND" -> dtEnd = value
                                "RRULE" -> rrule = value
                            }
                        }
                    }
                }
            }

            if (events.isEmpty()) {
                return ImportResult("ics", emptyList(), null, "ICS 文件中未找到有效课程日程")
            }

            val minEpochDay = events.minOf { it.epochDay }
            val startMonday = minEpochDay - (PersonalDataStore.dayOfWeekMon1Sun7(minEpochDay) - 1)
            val nodeTimes = fallbackMeta.nodeTimes.ifEmpty { PersonalDataStore.DEFAULT_NODE_TIMES }

            data class SlotKey(val name: String, val room: String, val teacher: String, val dow: Int, val startNode: Int, val step: Int)
            val slotWeeks = LinkedHashMap<SlotKey, MutableSet<Int>>()
            val colorMap = HashMap<String, Int>()

            for (ev in events) {
                val dow = PersonalDataStore.dayOfWeekMon1Sun7(ev.epochDay)
                val (startNode, step) = mapMinutesToNodes(ev.startMin, ev.endMin, nodeTimes)
                val firstWeek = (((ev.epochDay - startMonday) / 7L).toInt() + 1).coerceIn(1, 30)
                val teacher = extractTeacherHint(ev.description)
                val key = SlotKey(ev.summary, ev.location, teacher, dow, startNode, step)
                val weeks = slotWeeks.getOrPut(key) { LinkedHashSet() }
                weeks.add(firstWeek)

                if (ev.rrule.contains("FREQ=WEEKLY", ignoreCase = true)) {
                    val interval = extractRRuleInt(ev.rrule, "INTERVAL") ?: 1
                    val count = extractRRuleInt(ev.rrule, "COUNT")
                    val untilStr = extractRRuleStr(ev.rrule, "UNTIL")
                    val untilEd = untilStr?.let { parseIcsDateTime(it)?.first }
                    val limitCount = when {
                        count != null -> count.coerceIn(1, 30)
                        untilEd != null -> (((untilEd - ev.epochDay) / (7L * interval)).toInt() + 1).coerceIn(1, 30)
                        else -> 16
                    }
                    for (k in 0 until limitCount) {
                        val w = firstWeek + k * interval
                        if (w in 1..30) weeks.add(w)
                    }
                }
            }

            val courses = ArrayList<PersonalDataStore.CourseItem>()
            var maxSeenWeek = 16
            var idx = 0
            for ((key, weeks) in slotWeeks) {
                val sortedW = weeks.sorted()
                val sw = sortedW.first().coerceIn(1, 30)
                val ew = sortedW.last().coerceIn(sw, 30)
                if (ew > maxSeenWeek) maxSeenWeek = ew
                val allOdd = sortedW.size >= 2 && sortedW.all { it % 2 == 1 }
                val allEven = sortedW.size >= 2 && sortedW.all { it % 2 == 0 }
                val weekType = when {
                    allOdd -> 1
                    allEven -> 2
                    else -> 0
                }
                val accent = colorMap.getOrPut(key.name) { colorMap.size % 6 }
                courses.add(
                    PersonalDataStore.CourseItem(
                        id = "ics_${idx++}",
                        name = key.name,
                        room = key.room,
                        teacher = key.teacher,
                        dayOfWeek = key.dow,
                        startNode = key.startNode,
                        step = key.step,
                        startWeek = sw,
                        endWeek = ew,
                        weekType = weekType,
                        accentIndex = accent
                    )
                )
            }

            val meta = fallbackMeta.copy(
                semesterStartIso = PersonalDataStore.formatEpochDayIso(startMonday),
                totalWeeks = maxSeenWeek.coerceIn(16, 25)
            )
            ImportResult(
                format = "ics",
                courses = courses,
                meta = meta,
                message = "已从 ICS 日历导入 ${courses.size} 节课程（开学周一 ${meta.semesterStartIso}）"
            )
        } catch (t: Throwable) {
            ImportResult("ics_error", emptyList(), null, "ICS 文件解析失败：${t.message}")
        }
    }

    private fun parseDxJson(text: String, fallbackMeta: PersonalDataStore.TimetableMeta): ImportResult {
        return try {
            val snap = PersonalDataStore.fromJson(JSONObject(text))
            if (snap.courses.isEmpty()) {
                ImportResult("dx_json", emptyList(), null, "JSON 中未找到课程列表")
            } else {
                ImportResult(
                    format = "dx_json",
                    courses = snap.courses,
                    meta = snap.timetableMeta.takeIf { it.semesterStartIso.isNotBlank() } ?: fallbackMeta,
                    message = "已从 DX JSON 导入 ${snap.courses.size} 节课程"
                )
            }
        } catch (t: Throwable) {
            ImportResult("dx_json_error", emptyList(), null, "JSON 课表解析失败：${t.message}")
        }
    }

    private fun normalizeDateIso(raw: String): String? {
        val parts = raw.trim().split("-", "/", ".")
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        if (y !in 2000..2100 || m !in 1..12 || d !in 1..31) return null
        return String.format(Locale.US, "%04d-%02d-%02d", y, m, d)
    }

    private fun parseIcsDateTime(raw: String): Pair<Long, Int>? {
        val clean = raw.trim().removeSuffix("Z")
        if (clean.length < 8) return null
        val y = clean.substring(0, 4).toIntOrNull() ?: return null
        val m = clean.substring(4, 6).toIntOrNull() ?: return null
        val d = clean.substring(6, 8).toIntOrNull() ?: return null
        val ed = ChineseLunarCalendar.solarToEpochDay(y, m, d)
        val tIdx = clean.indexOf('T')
        val mins = if (tIdx > 0 && clean.length >= tIdx + 5) {
            val hh = clean.substring(tIdx + 1, tIdx + 3).toIntOrNull() ?: 8
            val mm = clean.substring(tIdx + 3, tIdx + 5).toIntOrNull() ?: 0
            hh * 60 + mm
        } else {
            8 * 60
        }
        return ed to mins
    }

    private fun mapMinutesToNodes(startMin: Int, endMin: Int, nodeTimes: List<Pair<String, String>>): Pair<Int, Int> {
        var bestNode = 1
        var bestDiff = Int.MAX_VALUE
        for (i in nodeTimes.indices) {
            val s = PersonalDataStore.parseClockToMinutes(nodeTimes[i].first)
            val diff = kotlin.math.abs(s - startMin)
            if (diff < bestDiff) {
                bestDiff = diff
                bestNode = i + 1
            }
        }
        val duration = (endMin - startMin).coerceAtLeast(40)
        val step = ((duration + 25) / 50).coerceIn(1, (nodeTimes.size - bestNode + 1).coerceAtLeast(1))
        return bestNode to step
    }

    private fun extractRRuleInt(rrule: String, key: String): Int? =
        extractRRuleStr(rrule, key)?.toIntOrNull()

    private fun extractRRuleStr(rrule: String, key: String): String? {
        for (part in rrule.split(';')) {
            val kv = part.split('=')
            if (kv.size == 2 && kv[0].trim().equals(key, ignoreCase = true)) {
                return kv[1].trim()
            }
        }
        return null
    }

    private fun extractTeacherHint(desc: String): String {
        if (desc.isBlank()) return ""
        val firstLine = desc.lines().firstOrNull { it.contains("教师") || it.contains("老师") } ?: return ""
        return firstLine.substringAfter("：", firstLine.substringAfter(":", "")).trim().take(16)
    }

    private fun unescapeIcs(s: String): String =
        s.replace("\\n", "\n").replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\").trim()
}
