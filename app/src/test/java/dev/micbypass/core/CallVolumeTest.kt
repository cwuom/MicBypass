package dev.micbypass.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallVolumeTest {
    private val qq = 10392
    private val cfg = HookConfig(enabled = true, appIds = setOf(qq))

    /** 本 hook 改写后下一层看到“NORMAL + 目标 uid”，不能当成通话结束；AudioService 收尾时 uid 为 0。 */
    @Test
    fun callEndDetection() {
        assertFalse(HookPolicy.callEnded(cfg, HookPolicy.MODE_NORMAL, qq))
        assertFalse(HookPolicy.callEnded(cfg, HookPolicy.MODE_IN_COMMUNICATION, qq))
        assertTrue(HookPolicy.callEnded(cfg, HookPolicy.MODE_NORMAL, 0))
        // 接管中来了运营商电话，也视为接管通话结束，恢复媒体音量
        assertTrue(HookPolicy.callEnded(cfg, 2, 1000))
    }

    /** 真机：通话音量 9/9 已满，媒体（耳机绝对音量）44/160；通话中音量键改调耳机音量才有效。 */
    @Test
    fun volumeKeysRedirectOnlyDuringTakeoverCallWithA2dp() {
        assertEquals(HookPolicy.STREAM_MUSIC, HookPolicy.volumeKeyStream(true, HookPolicy.STREAM_VOICE_CALL, true))
        assertEquals(HookPolicy.STREAM_VOICE_CALL, HookPolicy.volumeKeyStream(false, HookPolicy.STREAM_VOICE_CALL, true))
        assertEquals(HookPolicy.STREAM_VOICE_CALL, HookPolicy.volumeKeyStream(true, HookPolicy.STREAM_VOICE_CALL, false))
        // 铃声等其他流不动
        assertEquals(2, HookPolicy.volumeKeyStream(true, 2, true))
    }

    @Test
    fun playerVolumeScalesUpToOriginalOnly() {
        assertEquals(1f, HookPolicy.playerVolume(null), 1e-6f)
        assertEquals(0.5f, HookPolicy.playerVolume(0.5f), 1e-6f)
        // 超过 100% 的部分走数字增益，轨道音量封顶 1
        assertEquals(1f, HookPolicy.playerVolume(5f), 1e-6f)
        // 下限避免误拖到 0 导致通话无声
        assertEquals(Config.MIN_CALL_VOLUME, HookPolicy.playerVolume(0f), 1e-6f)
    }

    @Test
    fun configAndStatusCarryCallVolume() {
        val config = Config(callVolume = 0.6f)
        assertEquals(0.6f, ConfigCodec.decode(ConfigCodec.encode(config)).callVolume!!, 1e-6f)
        assertNull(ConfigCodec.decode(ConfigCodec.encode(Config())).callVolume)
        // 上限 500%，越界值视为未设置
        assertEquals(5f, ConfigCodec.decode("""{"callVolume":5.0}""").callVolume!!, 1e-6f)
        assertEquals(3f, ConfigCodec.decode("""{"callVolume":3.0}""").callVolume!!, 1e-6f)
        assertNull(ConfigCodec.decode("""{"callVolume":5.5}""").callVolume)
        assertNull(ConfigCodec.decode("""{"callVolume":0.0}""").callVolume)
        val status = HookStatus(3, emptyList(), 0, emptyList(), callVolume = 0.42f)
        assertEquals(0.42f, HookStatus.decode(status.encode())!!.callVolume!!, 1e-6f)
        assertNull(HookStatus.decode(HookStatus(3, emptyList(), 0, emptyList()).encode())!!.callVolume)
    }

    @Test
    fun boostOnlyAboveHundredPercentAndCapped() {
        assertEquals(0, HookPolicy.boostMillibels(null))
        assertEquals(0, HookPolicy.boostMillibels(1f))
        // 250% ≈ +7.96 dB
        assertEquals(796, HookPolicy.boostMillibels(2.5f))
        // 500% ≈ +13.98 dB，超出上限按上限算
        assertEquals(1398, HookPolicy.boostMillibels(5f))
        assertEquals(1398, HookPolicy.boostMillibels(9f))
        assertEquals(602, HookPolicy.boostMillibels(2f))
    }

    /** 只压低音乐、游戏与未标注用途的声音；通话、铃声、通知、闹钟、导航不动。 */
    @Test
    fun duckOnlyMediaAndGame() {
        assertTrue(HookPolicy.shouldDuck(0))
        assertTrue(HookPolicy.shouldDuck(1))
        assertTrue(HookPolicy.shouldDuck(14))
        // VOICE_COMMUNICATION=2, ALARM=4, NOTIFICATION=5, NOTIFICATION_RINGTONE=6, ASSISTANCE_NAVIGATION_GUIDANCE=12
        listOf(2, 4, 5, 6, 12).forEach { assertFalse("usage=$it", HookPolicy.shouldDuck(it)) }
    }

    @Test
    fun mediaDuckSurvivesConfigAndStatus() {
        assertEquals(0.3f, ConfigCodec.decode(ConfigCodec.encode(Config(mediaDuck = 0.3f))).mediaDuck!!, 1e-6f)
        assertEquals(0f, ConfigCodec.decode("""{"mediaDuck":0}""").mediaDuck!!, 1e-6f)
        assertNull(ConfigCodec.decode("""{"mediaDuck":1.5}""").mediaDuck)
        assertNull(ConfigCodec.decode(ConfigCodec.encode(Config())).mediaDuck)
        val status = HookStatus(6, emptyList(), 0, emptyList(), mediaDuck = 0.25f)
        assertEquals(0.25f, HookStatus.decode(status.encode())!!.mediaDuck!!, 1e-6f)
    }

    /** 复现刷视频：通话中新出现的播放器必须立即压低，否则会先响一下再降下去。 */
    @Test
    fun newPlayersDuckInstantlyAfterCallStart() {
        // 通话开始时第一次压低：渐变
        assertFalse(HookPolicy.duckInstantly(previousLevel = null, callDuckStarted = false))
        // 通话中途刷到下一个视频，新播放器：立即到位
        assertTrue(HookPolicy.duckInstantly(previousLevel = null, callDuckStarted = true))
        // 已压低的播放器调整比例：渐变接续
        assertFalse(HookPolicy.duckInstantly(previousLevel = 0.3f, callDuckStarted = true))
    }
}
