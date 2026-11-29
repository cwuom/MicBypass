package dev.micbypass.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ConfigCodecTest {
    @Test
    fun roundTripsFullConfig() {
        val config = Config(
            enabled = true,
            mode = WorkMode.REGULAR,
            restoreOnTelephonyCall = false,
            targetApps = setOf("com.a", "com.b"),
            routing = RoutingConfig(OutputTarget.BLUETOOTH, InputTarget.USB_MIC),
            voipKeepA2dp = false,
            callVolume = 2.5f,
            mediaDuck = 0.2f,
        )
        assertEquals(config, ConfigCodec.decode(ConfigCodec.encode(config)))
    }

    @Test
    fun corruptOrUnknownValuesFallBackToDefaults() {
        assertEquals(Config(), ConfigCodec.decode("{not json"))
        assertEquals(Config(), ConfigCodec.decode(null))
        val decoded = ConfigCodec.decode("""{"mode":"FUTURE","routing":{"input":"???"},"callVolume":9}""")
        assertEquals(WorkMode.XPOSED, decoded.mode)
        assertEquals(InputTarget.SYSTEM, decoded.routing.input)
        assertNull(decoded.callVolume)
    }

    /** 0.7 及以前：hookEnabled=false 迁移为常规模式，逐设备 rules 与 communicationOutput 丢弃。 */
    @Test
    fun migratesLegacyConfig() {
        val legacy = """{"enabled":true,"hookEnabled":false,"rules":[{"address":"AA","mode":"ALWAYS"}],
            "routing":{"mediaOutput":"SYSTEM","communicationOutput":"BLUETOOTH","input":"BUILTIN_MIC"}}"""
        val decoded = ConfigCodec.decode(legacy)
        assertEquals(WorkMode.REGULAR, decoded.mode)
        assertEquals(RoutingConfig(OutputTarget.SYSTEM, InputTarget.BUILTIN_MIC), decoded.routing)
        val encoded = ConfigCodec.encode(decoded)
        assertFalse(encoded.contains("communicationOutput"))
        assertFalse(encoded.contains("rules"))
        assertEquals(WorkMode.XPOSED, ConfigCodec.decode("""{"enabled":true}""").mode)
    }

    @Test
    fun roundTripsAppliedBlocks() {
        val applied = mapOf(
            ProfileKey("AA", BtProfile.HFP) to ConnectionPolicy.UNKNOWN,
            ProfileKey("BB", BtProfile.LE_AUDIO) to ConnectionPolicy.FORBIDDEN,
        )
        assertEquals(applied, ConfigCodec.decodeApplied(ConfigCodec.encodeApplied(applied)))
        assertEquals(emptyMap<ProfileKey, Int>(), ConfigCodec.decodeApplied("[{\"address\":\"AA\",\"profile\":\"NOPE\"}]"))
    }
}
