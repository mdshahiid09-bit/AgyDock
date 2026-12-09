package com.agydock.shahid.core.agy

import org.junit.Assert.assertTrue
import org.junit.Test

class AgyDefaultsTest {
    @Test
    fun fallbackModelsNotEmpty() {
        assertTrue(AgyDefaults.fallbackModels.isNotEmpty())
    }
}
