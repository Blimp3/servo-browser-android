package org.servobrowser.engine

import android.content.Context
import java.io.File

object FilterAssetExtractor {
    private const val ASSET_ROOT = "helium-filters"
    private const val MARKER_FILE = ".extracted_v1"

    fun ensureExtracted(context: Context): File {
        val targetRoot = File(context.filesDir, ASSET_ROOT)
        val marker = File(targetRoot, MARKER_FILE)
        if (marker.exists() && File(targetRoot, "resources.json").exists()) {
            return targetRoot
        }
        targetRoot.mkdirs()
        copyAssetDir(context, ASSET_ROOT, targetRoot)
        marker.writeText("ok")
        return targetRoot
    }

    private fun copyAssetDir(context: Context, assetPath: String, outDir: File) {
        val list = context.assets.list(assetPath) ?: return
        if (list.isEmpty()) {
            outDir.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                outDir.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            return
        }
        outDir.mkdirs()
        for (child in list) {
            copyAssetDir(context, "$assetPath/$child", File(outDir, child))
        }
    }
}
