# Operation lifecycle state machine

One state machine for a file operation, from admission to a surfaced,
acknowledged result. Enforced by `OpLifecycle.canTransition` +
`OpStateBoard` (in-memory execution phases) and by the durable journal
in `:core` (`OpState`/`ItemState`). This document is the contract both
implementations follow; `OpLifecycleTest` pins the transition table.

## Execution phases (`OpPhase`, in-memory board)

`QUEUED → ACTIVE → {FINISHED | FAILED | CANCELLED | INTERRUPTED}`,
plus `REJECTED` for admissions that never ran, and re-queue for resume.

| From | Allowed transitions |
|---|---|
| *(none)* | any (creation, or first observation of a journal record) |
| `QUEUED` | `QUEUED` (refresh), `ACTIVE`, any terminal |
| `ACTIVE` | `ACTIVE` (refresh: label/progress), any terminal |
| terminal (`FINISHED`/`FAILED`/`CANCELLED`/`INTERRUPTED`/`REJECTED`) | same terminal phase (idempotent outcome/message refresh), or `QUEUED` (explicit re-queue = resume) |

Forbidden: terminal → a *different* terminal; terminal → `ACTIVE`
directly; `ACTIVE` → `QUEUED`. `OpStateBoard` silently ignores illegal
transitions (first terminal outcome wins; resume must re-queue first).

## Who owns what

| State | Owner | Durable? |
|---|---|---|
| Execution phase (`OpPhase`), label, progress, outcome, message | `OpStateBoard` (via `OrchestratorHub`) | no — rebuilt per process |
| Admission (queue-full / duplicate `opId`) | `OpAdmissions` (limit from `OpQueueConfig.queueCapacity`) | no |
| Queue entry order + execution | `FileOpOrchestrator` (single-flight channel) | pending requests in `PendingRequestStore` |
| Stop/cancel flags | `QueueCancelState` (queue generation) + per-op stop set in `OpsCenter` | no |
| Conflict dialog | `OpsCenter.conflict` (`PendingConflict`) | no |
| Progress strip | `OpsCenter.progress` | no |
| Result surfacing + ack | `ResultDeliveryBoard` + `ResultAckStore` (`ops/results-acked`) | yes (acks) |
| Result inbox window | `OpResultInbox` (bounded, session-only) | no |
| Op/item records, finish message | `:core` journal (`FileOpJournal`) | yes |
| Recoverable list after process death | `OpsCenter.recoverable` (projected from journal) | derived |

## Flow

1. **Submit** — `FileOpOrchestrator.submit`: duplicate `opId` or full
   channel → `REJECTED` on the board + result published. Otherwise
   `QUEUED` (board), entry enqueued.
2. **Run** — settle loop: `ACTIVE`, wake lock acquired by the service
   hooks, engine/archive executes, progress published.
3. **Finish** — exactly one terminal transition per execution
   (FINISHED/FAILED/CANCELLED/INTERRUPTED), outcome published,
   admissions released, journal pruned, recovery check requested.
4. **Surface** — `ResultDeliveryBoard` publishes the result (message
   resolved via `OpsTextProvider`); the shell shows it and acknowledges
   (`acknowledgeResult`), which clears the board entry
   (`onResultAcknowledged`). Unacknowledged results stay in the journal
   and re-surface on the next scan — never auto-acked, never dropped.
5. **Resume** — a terminal entry may be re-queued (`QUEUED`) by an
   explicit resume request; the journal record drives the engine.
   Process death leaves the journal `RUNNING`/`INTERRUPTED`; on next
   start the board is empty and `OpsCenter.refreshRecoverable()`
   projects recoverable ops from the journal.

## Configuration

All queue limits live in `OpQueueConfig` (`queueCapacity`,
`wakeLockTimeoutMs`, `stalePendingMs`, `conflictTimeoutMs`,
`conflictRefreshMs`), owned by `OpsCenter` and passed to the
orchestrator/service. Defaults are the historical constants.
