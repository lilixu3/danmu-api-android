package com.example.danmuapiapp.data.service

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ShizukuRuntimeTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun standardRemovalDoesNotReconnect() = runBlocking {
        var removals = 0
        stopShizukuService<Any>(
            remove = { removals++ },
            peek = { error("unexpected lookup") },
            destroy = { error("unexpected destroy") }
        )
        assertEquals(1, removals)
    }

    @Test fun stellarRemovalDestroysOnlyTheExistingService() = runBlocking {
        val running = Any()
        val stopped = mutableListOf<Any>()
        for (service in listOf(running, null)) {
            stopShizukuService(
                remove = { throw IllegalArgumentException("conn or args is null") },
                peek = { service },
                destroy = { stopped.add(it) }
            )
        }
        assertEquals(listOf(running), stopped)
    }

    @Test fun unrelatedRemovalErrorsDoNotTriggerStellarFallback() {
        for (failure in listOf(SecurityException("permission denied"), IllegalArgumentException("invalid tag"))) {
            val thrown = assertThrows(RuntimeException::class.java) {
                runBlocking {
                    stopShizukuService<Any>(
                        remove = { throw failure },
                        peek = { error("unexpected lookup") },
                        destroy = { error("unexpected destroy") }
                    )
                }
            }
            assertSame(failure, thrown)
        }
    }

    @Test fun failedStellarDestroyIsReported() {
        val failure = IllegalStateException("destroy failed")
        val thrown = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                stopShizukuService(
                    remove = { throw IllegalArgumentException("conn or args is null") },
                    peek = { Any() },
                    destroy = { throw failure }
                )
            }
        }
        assertSame(failure, thrown)
    }

    private fun stream(vararg files: Pair<String, ByteArray>): DataInputStream {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            for ((name, content) in files) {
                out.writeUTF(name)
                out.writeLong(content.size.toLong())
                out.write(content)
            }
            out.writeUTF("")
        }
        return DataInputStream(bytes.toByteArray().inputStream())
    }

    @Test fun nestedFilesAndMultipleBuffersSurviveThePipe() {
        val project = temp.newFolder()
        val code = ByteArray(200000) { it.toByte() }
        val path = "node_modules/example/index.js"
        unpackRuntime(stream("main.js" to byteArrayOf(), path to code), project)
        assertArrayEquals(code, File(project, path).readBytes())
    }

    @Test fun pathTraversalAndDuplicateFilesAreRejected() {
        val project = temp.newFolder()
        val entry = "main.js" to byteArrayOf(9)
        for (path in listOf("../escape", "/escape", "core/../../escape", "core\\..\\..\\escape")) {
            assertThrows(IllegalArgumentException::class.java) {
                unpackRuntime(stream(path to byteArrayOf(1)), project)
            }
        }
        assertFalse(File(temp.root, "escape").exists())
        assertThrows(IllegalStateException::class.java) { unpackRuntime(stream(entry, entry), project) }
    }

    @Test fun incompleteTransferCannotStartNode() {
        assertThrows(EOFException::class.java) {
            unpackRuntime(DataInputStream(byteArrayOf(0).inputStream()), temp.newFolder())
        }
        assertThrows(IllegalStateException::class.java) {
            unpackRuntime(stream("other.js" to byteArrayOf()), temp.newFolder())
        }
    }
}
