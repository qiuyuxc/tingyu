package com.qiuyuxc.tingyu

import java.io.RandomAccessFile
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChunkSealWriterTest {
    @get:Rule val files = TemporaryFolder()
    private val key = ByteArray(32) { it.toByte() }

    @Test fun writesAuthenticatedMetadataAndAudioAcrossChunks() {
        val audio = ByteArray(8301) { (it * 17).toByte() }
        val source = files.newFile("song.wav").apply { writeBytes(audio) }
        val output = files.root.resolve("song.cseal")
        val metadata = "试听.wav\n{\"duration\":\"7\"}"

        Ncmx.encryptV2(source, output, key, metadata.toByteArray(), keyId = 48, chunkLog2 = 12)

        RandomAccessFile(output, "r").use { file ->
            val encrypted = Ncmx.fileSource(file)
            val info = requireNotNull(Ncmx.inspectWithMasterKey(encrypted, key))
            val header = requireNotNull(info.header)
            assertEquals(Ncmx.Format.CHUNKSEAL, header.format)
            assertEquals(2, header.version)
            assertEquals(Ncmx.KDF_HKDF_SHA256, header.kdfId)
            assertEquals(48, header.keyId)
            assertEquals(3L, header.chunkCount())
            assertEquals(output.length(), header.fileSize())
            assertEquals(metadata, info.rawMeta)
            assertArrayEquals(audio, Ncmx.read(encrypted, header, info.key, 0, audio.size))
            assertThrows(Ncmx.NcmxException::class.java) {
                Ncmx.openWithMasterKey(encrypted, ByteArray(32))
            }
        }
        assertArrayEquals(audio, source.readBytes())
    }

    @Test fun usesFreshSaltAndNonceForEveryExport() {
        val audio = files.newFile("song.wav").apply { writeText("audio") }
        val first = files.root.resolve("first.cseal")
        val second = files.root.resolve("second.cseal")
        Ncmx.encryptV2(audio, first, key, null, keyId = 0)
        Ncmx.encryptV2(audio, second, key, null, keyId = 0)

        val firstBytes = first.readBytes()
        val secondBytes = second.readBytes()
        assertFalse(firstBytes.copyOfRange(16, 32).contentEquals(secondBytes.copyOfRange(16, 32)))
        assertFalse(firstBytes.copyOfRange(32, 40).contentEquals(secondBytes.copyOfRange(32, 40)))
        assertEquals(0, firstBytes[5].toInt())
    }

    @Test fun cancellationDiscardsIncompleteOutput() {
        val source = files.newFile("song.wav").apply { writeBytes(ByteArray(12_288)) }
        val output = files.root.resolve("song.cseal")
        var checks = 0

        assertThrows(CancellationException::class.java) {
            Ncmx.encryptV2(source, output, key, null, keyId = 0, chunkLog2 = 12) {
                if (++checks == 3) throw CancellationException()
            }
        }

        assertEquals(listOf(source.name), files.root.list()?.toList())
    }

    @Test fun rejectsExistingDestinationAndOversizedMetadata() {
        val source = files.newFile("song.wav").apply { writeText("audio") }
        val existing = files.newFile("existing.cseal").apply { writeText("keep") }
        val output = files.root.resolve("song.cseal")

        assertThrows(java.io.IOException::class.java) {
            Ncmx.encryptV2(source, existing, key, null, keyId = 0)
        }
        assertThrows(Ncmx.NcmxException::class.java) {
            Ncmx.encryptV2(source, output, key, ByteArray(Ncmx.MAX_METADATA_BYTES + 1), keyId = 0)
        }

        assertEquals("keep", existing.readText())
        assertFalse(output.exists())
        assertTrue(source.exists())
    }
}
