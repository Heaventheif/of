package org.openfilemanager.ops

/**
 * The single operation-lifecycle transition table (see OP_LIFECYCLE.md
 * in the ops module root). [OpStateBoard] enforces it: illegal
 * transitions are ignored so a stale/duplicated signal can never
 * resurrect or rewrite a finished operation's board entry.
 */
object OpLifecycle {

    fun canTransition(from: OpPhase?, to: OpPhase): Boolean = when (from) {
        // Creation (or first observation, e.g. OpsCenter.onSurfaced
        // projecting a journal record onto the board).
        null -> true
        // Queued work may activate, finish in any terminal state
        // (including cancelled-while-queued and rejected), or stay queued.
        OpPhase.QUEUED -> true
        // Active work may refresh itself or reach any terminal state,
        // but never goes back to queued.
        OpPhase.ACTIVE -> to != OpPhase.QUEUED
        // Terminal entries accept an idempotent same-phase refresh
        // (outcome/message update) and an explicit re-queue, which is
        // how resume re-enters the lifecycle. They never overwrite a
        // different terminal outcome and never jump straight to ACTIVE.
        else -> to == from || to == OpPhase.QUEUED
    }
}
