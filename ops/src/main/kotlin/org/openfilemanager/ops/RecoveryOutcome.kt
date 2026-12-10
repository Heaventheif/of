package org.openfilemanager.ops
sealed interface RecoveryOutcome {
    data object NoPending : RecoveryOutcome
    data class Recovered(val count: Int) : RecoveryOutcome
    data class Partial(val recovered: Int, val suspects: Int) : RecoveryOutcome
    data class Failed(val cause: Throwable) : RecoveryOutcome
    data object Cancelled : RecoveryOutcome
}
