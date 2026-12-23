package com.lagradost.cloudstream3.desktop.os.windows.sandbox

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class WindowsSandboxAclTest {

    @Test
    fun `window object grant entry uses the requested minimal access mask instead of GENERIC_ALL`() {
        val winStaMask = 0x00020123
        val desktopMask = 0x000200C3
        val genericAll = 0x10000000

        val winStaEntry = WindowsSandboxAcl.buildWindowObjectGrantEntry(null, winStaMask)
        val desktopEntry = WindowsSandboxAcl.buildWindowObjectGrantEntry(null, desktopMask)

        assertEquals(winStaMask, winStaEntry.grfAccessPermissions)
        assertEquals(desktopMask, desktopEntry.grfAccessPermissions)
        assertNotEquals(genericAll, winStaEntry.grfAccessPermissions)
        assertNotEquals(genericAll, desktopEntry.grfAccessPermissions)
    }
}
