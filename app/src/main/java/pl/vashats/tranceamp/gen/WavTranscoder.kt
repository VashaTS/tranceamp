package pl.vashats.tranceamp.gen

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Re-encodes a 16-bit PCM WAV into AAC-LC .m4a (~160 kbps) with the platform encoder. */
object WavTranscoder {

    data class WavInfo(val sampleRate: Int, val channels: Int, val bits: Int, val dataOffset: Long, val dataSize: Long)

    fun readHeader(f: File): WavInfo? = RandomAccessFile(f, "r").use { raf ->
        val hdr = ByteArray(12); raf.readFully(hdr)
        if (String(hdr, 0, 4) != "RIFF" || String(hdr, 8, 4) != "WAVE") return null
        var sr = 0; var ch = 0; var bits = 0
        while (raf.filePointer + 8 <= raf.length()) {
            val idBytes = ByteArray(4); raf.readFully(idBytes)
            val sizeBytes = ByteArray(4); raf.readFully(sizeBytes)
            val size = ByteBuffer.wrap(sizeBytes).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
            val id = String(idBytes)
            if (id == "fmt ") {
                val fmt = ByteArray(size.toInt()); raf.readFully(fmt)
                val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                val format = bb.short.toInt()
                ch = bb.short.toInt(); sr = bb.int; bb.int; bb.short; bits = bb.short.toInt()
                if (format != 1 && format != -2) return null
            } else if (id == "data") {
                val avail = raf.length() - raf.filePointer
                return WavInfo(sr, ch, bits, raf.filePointer, if (size == 0L || size > avail) avail else size)
            } else {
                raf.seek(raf.filePointer + size + (size and 1))
            }
        }
        null
    }

    /** Returns true on success. On failure the caller should keep the WAV. */
    fun toM4a(wav: File, out: File, bitrate: Int = 160_000): Boolean {
        val info = readHeader(wav) ?: return false
        if (info.bits != 16 || info.channels !in 1..2) return false
        val tmp = File(out.path + ".part")
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        try {
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, info.sampleRate, info.channels)
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var track = -1
            val frameBytes = 2 * info.channels
            val raf = RandomAccessFile(wav, "r")
            raf.seek(info.dataOffset)
            var remaining = info.dataSize
            var framesRead = 0L
            var inputDone = false
            val bufInfo = MediaCodec.BufferInfo()
            val chunk = ByteArray(16 * 1024)
            raf.use {
                while (true) {
                    if (!inputDone) {
                        val idx = codec.dequeueInputBuffer(10_000)
                        if (idx >= 0) {
                            val ib = codec.getInputBuffer(idx)!!
                            ib.clear()
                            val want = minOf(minOf(ib.remaining(), chunk.size).toLong(), remaining).toInt() / frameBytes * frameBytes
                            val pts = framesRead * 1_000_000L / info.sampleRate
                            if (want <= 0) {
                                codec.queueInputBuffer(idx, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                raf.readFully(chunk, 0, want)
                                ib.put(chunk, 0, want)
                                remaining -= want
                                framesRead += want / frameBytes
                                codec.queueInputBuffer(idx, 0, want, pts, 0)
                            }
                        }
                    }
                    val oi = codec.dequeueOutputBuffer(bufInfo, 10_000)
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = muxer.addTrack(codec.outputFormat); muxer.start()
                    } else if (oi >= 0) {
                        val ob = codec.getOutputBuffer(oi)!!
                        if (bufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) bufInfo.size = 0
                        if (bufInfo.size > 0 && track >= 0) {
                            ob.position(bufInfo.offset); ob.limit(bufInfo.offset + bufInfo.size)
                            muxer.writeSampleData(track, ob, bufInfo)
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if (bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
            muxer.stop()
            muxer.release(); muxer = null
            codec.stop(); codec.release(); codec = null
            return tmp.renameTo(out)
        } catch (e: Exception) {
            tmp.delete()
            return false
        } finally {
            runCatching { muxer?.release() }
            runCatching { codec?.release() }
        }
    }
}
