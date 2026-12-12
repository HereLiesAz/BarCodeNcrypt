package com.hereliesaz.barcodencrypt

import kotlin.test.Test
import kotlin.test.assertEquals

class AppInfoTest {
    @Test
    fun aboutLineShowsNameVersionAndCode() =
        assertEquals("BarCodeNcrypt 0.10.0 (17)", AppInfo("0.10.0", 17).aboutLine())

    @Test
    fun aboutLineWithoutCodeShowsOnlyTheVersion() =
        assertEquals("BarCodeNcrypt dev", AppInfo.Dev.aboutLine())
}
