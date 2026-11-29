package dev.micbypass.system

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ReflectTest {
    /** 回归：缺失的方法以前会让 ConcurrentHashMap.getOrPut 存入 null 而抛 NPE（Android 10/11 冷启动崩溃）。 */
    @Test
    fun missingMethodReturnsNullRepeatedly() {
        repeat(2) { assertNull(Reflect.method(String::class.java, "setPreferredDeviceForCapturePreset", Int::class.javaPrimitiveType!!)) }
        assertFalse(Reflect.has(String::class.java, "noSuchMethod"))
    }

    @Test
    fun existingMethodIsFound() {
        assertNotNull(Reflect.method(String::class.java, "length"))
        assertNotNull(Reflect.method(String::class.java, "length"))
    }
}
