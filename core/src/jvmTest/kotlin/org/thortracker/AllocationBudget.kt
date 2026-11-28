package org.thortracker

import java.lang.management.ManagementFactory

/**
 * How many bytes a measured frame (or call) of a Cartridge allocation test may allocate.
 *
 * The rule is none: the Deck and Brick redraw every vsync on Kotlin/Native, which allocates everything the code asks
 * for. The JVM's interpreter (`-Xint`) does the same, so there the budget is 0. The just-in-time compiler removes
 * most allocations by escape analysis, but when it later deoptimizes a method it rebuilds the objects it had removed
 * and charges them to the thread, a few tens of bytes a frame at random; on a busy CI runner that happens often
 * enough to fail a 0 budget even over the least of several rounds. So under the JIT the budget is a small slack that
 * still catches what usually goes wrong (a string, a list, an iterator built every frame), and the interpreter run
 * (scratch `xint.sh`, or `-Xint` on the test JVM) is the one that proves 0.
 */
object AllocationBudget {
    val interpreted: Boolean = ManagementFactory.getRuntimeMXBean().inputArguments.any { it == "-Xint" }

    /** Bytes a frame or call may allocate in this JVM. */
    val bytes: Long = if (interpreted) 0L else 64L
}
