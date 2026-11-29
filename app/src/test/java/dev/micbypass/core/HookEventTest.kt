package dev.micbypass.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HookEventTest {
    @Test
    fun keyRoundTripsThroughLogBufferLine() {
        val key = HookEvent.key(HookEvent.Kind.ROUTE, "com.tencent.mobileqq", DeviceTypes.BLUETOOTH_SCO, "startBluetoothSco()")
        val lines = LogBuffer.append(LogBuffer.append(emptyList(), "10:00:00", key, 10), "10:00:04", key, 10)
        val event = HookEvent.fromLine(lines.single())
        assertEquals(HookEvent("10:00:04", HookEvent.Kind.ROUTE, "com.tencent.mobileqq", DeviceTypes.BLUETOOTH_SCO, "startBluetoothSco()", 2), event)
    }

    @Test
    fun callEventHasNoDeviceOrSource() {
        val event = HookEvent.fromLine(LogLine("10:00:00", HookEvent.key(HookEvent.Kind.CALL, "com.whatsapp")))
        assertEquals(HookEvent.Kind.CALL, event.kind)
        assertEquals("com.whatsapp", event.pkg)
        assertNull(event.device)
        assertNull(event.source)
    }

    @Test
    fun unknownLineBecomesRaw() {
        val event = HookEvent.fromLine(LogLine("10:00:00", "something else"))
        assertEquals(HookEvent.Kind.RAW, event.kind)
        assertEquals("something else", event.raw)
    }

    @Test
    fun jsonRoundTrip() {
        val event = HookEvent("10:00:00", HookEvent.Kind.ROUTE, "a.b", DeviceTypes.BLE_HEADSET, "setCommunicationDevice", 5)
        assertEquals(event, HookEvent.fromJson(JSONObject(event.toJson().toString())))
    }

    /** v6 及更早的 hook 回传的是格式化好的中文字符串，升级应用但还没重启时仍要能显示。 */
    @Test
    fun legacyStringEventsDecodeAsRaw() {
        val json = JSONObject().put("v", 6).put("events", JSONArray(listOf("12:00:00  拦截 QQ 切换到扬声器")))
        val status = HookStatus.decode(json.toString())!!
        assertEquals(listOf(HookEvent("", HookEvent.Kind.RAW, raw = "12:00:00  拦截 QQ 切换到扬声器")), status.events)
    }
}
