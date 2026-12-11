package com.lagradost.cloudstream3.desktop.sandbox

import com.lagradost.cloudstream3.desktop.os.windows.sandbox.JobKernel32
import com.lagradost.cloudstream3.desktop.os.windows.sandbox.WindowsJobObject
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.WinNT
import org.junit.jupiter.api.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WindowsJobObjectFailureTest {
    @Test
    fun `mandatory limit failure releases the job and aborts construction`() {
        val handle = WinNT.HANDLE(Pointer.createConstant(42L))
        val attempts = mutableListOf<Int>()
        val closed = mutableListOf<WinNT.HANDLE>()
        val native = object : JobKernel32 {
            override fun CreateJobObjectW(lpJobAttributes: Pointer?, lpName: WString?) = handle

            override fun SetInformationJobObject(
                hJob: WinNT.HANDLE,
                JobObjectInformationClass: Int,
                lpJobObjectInformation: Pointer,
                cbJobObjectInformationLength: Int,
            ): Boolean {
                attempts.add(JobObjectInformationClass)
                return false
            }

            override fun AssignProcessToJobObject(hJob: WinNT.HANDLE, hProcess: WinNT.HANDLE): Boolean =
                error("An unconfigured job must never receive a process")
        }

        val error = assertFailsWith<IOException> {
            WindowsJobObject("fixture", 1024L, native, { 5 }, { closed.add(it) })
        }
        assertTrue(error.message.orEmpty().contains("Win32 error 5"))
        assertEquals(listOf(WindowsJobObject.JobObjectExtendedLimitInformation), attempts)
        assertEquals(listOf(handle), closed)
    }
}
