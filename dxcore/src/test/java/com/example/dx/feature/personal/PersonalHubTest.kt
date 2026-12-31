package com.example.dx.feature.personal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalHubTest {

    @Test
    fun chineseLunarCalendar_convertsKnownSolarAndLunarDates() {

        val cny2026 = ChineseLunarCalendar.lunarToEpochDay(2026, 1, 1)
        assertEquals(Triple(2026, 2, 17), ChineseLunarCalendar.epochDayToSolar(cny2026))

        val midAutumn2026 = ChineseLunarCalendar.lunarToEpochDay(2026, 8, 15)
        assertEquals(Triple(2026, 9, 25), ChineseLunarCalendar.epochDayToSolar(midAutumn2026))

        val cny2027 = ChineseLunarCalendar.lunarToEpochDay(2027, 1, 1)
        assertEquals(Triple(2027, 2, 6), ChineseLunarCalendar.epochDayToSolar(cny2027))

        val ed = ChineseLunarCalendar.solarToEpochDay(2026, 12, 25)
        assertEquals(Triple(2026, 12, 25), ChineseLunarCalendar.epochDayToSolar(ed))
    }

    @Test
    fun anniversaryDisplay_handlesCountdownCountupYearlyAndLunar() {
        val today = ChineseLunarCalendar.solarToEpochDay(2026, 12, 25)

        val countdown = PersonalDataStore.computeAnniversaryDisplay(
            PersonalDataStore.AnniversaryItem("a1", "元旦", "2027-01-01"),
            today
        )
        assertTrue(countdown.isCountdown)
        assertEquals(7, countdown.daysAbs)
        assertEquals("还有", countdown.prefixLabel)

        val passed = PersonalDataStore.computeAnniversaryDisplay(
            PersonalDataStore.AnniversaryItem("a2", "相识", "2025-12-25", repeatYearly = false),
            today
        )
        assertFalse(passed.isCountdown)
        assertEquals(365, passed.daysAbs)
        assertEquals("已过", passed.prefixLabel)

        val lunar = PersonalDataStore.computeAnniversaryDisplay(
            PersonalDataStore.AnniversaryItem("a3", "春节", "", isLunar = true, lunarMonth = 1, lunarDay = 1, repeatYearly = true),
            today
        )
        assertTrue(lunar.isCountdown)
        assertEquals(43, lunar.daysAbs)
        assertTrue(lunar.dateSubLabel.contains("农历正月初一"))
        assertTrue(lunar.dateSubLabel.contains("2027-02-06"))
    }

    @Test
    fun timetableMath_computesWeekOddEvenAndLiveStatus() {
        val meta = PersonalDataStore.TimetableMeta(
            semesterName = "2026秋",
            semesterStartIso = "2026-09-07",
            totalWeeks = 18
        )
        val week3Wed = ChineseLunarCalendar.solarToEpochDay(2026, 9, 23)
        assertEquals(3, PersonalDataStore.computeSemesterWeek(meta, week3Wed))
        assertEquals(3, PersonalDataStore.dayOfWeekMon1Sun7(week3Wed))

        val cOdd = PersonalDataStore.CourseItem("c1", "高等数学", "A101", "王老师", dayOfWeek = 3, startNode = 1, step = 2, startWeek = 1, endWeek = 16, weekType = 1)
        val cEven = PersonalDataStore.CourseItem("c2", "大学物理", "B202", "李老师", dayOfWeek = 3, startNode = 3, step = 2, startWeek = 1, endWeek = 16, weekType = 2)

        val wedWeek3 = PersonalDataStore.coursesForDay(listOf(cOdd, cEven), dayOfWeek = 3, week = 3)
        assertEquals(1, wedWeek3.size)
        assertEquals("高等数学", wedWeek3[0].name)

        val liveInClass = PersonalDataStore.findLiveOrNextCourse(wedWeek3, meta.nodeTimes, nowMinutes = 8 * 60 + 20)
        assertEquals(1, liveInClass.state)
        assertEquals("高等数学", liveInClass.course?.name)

        val liveUpcoming = PersonalDataStore.findLiveOrNextCourse(wedWeek3, meta.nodeTimes, nowMinutes = 7 * 60 + 30)
        assertEquals(2, liveUpcoming.state)
        assertTrue(liveUpcoming.statusBadge.contains("30分钟后"))
    }

    @Test
    fun scheduleImportParser_parsesWakeUpAndIcsFormats() {
        val wakeupRaw = """
            {"courseLen":45,"id":1,"sameBreakLen":false}
            [{"node":1,"startTime":"08:00","endTime":"08:45"},{"node":2,"startTime":"08:55","endTime":"09:40"},{"node":3,"startTime":"10:00","endTime":"10:45"},{"node":4,"startTime":"10:55","endTime":"11:40"}]
            {"tableName":"大二上","startDate":"2026-09-07","maxWeek":18}
            [{"id":0,"courseName":"数据结构","color":"#336699"},{"id":1,"courseName":"操作系统","color":"#339966"}]
            [{"id":0,"day":1,"room":"教A-201","teacher":"陈老师","startNode":1,"step":2,"startWeek":1,"endWeek":16,"type":0},{"id":1,"day":3,"room":"实验楼402","teacher":"赵老师","startNode":3,"step":2,"startWeek":1,"endWeek":16,"type":1}]
        """.trimIndent()

        val wkRes = ScheduleImportParser.parseAuto(wakeupRaw)
        assertEquals("wakeup_schedule", wkRes.format)
        assertEquals(2, wkRes.courses.size)
        assertEquals("大二上", wkRes.meta?.semesterName)
        assertEquals("数据结构", wkRes.courses[0].name)
        assertEquals("教A-201", wkRes.courses[0].room)
        assertEquals(1, wkRes.courses[1].weekType)

        val icsRaw = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            SUMMARY:线性代数
            LOCATION:理教108
            DESCRIPTION:教师：周老师
            DTSTART:20260908T100000
            DTEND:20260908T114000
            RRULE:FREQ=WEEKLY;INTERVAL=1;COUNT=16
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()

        val icsRes = ScheduleImportParser.parseAuto(icsRaw)
        assertEquals("ics", icsRes.format)
        assertEquals(1, icsRes.courses.size)
        assertEquals("线性代数", icsRes.courses[0].name)
        assertEquals("理教108", icsRes.courses[0].room)
        assertEquals("周老师", icsRes.courses[0].teacher)
        assertEquals(2, icsRes.courses[0].dayOfWeek)
        assertEquals(3, icsRes.courses[0].startNode)
        assertEquals(2, icsRes.courses[0].step)
        assertEquals(16, icsRes.courses[0].endWeek)
    }

    @Test
    fun snapshotJson_roundTripsCleanly() {
        val orig = PersonalDataStore.Snapshot(
            notes = listOf(PersonalDataStore.QuickNote("n1", "买牛奶", "生活", pinned = true, createdAt = 1000L, updatedAt = 2000L)),
            anniversaries = listOf(PersonalDataStore.AnniversaryItem("a1", "生日", "2026-10-01", isLunar = true, lunarMonth = 8, lunarDay = 15, repeatYearly = true, pinned = true)),
            courses = listOf(PersonalDataStore.CourseItem("c1", "编译原理", "计A-101", "孙老师", 2, 1, 2, 1, 16, 0, 2)),
            timetableMeta = PersonalDataStore.TimetableMeta("测试学期", "2026-09-07", 18)
        )
        val restored = PersonalDataStore.fromJson(PersonalDataStore.toJson(orig))
        assertEquals(1, restored.notes.size)
        assertEquals("买牛奶", restored.notes[0].content)
        assertTrue(restored.notes[0].pinned)
        assertEquals(1, restored.anniversaries.size)
        assertTrue(restored.anniversaries[0].isLunar)
        assertEquals(1, restored.courses.size)
        assertEquals("编译原理", restored.courses[0].name)
        assertEquals("测试学期", restored.timetableMeta.semesterName)
    }

    @Test
    fun pickupCodeParser_extractsCourierCodesAndRejectsOtp() {
        val cainiao = PickupCodeParser.parse("【菜鸟驿站】您的中通包裹已到达校园南门菜鸟驿站，请凭取件码 6-2-1048 及时取件。")
        assertTrue(cainiao != null)
        assertEquals("6-2-1048", cainiao!!.code)
        assertTrue(cainiao.station.contains("菜鸟驿站"))
        assertEquals("菜鸟", cainiao.carrier)

        val hivebox = PickupCodeParser.parse("【丰巢】您的顺丰包裹已存放在东区1栋丰巢快递柜，取件密码884210。")
        assertTrue(hivebox != null)
        assertEquals("884210", hivebox!!.code)
        assertEquals("顺丰", hivebox.carrier)

        val otp = PickupCodeParser.parse("【招商银行】您的登录验证码为 654321，5分钟内有效，切勿泄露给他人。")
        assertEquals(null, otp)
    }
}
