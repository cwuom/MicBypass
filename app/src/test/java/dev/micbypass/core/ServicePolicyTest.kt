package dev.micbypass.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 功耗：Xposed 模式不常驻服务；常规模式只在选了应用时运行并轮询前台。 */
class ServicePolicyTest {
    private val qq = setOf("com.tencent.mobileqq")

    @Test
    fun xposedModeNeedsNoServiceAndNoPolling() {
        val config = Config(enabled = true, mode = WorkMode.XPOSED, targetApps = qq)
        assertFalse(PolicyEngine.needsService(config, hasApplied = false, privileged = true))
        assertNull(PolicyEngine.pollIntervalMs(config, sdkInt = 37, hasApplied = false))
    }

    @Test
    fun regularModeRunsAndPollsOnlyWithTargets() {
        val config = Config(enabled = true, mode = WorkMode.REGULAR, targetApps = qq)
        assertTrue(PolicyEngine.needsService(config, false, privileged = true))
        assertEquals(PolicyEngine.FAST_POLL_MS, PolicyEngine.pollIntervalMs(config, 37, false))
        val noApps = config.copy(targetApps = emptySet())
        assertFalse(PolicyEngine.needsService(noApps, false, privileged = true))
        assertNull(PolicyEngine.pollIntervalMs(noApps, 37, false))
    }

    @Test
    fun leftoverCutsKeepServiceUntilRestored() {
        val disabled = Config(enabled = false, mode = WorkMode.REGULAR)
        assertTrue(PolicyEngine.needsService(disabled, hasApplied = true, privileged = false))
        assertFalse(PolicyEngine.needsService(disabled, hasApplied = false, privileged = true))
        assertEquals(PolicyEngine.SLOW_POLL_MS, PolicyEngine.pollIntervalMs(disabled, 37, hasApplied = true))
    }

    /** 模块未生效时切换都会被拒绝，常驻服务只会白白轮询耗电。 */
    @Test
    fun regularModeWithoutModuleDoesNotRunService() {
        val config = Config(enabled = true, mode = WorkMode.REGULAR, targetApps = qq)
        assertFalse(PolicyEngine.needsService(config, hasApplied = false, privileged = false))
    }

    /** Android 11 及以下没有通话模式回调，有切断时慢速轮询以便来电恢复。 */
    @Test
    fun oldAndroidPollsSlowlyWhileCut() {
        val xposedWithLeftover = Config(enabled = true, mode = WorkMode.XPOSED)
        assertEquals(PolicyEngine.SLOW_POLL_MS, PolicyEngine.pollIntervalMs(xposedWithLeftover, 30, hasApplied = true))
        assertNull(PolicyEngine.pollIntervalMs(xposedWithLeftover, 37, hasApplied = true))
    }
}
