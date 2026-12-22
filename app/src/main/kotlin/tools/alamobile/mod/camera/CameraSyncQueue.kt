// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import java.util.concurrent.Executor

/** Keeps one running and one latest queued task per key, including across overlay recreation. */
internal class CameraSyncQueue(private val executor: Executor) {
    private val waiting = mutableMapOf<String, () -> Unit>()
    private val scheduled = mutableSetOf<String>()

    fun offer(key: String, task: () -> Unit) {
        val start = synchronized(this) {
            waiting[key] = task
            scheduled.add(key)
        }
        if (start) schedule(key)
    }

    private fun schedule(key: String) {
        executor.execute {
            val task = synchronized(this) { waiting.remove(key) }
            try {
                task?.invoke()
            } finally {
                val again = synchronized(this) {
                    if (key in waiting) true
                    else {
                        scheduled.remove(key)
                        false
                    }
                }
                if (again) schedule(key)
            }
        }
    }
}