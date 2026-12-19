package com.kiran.dostai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class VoiceCommandParserTest {

    @Test
    fun parseAlarm_absolutePmAndLabel() {
        val a = VoiceCommandParser.parseAlarm("Hey Dost set alarm at 9 pm for gym", nowHour24 = 14, nowMinute = 0)
        assertNotNull(a)
        assertEquals(21, a!!.hour24)
        assertEquals(0, a.minute)
        assertEquals("gym", a.label)
        assertTrue(a.daysOfWeek.isEmpty())
    }

    @Test
    fun parseAlarm_dotSeparatorAndAm() {
        val a = VoiceCommandParser.parseAlarm("wake me up at 6.30 a.m.", nowHour24 = 22, nowMinute = 0)
        assertNotNull(a)
        assertEquals(6, a!!.hour24)
        assertEquals(30, a.minute)
    }

    @Test
    fun parseAlarm_timeBeforeAlarmWord() {
        val a = VoiceCommandParser.parseAlarm("7 am alarm", nowHour24 = 23, nowMinute = 0)
        assertNotNull(a)
        assertEquals(7, a!!.hour24)
        assertEquals(0, a.minute)
    }

    @Test
    fun parseAlarm_smartAmPmInference() {
        val a = VoiceCommandParser.parseAlarm("set alarm for 8", nowHour24 = 14, nowMinute = 0)
        assertNotNull(a)
        assertEquals(20, a!!.hour24)
    }

    @Test
    fun parseAlarm_relativeMinutesAndHours() {
        val a = VoiceCommandParser.parseAlarm("set alarm in 1 hour 25 minutes", nowHour24 = 10, nowMinute = 15)
        assertNotNull(a)
        assertTrue(a!!.isRelative)
        assertEquals(11, a.hour24)
        assertEquals(40, a.minute)
    }

    @Test
    fun parseAlarm_recurringWeekdays() {
        val a = VoiceCommandParser.parseAlarm("set alarm every weekday at 7 am called standup", nowHour24 = 20, nowMinute = 0)
        assertNotNull(a)
        assertEquals(7, a!!.hour24)
        assertEquals(
            listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY),
            a.daysOfWeek
        )
        assertEquals("standup", a.label)
        assertEquals("weekdays", VoiceCommandParser.formatDaysSummary(a.daysOfWeek))
    }

    @Test
    fun parseAlarm_recurringDaily() {
        val a = VoiceCommandParser.parseAlarm("daily alarm at 6:15 am", nowHour24 = 20, nowMinute = 0)
        assertNotNull(a)
        assertEquals(7, a!!.daysOfWeek.size)
        assertEquals(6, a.hour24)
        assertEquals(15, a.minute)
        assertEquals("daily", VoiceCommandParser.formatDaysSummary(a.daysOfWeek))
    }

    @Test
    fun parseAlarm_specificDays() {
        val a = VoiceCommandParser.parseAlarm("set alarm every monday and friday at 8:30 am", nowHour24 = 20, nowMinute = 0)
        assertNotNull(a)
        assertEquals(listOf(Calendar.MONDAY, Calendar.FRIDAY), a!!.daysOfWeek)
        assertEquals(8, a.hour24)
        assertEquals(30, a.minute)
    }

    @Test
    fun parseAlarmControl_dismissSnoozeShow() {
        assertEquals("dismiss", VoiceCommandParser.parseAlarmControl("dismiss alarm"))
        assertEquals("dismiss", VoiceCommandParser.parseAlarmControl("turn off my alarm"))
        assertEquals("snooze", VoiceCommandParser.parseAlarmControl("snooze alarm"))
        assertEquals("show", VoiceCommandParser.parseAlarmControl("show my alarms"))
        assertNull(VoiceCommandParser.parseAlarmControl("set alarm at 9 pm"))
    }

    @Test
    fun parseTimer_naturalFormats() {
        val t1 = VoiceCommandParser.parseTimer("5 minute timer")
        assertNotNull(t1)
        assertEquals(300, t1!!.seconds)

        val t2 = VoiceCommandParser.parseTimer("set a timer for 2 hours")
        assertNotNull(t2)
        assertEquals(7200, t2!!.seconds)

        val t3 = VoiceCommandParser.parseTimer("countdown 45 seconds")
        assertNotNull(t3)
        assertEquals(45, t3!!.seconds)
    }

    @Test
    fun parseCalendarEvent_tomorrowAndDuration() {
        val ev = VoiceCommandParser.parseCalendarEvent(
            "add calendar event Team Sync tomorrow at 3 pm for 45 minutes",
            nowYear = 2026, nowMonthZeroBased = 11, nowDay = 19, nowHour24 = 10, nowMinute = 0
        )
        assertNotNull(ev)
        assertEquals("Team Sync", ev!!.title)
        assertEquals(20, ev.dayOfMonth)
        assertEquals(15, ev.hour24)
        assertEquals(0, ev.minute)
        assertEquals(45, ev.durationMinutes)
    }

    @Test
    fun parseCalendarEvent_meetingReminder() {
        val ev = VoiceCommandParser.parseCalendarEvent(
            "remind me on calendar to calibrate rig at 11:30 am",
            nowYear = 2026, nowMonthZeroBased = 11, nowDay = 19, nowHour24 = 8, nowMinute = 0
        )
        assertNotNull(ev)
        assertEquals("calibrate rig", ev!!.title)
        assertEquals(11, ev.hour24)
        assertEquals(30, ev.minute)
    }

    @Test
    fun paymentSafe_andUpiDetection() {
        assertTrue(VoiceCommandParser.isPaymentSafeTrigger("turn on payment mode"))
        assertTrue(VoiceCommandParser.isPaymentSafeTrigger("pause accessibility"))
        assertTrue(VoiceCommandParser.isPaymentSafeTrigger("unblock phonepe"))

        assertEquals("Google Pay", VoiceCommandParser.matchPaymentApp("open gpay")?.first)
        assertEquals("PhonePe", VoiceCommandParser.matchPaymentApp("launch phonepe")?.first)
        assertEquals("Paytm", VoiceCommandParser.matchPaymentApp("paytm")?.first)
        assertNull(VoiceCommandParser.matchPaymentApp("open netflix"))
    }
}
