package dev.micbypass.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyAndVoipTest {
    private val on = Config(enabled = true, voipKeepA2dp = true)

    @Test
    fun holdsNormalOnlyForVoipWhileHeadsetMicIsCut() {
        assertTrue(PolicyEngine.shouldHoldNormalMode(on, PolicyEngine.MODE_IN_COMMUNICATION, blockingActive = true, featureAllowed = true))
        // 没切断耳机时应用在走 SCO，置回 NORMAL 只会让声音错乱
        assertFalse(PolicyEngine.shouldHoldNormalMode(on, PolicyEngine.MODE_IN_COMMUNICATION, blockingActive = false, featureAllowed = true))
        assertFalse(PolicyEngine.shouldHoldNormalMode(on, PolicyEngine.MODE_NORMAL, true, true))
        assertFalse(PolicyEngine.shouldHoldNormalMode(on.copy(voipKeepA2dp = false), PolicyEngine.MODE_IN_COMMUNICATION, true, true))
        assertFalse(PolicyEngine.shouldHoldNormalMode(on.copy(enabled = false), PolicyEngine.MODE_IN_COMMUNICATION, true, true))
        assertFalse(PolicyEngine.shouldHoldNormalMode(on, PolicyEngine.MODE_IN_COMMUNICATION, true, featureAllowed = false))
    }

    /** 运营商电话走基带，置回 NORMAL 会直接断掉通话语音，任何情况下都不能介入。 */
    @Test
    fun neverTouchesTelephonyModes() {
        listOf(
            PolicyEngine.MODE_RINGTONE,
            PolicyEngine.MODE_IN_CALL,
            PolicyEngine.MODE_CALL_SCREENING,
            PolicyEngine.MODE_CALL_REDIRECT,
            PolicyEngine.MODE_COMMUNICATION_REDIRECT,
        ).forEach { assertFalse(PolicyEngine.shouldHoldNormalMode(on, it, true, true)) }
    }

    /** 复现开机循环：风险操作后标记未清除即视为崩溃，启动时关掉对应功能。 */
    @Test
    fun leftoverMarkerMeansCrashAndDisablesOnlyThatFeature() {
        assertNull(Safety.crashed(null))
        val armed = Armed(RiskyFeature.VOIP_A2DP, 1_000)
        assertEquals(RiskyFeature.VOIP_A2DP, Safety.crashed(armed))
        val config = on.copy(routing = RoutingConfig(input = InputTarget.BUILTIN_MIC))
        val disabled = Safety.disable(config, RiskyFeature.VOIP_A2DP)
        assertFalse(disabled.voipKeepA2dp)
        assertEquals(config.routing, disabled.routing)
    }

    @Test
    fun markerClearsOnlyAfterStablePeriod() {
        val armed = Armed(RiskyFeature.VOIP_A2DP, 10_000)
        assertFalse(Safety.canDisarm(armed, 10_000 + Safety.STABLE_MS - 1))
        assertTrue(Safety.canDisarm(armed, 10_000 + Safety.STABLE_MS))
        assertFalse(Safety.canDisarm(null, Long.MAX_VALUE))
    }
}
