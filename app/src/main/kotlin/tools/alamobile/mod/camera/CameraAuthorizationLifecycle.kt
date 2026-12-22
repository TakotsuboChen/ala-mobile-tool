// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

/** Drops background results from previous Activity starts, and asks once per installed identity. */
internal class CameraAuthorizationLifecycle {
    private var generation = 0
    private var active = false
    private var offered: String? = null

    fun start(): Int {
        active = true
        return ++generation
    }

    fun stop() { active = false }

    fun offer(generation: Int, identity: String?): Boolean {
        if (!active || generation != this.generation || identity == null || identity == offered) return false
        offered = identity
        return true
    }
}
