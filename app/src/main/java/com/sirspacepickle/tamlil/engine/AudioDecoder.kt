package com.sirspacepickle.tamlil.engine

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder

/** Decodes any audio Android can read (WhatsApp .opus/.ogg, m4a, mp3, video soundtracks)
 *  into 16 kHz mono float PCM for Whisper. */
object AudioDecoder {
    const val TARGET_RATE = 16000

    fun decode(file: File): FloatArray {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.absolutePath)
        var track = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                track = i; format = f; break
            }
        }
        require(track >= 0 && format != null) { "לא נמצא ערוץ שמע בקובץ" }
        extractor.selectTrack(track)

        val mime = format.getString(MediaFormat.KEY_MIME)!!
        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()

        var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var pcmFloat = false

        val mono = FloatArrayBuilder()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false

        while (!outputDone) {
            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx)!!
                    val size = extractor.readSampleData(buf, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIdx = codec.dequeueOutputBuffer(info, 10_000)
            when {
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val of = codec.outputFormat
                    sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        pcmFloat = of.getInteger(MediaFormat.KEY_PCM_ENCODING) ==
                            android.media.AudioFormat.ENCODING_PCM_FLOAT
                    }
                }
                outIdx >= 0 -> {
                    val out = codec.getOutputBuffer(outIdx)!!
                    out.position(info.offset); out.limit(info.offset + info.size)
                    out.order(ByteOrder.LITTLE_ENDIAN)
                    if (pcmFloat) {
                        val fb = out.asFloatBuffer()
                        val frames = fb.remaining() / channels
                        for (f in 0 until frames) {
                            var s = 0f
                            for (c in 0 until channels) s += fb.get()
                            mono.add(s / channels)
                        }
                    } else {
                        val sb = out.asShortBuffer()
                        val frames = sb.remaining() / channels
                        for (f in 0 until frames) {
                            var s = 0f
                            for (c in 0 until channels) s += sb.get() / 32768f
                            mono.add(s / channels)
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
        }
        codec.stop(); codec.release(); extractor.release()
        return resample(mono.toArray(), sampleRate, TARGET_RATE)
    }

    /** Box-filter decimation for integer ratios (48k→16k), linear interpolation otherwise. */
    fun resample(input: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to) return input
        if (from % to == 0) {
            val r = from / to
            val out = FloatArray(input.size / r)
            for (i in out.indices) {
                var s = 0f
                for (k in 0 until r) s += input[i * r + k]
                out[i] = s / r
            }
            return out
        }
        val ratio = from.toDouble() / to
        val n = (input.size / ratio).toInt()
        val out = FloatArray(n)
        for (i in 0 until n) {
            val pos = i * ratio
            val i0 = pos.toInt()
            val i1 = minOf(i0 + 1, input.size - 1)
            val t = (pos - i0).toFloat()
            out[i] = input[i0] * (1 - t) + input[i1] * t
        }
        return out
    }

    private class FloatArrayBuilder {
        private var data = FloatArray(1 shl 16)
        private var size = 0
        fun add(v: Float) {
            if (size == data.size) data = data.copyOf(data.size * 2)
            data[size++] = v
        }
        fun toArray(): FloatArray = data.copyOf(size)
    }
}
