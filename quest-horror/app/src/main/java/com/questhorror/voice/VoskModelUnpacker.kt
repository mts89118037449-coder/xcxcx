package com.questhorror.voice

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Распаковывает встроенную офлайн-модель Vosk из assets один раз при первом запуске.
 * Снимает корневую папку «vosk-model-small-ru-0.22/» из путей архива.
 */
object VoskModelUnpacker {

    private const val ASSET_ZIP = "vosk-model-small-ru-0.22.zip"
    private const val ROOT_PREFIX = "vosk-model-small-ru-0.22/"
    private const val TARGET_DIR = "vosk-model-ru"
    private const val MARKER_FILE = ".ready-0.22"

    fun ensureUnpacked(context: Context, onProgress: (String) -> Unit = {}): File? {
        val target = File(context.filesDir, TARGET_DIR)
        val marker = File(target, MARKER_FILE)
        if (marker.isFile && File(target, "am/final.mdl").isFile) {
            return target
        }

        return runCatching {
            onProgress("Подготовка офлайн-слуха Muse…")
            if (target.exists()) target.deleteRecursively()
            target.mkdirs()

            val buffer = ByteArray(32 * 1024)
            context.assets.open(ASSET_ZIP).use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val rel = entry.name.removePrefix(ROOT_PREFIX)
                        if (rel.isNotBlank() && !rel.contains("..")) {
                            val outFile = File(target, rel)
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    while (true) {
                                        val read = zis.read(buffer)
                                        if (read <= 0) break
                                        fos.write(buffer, 0, read)
                                    }
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            marker.writeText("ok")
            onProgress("Офлайн-модель готова")
            target
        }.getOrNull()
    }
}
