package dev.micbypass.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HookPolicyTest {
    private val qqAppId = 10392
    private val cfg = HookConfig(enabled = true, appIds = setOf(qqAppId))

    /** 复现真机日志：QQ 在 SCO 断开后调用 setSpeakerphoneOn(true)，必须被置空。 */
    @Test
    fun dropsTargetAppSpeakerAndScoRequestsWhileA2dpConnected() {
        listOf(DeviceTypes.BUILTIN_SPEAKER, DeviceTypes.BLUETOOTH_SCO, DeviceTypes.BUILTIN_EARPIECE, DeviceTypes.BLE_HEADSET).forEach {
            assertTrue("type=$it", HookPolicy.shouldDropRoute(cfg, qqAppId, it, a2dpConnected = true))
        }
    }

    @Test
    fun leavesRoutesAloneWithoutA2dpOrForOtherApps() {
        // 没戴耳机时扬声器/听筒是正常选择
        assertFalse(HookPolicy.shouldDropRoute(cfg, qqAppId, DeviceTypes.BUILTIN_SPEAKER, a2dpConnected = false))
        // 电话（Telecom 以 system uid 请求）和其他应用不受影响
        assertFalse(HookPolicy.shouldDropRoute(cfg, 1000, DeviceTypes.BLUETOOTH_SCO, true))
        assertFalse(HookPolicy.shouldDropRoute(cfg, 10500, DeviceTypes.BLUETOOTH_SCO, true))
        assertFalse(HookPolicy.shouldDropRoute(cfg, qqAppId, DeviceTypes.WIRED_HEADSET, true))
        assertFalse(HookPolicy.shouldDropRoute(cfg, qqAppId, null, true))
        assertFalse(HookPolicy.shouldDropRoute(cfg.copy(enabled = false), qqAppId, DeviceTypes.BLUETOOTH_SCO, true))
    }

    /** Settings 与 Telecom 共用 system uid：即使选中了它也不能拦截运营商电话的路由。 */
    @Test
    fun neverTargetsSharedSystemUids() {
        val system = cfg.copy(appIds = setOf(1000, 1001, 1002))
        listOf(1000, 1001, 1002, 10 * HookPolicy.PER_USER_RANGE + 1000).forEach {
            assertFalse("uid=$it", HookPolicy.isTarget(system, it))
            assertFalse("uid=$it", HookPolicy.shouldDropRoute(system, it, DeviceTypes.BLUETOOTH_SCO, true))
        }
    }

    /** AOSP 14 r1 传 pid，14 r18 起与 15 带 isPrivileged 并改传 uid。 */
    @Test
    fun routeIdentifierFollowsSignature() {
        assertTrue(HookPolicy.routeIdIsPid(31, hasBooleanArg = false))
        assertTrue(HookPolicy.routeIdIsPid(34, hasBooleanArg = false))
        assertFalse(HookPolicy.routeIdIsPid(34, hasBooleanArg = true))
        assertFalse(HookPolicy.routeIdIsPid(35, hasBooleanArg = true))
        assertFalse(HookPolicy.routeIdIsPid(35, hasBooleanArg = false))
    }

    /** 通话中先关后开回到原配置，属于“范围未变”，不能留下延后的关闭。 */
    @Test
    fun sameTargetsIgnoresVolume() {
        assertTrue(HookPolicy.sameTargets(cfg, cfg.copy(callVolume = 3f)))
        assertFalse(HookPolicy.sameTargets(cfg, cfg.copy(enabled = false)))
        assertFalse(HookPolicy.sameTargets(cfg, cfg.copy(appIds = setOf(10500))))
    }

    @Test
    fun matchesCloneAndWorkProfileUidsByAppId() {
        assertTrue(HookPolicy.isTarget(cfg, 10 * HookPolicy.PER_USER_RANGE + qqAppId))
        assertFalse(HookPolicy.isTarget(cfg, -1))
    }

    @Test
    fun rewritesOnlyTargetVoipModeToNormal() {
        assertEquals(HookPolicy.MODE_NORMAL, HookPolicy.rewritePhoneState(cfg, HookPolicy.MODE_IN_COMMUNICATION, qqAppId, true))
        assertEquals(HookPolicy.MODE_IN_COMMUNICATION, HookPolicy.rewritePhoneState(cfg, HookPolicy.MODE_IN_COMMUNICATION, qqAppId, false))
        assertEquals(HookPolicy.MODE_IN_COMMUNICATION, HookPolicy.rewritePhoneState(cfg, HookPolicy.MODE_IN_COMMUNICATION, 1000, true))
        // 运营商电话（IN_CALL）与响铃绝不改写
        assertEquals(2, HookPolicy.rewritePhoneState(cfg, 2, qqAppId, true))
        assertEquals(1, HookPolicy.rewritePhoneState(cfg, 1, qqAppId, true))
    }

    @Test
    fun statusRoundTripsAndToleratesGarbage() {
        val status = HookStatus(
            version = 2,
            hooks = listOf("route", "phoneState", "phoneStateNative"),
            intercepts = 3,
            events = listOf(
                HookEvent("12:00:01", HookEvent.Kind.ROUTE, "com.tencent.mobileqq", DeviceTypes.BUILTIN_SPEAKER, "setSpeakerphoneOn(true", 3),
                HookEvent("12:00:02", HookEvent.Kind.CALL, "com.tencent.mobileqq"),
            ),
            enabled = true,
            apps = listOf("com.tencent.mobileqq", "com.x(未找到)"),
            trace = listOf("setPhoneState[native] state=3 com.tencent.mobileqq target=true a2dp=true → 0"),
            callVolume = 4.2f,
            deferred = true,
            inCall = true,
        )
        assertEquals(status, HookStatus.decode(status.encode()))
        assertNull(HookStatus.decode(null))
        assertNull(HookStatus.decode("{oops"))
    }
}
