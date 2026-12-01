@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.thortracker.deck

import kotlinx.cinterop.*
import platform.posix.*
import org.thortracker.system.studio.StudioModularProfiles

internal object NativeModularProfile {
    val current = StudioModularProfiles.linux(Platform.NAME == "Brick Hammer / NextUI", productName())

    // sysfs / device-tree report virtual file sizes; read a bounded line instead of seeking to the end.
    private fun productName(): String? =
        readFirstLine("/sys/class/dmi/id/product_name") ?: readFirstLine("/proc/device-tree/model")

    private fun readFirstLine(path: String): String? {
        val file = fopen(path, "r") ?: return null
        return try {
            memScoped { fgets(allocArray<ByteVar>(128), 128, file)?.toKString()?.trim()?.takeIf { it.isNotEmpty() } }
        } finally { fclose(file) }
    }
}
