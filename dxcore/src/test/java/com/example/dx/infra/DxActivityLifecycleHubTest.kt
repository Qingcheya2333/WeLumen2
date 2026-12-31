package com.example.dx.infra

import android.app.Activity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class DxActivityLifecycleHubTest {

    @Before
    fun setUp() {
        DxActivityLifecycleHub.clearAllForTest()
    }

    @After
    fun tearDown() {
        DxActivityLifecycleHub.clearAllForTest()
    }

    @Test
    fun `dispatches listeners in strict priority order and isolates throwing listeners`() {
        val trace = ArrayList<String>()
        val fakeAct = Activity()

        DxActivityLifecycleHub.registerOnResume("feature", DxActivityLifecycleHub.PRIORITY_FEATURE) {
            trace.add("feature")
        }
        DxActivityLifecycleHub.registerOnResume("core", DxActivityLifecycleHub.PRIORITY_CORE) {
            trace.add("core")
        }
        DxActivityLifecycleHub.registerOnResume("broken_backdrop", DxActivityLifecycleHub.PRIORITY_BACKDROP) {
            trace.add("broken_backdrop")
            throw IllegalStateException("simulated OEM crash")
        }
        DxActivityLifecycleHub.registerOnResume("theme", DxActivityLifecycleHub.PRIORITY_THEME) {
            trace.add("theme")
        }

        DxActivityLifecycleHub.dispatchOnResume(fakeAct)

        assertEquals(listOf("core", "broken_backdrop", "theme", "feature"), trace)

        trace.clear()
        DxActivityLifecycleHub.unregister("broken_backdrop")
        DxActivityLifecycleHub.registerOnResume("theme", DxActivityLifecycleHub.PRIORITY_THEME) {
            trace.add("theme_v2")
        }
        DxActivityLifecycleHub.dispatchOnResume(fakeAct)
        assertEquals(listOf("core", "theme_v2", "feature"), trace)
    }
}
