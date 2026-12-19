package com.bimmerpulse.data.logging

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Packs log files into one zip so they can be shared in a single attachment. Pure JVM. */
object LogArchiver {

    /** Writes [files] into [target] (replacing it) and returns it; entries keep the file names. */
    fun zip(files: List<File>, target: File): File {
        target.parentFile?.mkdirs()
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            files.filter { it.isFile }.distinctBy { it.name }.forEach { file ->
                zip.putNextEntry(ZipEntry(file.name).apply { time = file.lastModified() })
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return target
    }
}
