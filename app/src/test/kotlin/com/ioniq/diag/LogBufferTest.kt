package com.ioniq.diag

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.kotlin.mock
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LogBufferTest {

    private fun resetLogBufferForTest(tempDir: File): Context {
        val cls = LogBuffer::class.java
        fun field(name: String) = cls.getDeclaredField(name).apply { isAccessible = true }
        field("initialized").setBoolean(LogBuffer, false)
        field("writer").set(LogBuffer, null)
        field("sessionDir").set(LogBuffer, null)
        field("bytesWritten").setLong(LogBuffer, 0L)

        val ctx = mock<Context>()
        `when`(ctx.filesDir).thenReturn(tempDir)
        LogBuffer.initialize(ctx)
        return ctx
    }

    @Test
    fun concurrentMultiThreadAppendsAreThreadSafeAndBounded() {
        val tempDir = Files.createTempDirectory("logbuf_concurrent").toFile()
        try {
            resetLogBufferForTest(tempDir)
            val threads = 12
            val perThread = 80
            val pool = Executors.newFixedThreadPool(threads)
            val startGate = CountDownLatch(1)
            val doneGate = CountDownLatch(threads)
            val errors = java.util.Collections.synchronizedList(mutableListOf<Throwable>())

            repeat(threads) { t ->
                pool.submit {
                    try {
                        startGate.await()
                        repeat(perThread) { i ->
                            LogBuffer.append(android.util.Log.INFO, "Worker$t", "Message $i from worker $t")
                        }
                    } catch (e: Throwable) {
                        errors.add(e)
                    } finally {
                        doneGate.countDown()
                    }
                }
            }

            startGate.countDown()
            assertTrue(doneGate.await(10, TimeUnit.SECONDS))
            pool.shutdown()

            assertTrue("Expected zero concurrency errors, got: $errors", errors.isEmpty())
            val lines = LogBuffer.drain()
            assertEquals(500, lines.size) // bounded ring buffer
            assertTrue(LogBuffer.version.value >= (threads * perThread).toLong())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun rotatesSessionFileWhenExceedingSizeCap() {
        val tempDir = Files.createTempDirectory("logbuf_rotate").toFile()
        try {
            val ctx = resetLogBufferForTest(tempDir)
            // Force bytesWritten right at cap so the next append rotates session.log -> previous_run.log
            LogBuffer.append(android.util.Log.INFO, "BeforeRotate", "pre-rotation marker")
            LogBuffer::class.java.getDeclaredField("bytesWritten")
                .apply { isAccessible = true }
                .setLong(LogBuffer, LogBuffer.MAX_SESSION_BYTES + 1L)

            LogBuffer.append(android.util.Log.WARN, "AfterRotate", "post-rotation marker")

            val prev = LogBuffer.getPreviousRunLogs(ctx)
            assertNotNull("Expected previous_run.log after size-cap rotation", prev)
            assertTrue(prev!!.any { it.contains("pre-rotation marker") })

            val currentSession = File(tempDir, "logs/session.log").readText()
            assertTrue(currentSession.contains("Session rotated (size cap)"))
            assertTrue(currentSession.contains("post-rotation marker"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
