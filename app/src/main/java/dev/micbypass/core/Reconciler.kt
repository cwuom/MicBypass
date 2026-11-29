package dev.micbypass.core

/** BluetoothProfile.CONNECTION_POLICY_* */
object ConnectionPolicy {
    const val UNKNOWN = -1
    const val FORBIDDEN = 0
    const val ALLOWED = 100

    /** setConnectionPolicy 只接受 ALLOWED/FORBIDDEN，UNKNOWN 恢复时按系统默认的允许处理。 */
    fun restoreTarget(original: Int): Int = if (original == FORBIDDEN) FORBIDDEN else ALLOWED
}

sealed interface Action {
    val key: ProfileKey

    data class Block(override val key: ProfileKey) : Action
    data class Restore(override val key: ProfileKey, val policy: Int) : Action
}

object Reconciler {
    /**
     * @param applied 已由本应用改成 FORBIDDEN 的 profile -> 改之前的原始策略
     * 先恢复后屏蔽：换耳机或切规则时尽快把不该屏蔽的通道还给系统。
     */
    fun plan(desired: Set<ProfileKey>, applied: Map<ProfileKey, Int>): List<Action> {
        val restores = applied
            .filterKeys { it !in desired }
            .map { (key, original) -> Action.Restore(key, ConnectionPolicy.restoreTarget(original)) }
            .sortedWith(compareBy({ it.key.address }, { it.key.profile }))
        val blocks = desired
            .filter { it !in applied }
            .map { Action.Block(it) }
            .sortedWith(compareBy({ it.key.address }, { it.key.profile }))
        return restores + blocks
    }
}
