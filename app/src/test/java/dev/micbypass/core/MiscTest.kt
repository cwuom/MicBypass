package dev.micbypass.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class MiscTest {
    @Test
    fun foregroundIsLatestResumedEvent() {
        val events = listOf(
            FgEvent("a", ForegroundTracker.ACTIVITY_RESUMED, 10),
            FgEvent("b", ForegroundTracker.ACTIVITY_RESUMED, 30),
            FgEvent("c", 2, 40),
        )
        assertEquals("b", ForegroundTracker.reduce("x", events))
        assertEquals("x", ForegroundTracker.reduce("x", emptyList()))
    }

    @Test
    fun devicePickRespectsPriority() {
        val bt = DeviceTypes.forOutput(OutputTarget.BLUETOOTH)
        assertEquals(DeviceTypes.BLUETOOTH_A2DP, DeviceTypes.pick(bt, listOf(DeviceTypes.BLE_HEADSET, DeviceTypes.BLUETOOTH_A2DP)))
        assertEquals(DeviceTypes.BLE_HEADSET, DeviceTypes.pick(bt, listOf(DeviceTypes.BUILTIN_SPEAKER, DeviceTypes.BLE_HEADSET)))
        assertNull(DeviceTypes.pick(DeviceTypes.forInput(InputTarget.SYSTEM), listOf(DeviceTypes.BUILTIN_MIC)))
        // 绝不能把 SCO 选成输出，否则又回到低音质
        assertTrue(OutputTarget.entries.none { DeviceTypes.BLUETOOTH_SCO in DeviceTypes.forOutput(it) })
    }

    @Test
    fun managerDetectionParsesLastLine() {
        assertEquals(ModuleSpec.RootManager.KERNELSU, ModuleSpec.parseManager("noise\nKERNELSU\n"))
        assertNull(ModuleSpec.parseManager("UNKNOWN"))
    }

    @Test
    fun permissionsXmlListsEveryPrivilegedPermission() {
        val xml = ModuleSpec.permissionsXml("dev.micbypass")
        ModuleSpec.PRIVILEGED_PERMISSIONS.forEach { assertTrue(xml.contains("name=\"$it\"")) }
        assertTrue(xml.contains("package=\"dev.micbypass\""))
    }

    /** 清单里 tools:ignore=ProtectedPermissions 的权限必须全部进白名单，否则 enforce 机型会卡开机。 */
    @Test
    fun manifestPrivilegedPermissionsMatchWhitelist() {
        val manifest = listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml")).first { it.exists() }
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(manifest)
        val nodes = doc.getElementsByTagName("uses-permission")
        val android = "http://schemas.android.com/apk/res/android"
        val tools = "http://schemas.android.com/tools"
        val protected = (0 until nodes.length).map { nodes.item(it) as org.w3c.dom.Element }
            .filter { it.getAttributeNS(tools, "ignore").contains("ProtectedPermissions") }
            .map { it.getAttributeNS(android, "name") }
            .toSet()
        assertEquals(ModuleSpec.PRIVILEGED_PERMISSIONS.toSet(), protected)
    }

    @Test
    fun installCommandsQuoteZipPath() {
        ModuleSpec.RootManager.entries.forEach {
            assertTrue(ModuleSpec.installCommand(it, "/data/x.zip").endsWith("'/data/x.zip'"))
        }
    }
}
