package com.playertwo.controlegithub

internal fun MergeReadingPhase.queueReading(): QueueReading? =
    when (this) {
        MergeReadingPhase.Loading -> null
        is MergeReadingPhase.Loaded -> queueReading(snapshot)
        is MergeReadingPhase.Offline -> cached?.copy(automation = null)?.let(::queueReading) ?: unreadQueueReading(this)
        is MergeReadingPhase.Failed -> unreadQueueReading(this)
    }

private fun unreadQueueReading(phase: MergeReadingPhase): QueueReading {
    val summary = summarizeMerge(phase)
    val conclusion = requireNotNull(summary.conclusion)
    return QueueReading(QueueReadingState.UNKNOWN, conclusion.label, summary.message)
}
