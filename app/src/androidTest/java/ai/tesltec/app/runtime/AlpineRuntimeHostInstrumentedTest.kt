package ai.tesltec.app.runtime

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Run on a physical ARM64 Android 13+ device. An x86 emulator cannot validate
 * the packaged ARM64 PRoot executable.
 */
@RunWith(AndroidJUnit4::class)
class AlpineRuntimeHostInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun alpineRootfsBootsAndExecutesOnDevice() = runBlocking {
        val host = AlpineRuntimeHost(context)
        host.installIfNeeded()

        val result = host.runGuest(
            listOf("/bin/sh", "-lc", "uname -m && cat /etc/alpine-release && id -u"),
            timeoutSeconds = 30,
        )

        assertEquals("Alpine guest command failed: ${result.stderr}", 0, result.exitCode)
        assertTrue("Guest architecture is not aarch64: ${result.stdout}", result.stdout.contains("aarch64"))
        assertTrue("Alpine release was not reported: ${result.stdout}", result.stdout.lineSequence().any { it.matches(Regex("3\\.\\d+\\.\\d+.*")) })
        assertTrue("Guest root identity was not established: ${result.stdout}", result.stdout.lineSequence().any { it.trim() == "0" })
    }

    @Test
    fun nodeRuntimeMeetsPiMinimumVersion() = runBlocking {
        val result = AlpineRuntimeHost(context).ensureNode()
        assertEquals("Node.js bootstrap failed: ${result.stderr}", 0, result.exitCode)
        val match = Regex("v(\\d+)\\.(\\d+)\\.(\\d+)").find(result.stdout)
        assertTrue("Node version was not reported: ${result.stdout}", match != null)
        val version = match!!.groupValues.drop(1).map(String::toInt)
        assertTrue(
            "Node.js is below 22.19.0: ${result.stdout}",
            version[0] > 22 || (version[0] == 22 && version[1] >= 19),
        )
    }
}
