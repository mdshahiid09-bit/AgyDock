package com.agydock.shahid.core.agy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgyCliClientTest {

    @Test
    fun parseModelsOutputParsesTabSeparatedLines() {
        val raw = """
            ERROR: logging before google.Init: Initialized Android local timezone
            gemini-4-hydrogen-high	Gemini 4 Hydrogen (High)
            gemini-4-hydrogen-medium	Gemini 4 Hydrogen (Medium)
        """.trimIndent()
        val models = AgyCliClient.parseModelsOutput(raw)
        assertEquals(2, models.size)
        assertEquals("gemini-4-hydrogen-high", models[0].id)
        assertEquals("Gemini 4 Hydrogen (High)", models[0].displayName)
    }

    @Test
    fun parseUsageJsonParsesGroupsAndBuckets() {
        val sample = """
            {"status":"SUCCESS","command":{"name":"usage","data":{"description":"Quota info","groups":[{"name":"Gemini Models","description":"Models","buckets":[{"id":"gemini-weekly","name":"Weekly Limit Remaining","description":"6d","window":"weekly","remaining_fraction":0.82,"reset_time":"2026-12-16T10:48:54Z"},{"id":"gemini-5h","name":"Five Hour Limit Remaining","description":"4h","window":"5h","remaining_fraction":0.97,"reset_time":"2026-12-09T21:43:33Z"}]}]}}}
        """.trimIndent()
        val report = AgyCliClient.parseUsageJson(sample, 0, 1000L)
        assertFalse(report.isSignedOut)
        assertEquals(1, report.groups.size)
        assertEquals(2, report.groups[0].buckets.size)
        assertEquals(82, report.groups[0].buckets[0].remainingPercent)
        assertEquals(97, report.groups[0].buckets[1].remainingPercent)
    }

    @Test
    fun parseUsageJsonDetectsSignedOut() {
        val report = AgyCliClient.parseUsageJson("User is not signed in. Run /login.", 1, 1000L)
        assertTrue(report.isSignedOut)
    }

    @Test
    fun parseCapturedFixturesMatchRealCliOutput() {
        val modelsText = javaClass.classLoader!!.getResource("agy_models_sample.txt")!!.readText()
        val models = AgyCliClient.parseModelsOutput(modelsText)
        assertEquals(4, models.size)
        assertEquals("gemini-4-hydrogen-medium", models[2].id)

        val usageText = javaClass.classLoader!!.getResource("agy_usage_sample.json")!!.readText()
        val usage = AgyCliClient.parseUsageJson(usageText, 0, 1000L)
        assertFalse(usage.isSignedOut)
        assertEquals(1, usage.groups.size)
        assertEquals(81, usage.groups[0].buckets[0].remainingPercent)
        assertEquals(97, usage.groups[0].buckets[1].remainingPercent)
    }
}
