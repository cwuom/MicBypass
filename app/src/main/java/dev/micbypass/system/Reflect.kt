package dev.micbypass.system

import java.lang.reflect.Method

/** 系统 API / 隐藏 API 的反射入口；Application 启动时已通过 HiddenApiBypass 放开限制。 */
internal object Reflect {
    // ConcurrentHashMap 不接受 null 值：缺失的方法用 Optional 缓存，否则 getOrPut 会抛 NPE
    private val cache = java.util.concurrent.ConcurrentHashMap<String, java.util.Optional<Method>>()

    fun method(cls: Class<*>, name: String, vararg params: Class<*>): Method? {
        val key = cls.name + "#" + name + params.joinToString(",", "(", ")") { it.name }
        return cache.getOrPut(key) {
            val found = runCatching { cls.getMethod(name, *params) }
                .recoverCatching { cls.getDeclaredMethod(name, *params).apply { isAccessible = true } }
                .getOrNull()
            java.util.Optional.ofNullable(found)
        }.orElse(null)
    }

    fun call(target: Any, name: String, vararg args: Pair<Class<*>, Any?>): Result<Any?> {
        val m = method(target.javaClass, name, *args.map { it.first }.toTypedArray())
            ?: return Result.failure(NoSuchMethodException("${target.javaClass.name}#$name"))
        return runCatching { m.invoke(target, *args.map { it.second }.toTypedArray()) }
            .recoverCatching { throw (it as? java.lang.reflect.InvocationTargetException)?.targetException ?: it }
    }

    fun has(cls: Class<*>, name: String, vararg params: Class<*>) = method(cls, name, *params) != null
}
