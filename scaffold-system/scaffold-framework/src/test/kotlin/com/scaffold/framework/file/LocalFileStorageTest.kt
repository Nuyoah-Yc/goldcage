package com.scaffold.framework.file

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path

class LocalFileStorageTest {

    @TempDir
    private lateinit var dir: Path

    @Test
    fun savesOpensAndDeletes() {
        val storage = LocalFileStorage(dir.toString())

        storage.save("abcd.txt", "内容".byteInputStream())

        assertThat(storage.open("abcd.txt")!!.contentAsByteArray).isEqualTo("内容".toByteArray())
        storage.delete("abcd.txt")
        storage.delete("abcd.txt")
        assertThat(storage.open("abcd.txt")).isNull()
    }

    @Test
    fun rejectsNamesOutsideTheRoot() {
        val storage = LocalFileStorage(dir.resolve("root").toString())
        for (name in listOf("../escape.txt", "../../../../etc/passwd", "..", "/etc/passwd", "a")) {
            assertThatThrownBy { storage.open(name) }.`as`(name).isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun failedWriteLeavesNoPartialFile() {
        val storage = LocalFileStorage(dir.toString())
        val broken = object : InputStream() {
            private var count = 0
            override fun read(): Int = if (count++ < 10) 'x'.code else throw IOException("连接中断")
        }

        assertThatThrownBy { storage.save("abcd.txt", broken) }.isInstanceOf(IOException::class.java)

        assertThat(Files.walk(dir).use { paths -> paths.filter(Files::isRegularFile).count() }).isZero()
    }
}
