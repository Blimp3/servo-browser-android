package org.servobrowser.engine

import java.io.File
import java.util.UUID

class PrivateEngineService : BaseEngineService() {
    override val temporaryStorage: Boolean = true

    override fun resolveConfigDir(): File {
        // Sweep any stale private folders from prior abnormal exits before starting a new session.
        cacheDir.listFiles { f -> f.isDirectory && f.name.startsWith("servo_private_") }
            ?.forEach { it.deleteRecursively() }
        return File(cacheDir, "servo_private_${UUID.randomUUID()}").apply { mkdirs() }
    }
}
