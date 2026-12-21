package com.bazassistant.app.ui

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BazModelFileInstallerTest {
    @Test
    fun validReplacementCommitsAndRemovesBackup() {
        val directory = Files.createTempDirectory("baz-model-install").toFile()
        try {
            val target = File(directory, "model.onnx").apply { writeText("old-good-model") }

            BazModelFileInstaller.install(
                input = ByteArrayInputStream("new-good-model".toByteArray()),
                target = target,
                maxBytes = 100,
                validationError = "invalid",
                validate = { it.readText() == "new-good-model" }
            )

            assertEquals("new-good-model", target.readText())
            assertFalse(File(directory, "model.onnx.previous").exists())
            assertFalse(File(directory, "model.onnx.part").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun invalidReplacementPreservesPreviousWorkingFile() {
        val directory = Files.createTempDirectory("baz-model-invalid").toFile()
        try {
            val target = File(directory, "model.onnx").apply { writeText("old-good-model") }

            try {
                BazModelFileInstaller.install(
                    input = ByteArrayInputStream("bad-model".toByteArray()),
                    target = target,
                    maxBytes = 100,
                    validationError = "invalid model",
                    validate = { false }
                )
                throw AssertionError("Invalid replacement must be rejected")
            } catch (expected: IllegalArgumentException) {
                assertEquals("invalid model", expected.message)
            }

            assertEquals("old-good-model", target.readText())
            assertFalse(File(directory, "model.onnx.part").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun oversizedReplacementIsRejectedWithoutChangingExistingFile() {
        val directory = Files.createTempDirectory("baz-model-oversize").toFile()
        try {
            val target = File(directory, "model.onnx").apply { writeText("old-good-model") }

            try {
                BazModelFileInstaller.install(
                    input = ByteArrayInputStream(ByteArray(101)),
                    target = target,
                    maxBytes = 100,
                    validationError = "invalid model",
                    validate = { true }
                )
                throw AssertionError("Oversized replacement must be rejected")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("превышает допустимый размер"))
            }

            assertEquals("old-good-model", target.readText())
            assertFalse(File(directory, "model.onnx.part").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun continuesWhenInputStreamBulkReadMakesNoProgress() {
        val directory = Files.createTempDirectory("baz-model-zero-read").toFile()
        try {
            val payload = "valid-model-data".toByteArray()
            val delegate = ByteArrayInputStream(payload)
            val input = object : java.io.InputStream() {
                private var firstBulkRead = true

                override fun read(): Int = delegate.read()

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (firstBulkRead) {
                        firstBulkRead = false
                        return 0
                    }
                    return delegate.read(buffer, offset, length)
                }
            }
            val target = File(directory, "model.onnx")

            BazModelFileInstaller.install(
                input = input,
                target = target,
                maxBytes = payload.size.toLong(),
                validationError = "invalid",
                validate = { it.readBytes().contentEquals(payload) }
            )

            assertTrue(target.exists())
            assertEquals("valid-model-data", target.readText())
            assertFalse(File(directory, "model.onnx.part").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun recoversPreviousFileAfterInterruptedReplacement() {
        val directory = Files.createTempDirectory("baz-model-recovery").toFile()
        try {
            val target = File(directory, "model.onnx")
            File(directory, "model.onnx.previous").writeText("old-good-model")

            BazModelFileInstaller.install(
                input = ByteArrayInputStream("new-good-model".toByteArray()),
                target = target,
                maxBytes = 100,
                validationError = "invalid",
                validate = { it.readText() == "new-good-model" }
            )

            assertEquals("new-good-model", target.readText())
            assertFalse(File(directory, "model.onnx.previous").exists())
        } finally {
            directory.deleteRecursively()
        }
    }
}
