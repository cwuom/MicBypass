package dev.micbypass.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ReconcilerTest {
    private val hfp = ProfileKey("AA", BtProfile.HFP)
    private val le = ProfileKey("AA", BtProfile.LE_AUDIO)
    private val other = ProfileKey("BB", BtProfile.HFP)

    @Test
    fun blocksNewKeysAndSkipsAlreadyApplied() {
        val plan = Reconciler.plan(setOf(hfp, le), mapOf(hfp to ConnectionPolicy.ALLOWED))
        assertEquals(listOf(Action.Block(le)), plan)
    }

    @Test
    fun restoresBeforeBlocking() {
        val plan = Reconciler.plan(setOf(other), mapOf(hfp to ConnectionPolicy.ALLOWED))
        assertEquals(listOf(Action.Restore(hfp, ConnectionPolicy.ALLOWED), Action.Block(other)), plan)
    }

    @Test
    fun restoreKeepsUserForbiddenPolicy() {
        val plan = Reconciler.plan(emptySet(), mapOf(hfp to ConnectionPolicy.FORBIDDEN))
        assertEquals(listOf(Action.Restore(hfp, ConnectionPolicy.FORBIDDEN)), plan)
    }

    @Test
    fun unknownOriginalRestoresToAllowed() {
        // setConnectionPolicy 拒绝 UNKNOWN，必须映射成 ALLOWED
        assertEquals(ConnectionPolicy.ALLOWED, ConnectionPolicy.restoreTarget(ConnectionPolicy.UNKNOWN))
        // Android 10 的 PRIORITY_AUTO_CONNECT(1000) 同样恢复为允许
        assertEquals(ConnectionPolicy.ALLOWED, ConnectionPolicy.restoreTarget(1000))
    }

    @Test
    fun steadyStateProducesNoActions() {
        assertEquals(emptyList<Action>(), Reconciler.plan(setOf(hfp), mapOf(hfp to ConnectionPolicy.ALLOWED)))
    }
}
