package org.spotube.spotube.spottyfly

/**
 * What a playlist kept in step with a service has to change on each side. Songs are compared by the
 * service's ids, as sets: order and repeats aren't carried across.
 */
data class SyncPlan(
    val addThere: List<String> = emptyList(),
    val removeThere: List<String> = emptyList(),
    val addHere: List<String> = emptyList(),
    val removeHere: List<String> = emptyList(),
) {
    val isEmpty get() = addThere.isEmpty() && removeThere.isEmpty() && addHere.isEmpty() && removeHere.isEmpty()
}

/**
 * Compares both sides with [base], the songs they shared after the last sync. With no base (first
 * sync) nothing is removed and each side gains what the other has.
 */
fun syncPlan(base: Collection<String>, here: Collection<String>, there: Collection<String>): SyncPlan {
    val before = base.toSet()
    val local = here.toSet()
    val remote = there.toSet()
    // An empty answer is more likely a failed read than a playlist emptied by hand, so remove nothing.
    val trusted = remote.isNotEmpty() || before.isEmpty()
    return SyncPlan(
        addThere = (local - before - remote).toList(),
        removeThere = if (trusted) (before - local).filter { it in remote } else emptyList(),
        addHere = (remote - before - local).toList(),
        removeHere = if (trusted) (before - remote).filter { it in local } else emptyList(),
    )
}
