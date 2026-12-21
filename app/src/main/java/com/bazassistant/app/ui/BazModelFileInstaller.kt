package com.bazassistant.app.ui

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/**
 * Installs a model from a user-selected stream without destroying the last working copy.
 * The temporary and backup files live beside the target so renames stay on one filesystem.
 */
object BazModelFileInstaller {
    @Synchronized
    fun install(
        input: InputStream,
        target: File,
        maxBytes: Long,
        validationError: String,
        validate: (File) -> Boolean
    ) {
        require(maxBytes > 0L) { "Максимальный размер файла должен быть положительным." }
        val parent = target.parentFile
            ?: throw IllegalArgumentException("У файла модели отсутствует родительская папка.")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IllegalStateException("Не удалось создать папку для файла модели.")
        }

        val temporary = File(parent, target.name + ".part")
        val backup = File(parent, target.name + ".previous")
        try {
            // Recover from a process interruption between moving the old file and the new one.
            if (!target.exists() && backup.exists() && !backup.renameTo(target)) {
                throw IllegalStateException("Не удалось восстановить предыдущую рабочую версию ${target.name}.")
            }
            if (target.exists() && backup.exists() && !backup.delete()) {
                throw IllegalStateException("Не удалось очистить старую резервную копию ${target.name}.")
            }

            input.use { source ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        if (count == 0) {
                            // Some custom/content-provider streams may legally make no progress
                            // on a bulk read. Fall back to a single-byte read rather than spin.
                            val singleByte = source.read()
                            if (singleByte < 0) break
                            total += 1L
                            if (total > maxBytes) {
                                throw IllegalArgumentException("Файл ${target.name} превышает допустимый размер.")
                            }
                            output.write(singleByte)
                            continue
                        }
                        total += count
                        if (total > maxBytes) {
                            throw IllegalArgumentException("Файл ${target.name} превышает допустимый размер.")
                        }
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }

            if (!validate(temporary)) throw IllegalArgumentException(validationError)

            val hadPrevious = target.exists()
            if (hadPrevious && !target.renameTo(backup)) {
                throw IllegalStateException("Не удалось сохранить предыдущую версию ${target.name}.")
            }
            if (!temporary.renameTo(target)) {
                val restored = !hadPrevious || backup.renameTo(target)
                throw IllegalStateException(
                    if (restored) {
                        "Не удалось установить ${target.name}; предыдущая версия восстановлена."
                    } else {
                        "Не удалось установить ${target.name} и восстановить резервную копию."
                    }
                )
            }
            if (backup.exists()) runCatching { backup.delete() }
        } catch (error: Exception) {
            runCatching { temporary.delete() }
            if (!target.exists() && backup.exists()) runCatching { backup.renameTo(target) }
            throw error
        } finally {
            if (temporary.exists()) runCatching { temporary.delete() }
        }
    }
}
