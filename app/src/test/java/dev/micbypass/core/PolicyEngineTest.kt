package dev.micbypass.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyEngineTest {
    private val a = "AA:AA:AA:AA:AA:AA"
    private val b = "BB:BB:BB:BB:BB:BB"
    private val regular = Config(enabled = true, mode = WorkMode.REGULAR, targetApps = setOf("com.voip"))

    private fun snapshot(
        fg: String? = null,
        recording: Set<String> = emptySet(),
        mode: Int = PolicyEngine.MODE_NORMAL,
        bonded: Set<String> = setOf(a, b),
    ) = Snapshot(fg, recording, mode, bonded)

    @Test
    fun regularModeCutsAllHeadsetsWhileTargetInForeground() {
        assertEquals(
            setOf(ProfileKey(a, BtProfile.HFP), ProfileKey(b, BtProfile.HFP)),
            PolicyEngine.desiredBlocks(regular, snapshot(fg = "com.voip")),
        )
        assertEquals(emptySet<ProfileKey>(), PolicyEngine.desiredBlocks(regular, snapshot(fg = "launcher")))
    }

    @Test
    fun regularModeCutsWhileTargetRecordsInBackground() {
        assertTrue(ProfileKey(a, BtProfile.HFP) in PolicyEngine.desiredBlocks(regular, snapshot(recording = setOf("com.voip"))))
    }

    /** Xposed 模式由 hook 处理，耳机通话通道始终不切断。 */
    @Test
    fun xposedModeNeverCuts() {
        assertEquals(emptySet<ProfileKey>(), PolicyEngine.desiredBlocks(regular.copy(mode = WorkMode.XPOSED), snapshot(fg = "com.voip")))
    }

    @Test
    fun disabledCutsNothing() {
        assertEquals(emptySet<ProfileKey>(), PolicyEngine.desiredBlocks(regular.copy(enabled = false), snapshot(fg = "com.voip")))
    }

    @Test
    fun telephonyCallRestoresHeadset() {
        listOf(PolicyEngine.MODE_RINGTONE, PolicyEngine.MODE_IN_CALL, PolicyEngine.MODE_CALL_SCREENING).forEach { mode ->
            assertEquals(emptySet<ProfileKey>(), PolicyEngine.desiredBlocks(regular, snapshot(fg = "com.voip", mode = mode)))
        }
        val keep = regular.copy(restoreOnTelephonyCall = false)
        assertTrue(PolicyEngine.desiredBlocks(keep, snapshot(fg = "com.voip", mode = PolicyEngine.MODE_IN_CALL)).isNotEmpty())
    }

    @Test
    fun voipModeIsNotTelephony() {
        assertFalse(PolicyEngine.isTelephonyMode(PolicyEngine.MODE_IN_COMMUNICATION))
        assertTrue(PolicyEngine.desiredBlocks(regular, snapshot(fg = "com.voip", mode = PolicyEngine.MODE_IN_COMMUNICATION)).isNotEmpty())
    }

    @Test
    fun emptyTargetsNeverActivate() {
        assertFalse(PolicyEngine.isTargetActive(regular.copy(targetApps = emptySet()), snapshot(fg = "com.voip")))
    }

    @Test
    fun modeSwitchBlockedDuringAnyCall() {
        assertTrue(PolicyEngine.canSwitchMode(PolicyEngine.MODE_NORMAL))
        listOf(
            PolicyEngine.MODE_RINGTONE,
            PolicyEngine.MODE_IN_CALL,
            PolicyEngine.MODE_IN_COMMUNICATION,
            PolicyEngine.MODE_CALL_SCREENING,
        ).forEach { assertFalse(PolicyEngine.canSwitchMode(it)) }
    }

    @Test
    fun routingResetsWhenDisabled() {
        val config = regular.copy(enabled = false, routing = RoutingConfig(input = InputTarget.BUILTIN_MIC))
        assertEquals(RoutingConfig(), PolicyEngine.desiredRouting(config))
    }
}
