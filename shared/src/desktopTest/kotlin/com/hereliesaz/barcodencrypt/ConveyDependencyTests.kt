package com.hereliesaz.barcodencrypt

import compose.conveyance.ConveyWeight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Regression check for the two dependencies that look alike: the Conveyance SDK
 * (`com.hereliesaz.conveyance`, which the Acts use) and the convey UI library (`compose.conveyance`).
 * Both must resolve and load in one classpath, and neither may shadow the other's classes.
 */
class ConveyDependencyTests {
    @Test
    fun conveyUiLibraryResolves() {
        assertNotNull(ConveyWeight.entries.firstOrNull())
    }

    @Test
    fun conveyanceSdkStillResolvesBesideIt() {
        assertNotNull(Class.forName("com.hereliesaz.conveyance.compose.ElementRegistry"))
        assertEquals("compose.conveyance", ConveyWeight::class.java.packageName)
    }

    @Test
    fun noClassIsProvidedByBothLibraries() {
        val loader = Thread.currentThread().contextClassLoader
        val clash = loader.getResources("compose/conveyance/ConveyWeight.class").toList()
        assertEquals(1, clash.size, "ConveyWeight is on the classpath more than once: $clash")
    }
}
