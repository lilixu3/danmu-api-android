package com.example.danmuapiapp.data.service

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ShizukuRuntimeTest {
    @get:Rule val temp = TemporaryFolder()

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
