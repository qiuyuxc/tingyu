package com.qiuyuxc.tingyu

import android.content.Context
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.UUID
import org.json.JSONObject

/** Exports a local song using the same metadata and key ring used by encrypted playback. */
internal object MusicEncryption {
    fun export(
        context: Context,
        song: Song,
        directory: File,
        checkCancelled: () -> Unit,
    ): File {
        val source = song.file?.takeIf { !song.isEncrypted && LocalMetadata.isAudio(it) }
            ?: throw IOException("请选择本地音频文件")
        if (!source.isFile || source.length() == 0L) throw IOException("原始音频不存在或为空")
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("无法创建导出目录，请检查存储权限")
        }

        val metadata = metadata(song, source)
        checkCancelled()
        val key = Cloud.encryptionKey(context)
        val output = File(directory, "${UUID.randomUUID()}${Ncmx.Format.CHUNKSEAL.extension}")
        Ncmx.encryptV2(source, output, key.masterKey, metadata, key.keyId, checkCancelled = checkCancelled)
        return output
    }

    private fun metadata(song: Song, source: File): ByteArray {
        val name = source.name.replace('\n', ' ').replace('\r', ' ')
        val tags = JSONObject()
            .put("title", song.title.take(1024))
            .put("artist", song.artist.take(1024))
            .put("album", song.album.take(1024))
        if (song.durationSec > 0) tags.put("duration", song.durationSec.toString())
        AudioLoudness.fromFile(source)?.let { tags.put("gainDb", it) }

        fun encoded() = "$name\n$tags".toByteArray(Charsets.UTF_8)
        fun addOptional(field: String, bytes: ByteArray) {
            if (bytes.size > Ncmx.MAX_METADATA_BYTES) return
            tags.put(field, Base64.getEncoder().encodeToString(bytes))
            if (encoded().size > Ncmx.MAX_METADATA_BYTES) tags.remove(field)
        }

        runCatching {
            LocalMetadata.thumbnail(source, 112)?.let { cover ->
                val output = ByteArrayOutputStream()
                if (cover.compress(Bitmap.CompressFormat.JPEG, 72, output)) {
                    addOptional("cover", output.toByteArray())
                }
            }
        }
        if (song.lyrics.isNotBlank()) addOptional("lyrics", song.lyrics.toByteArray(Charsets.UTF_8))
        return encoded()
    }
}
