package org.servobrowser.engine

import java.io.File

class NormalEngineService : BaseEngineService() {
    override val temporaryStorage: Boolean = false

    override fun resolveConfigDir(): File {
        return File(filesDir, "servo_normal").apply { mkdirs() }
    }
}
