package app.ridgelink.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import app.ridgelink.core.voice.ImaAdpcm
import app.ridgelink.core.voice.VoiceFraming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object VoiceIo {
    suspend fun recordNote(maxMs: Int = VoiceFraming.MAX_SECONDS * 1000): ShortArray = withContext(Dispatchers.IO) {
        val rate = VoiceFraming.RECORD_RATE
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            rate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            min.coerceAtLeast(rate),
        )
        val samples = ShortArray(rate * maxMs / 1000)
        recorder.startRecording()
        var offset = 0
        val started = System.currentTimeMillis()
        while (offset < samples.size && System.currentTimeMillis() - started < maxMs) {
            val n = recorder.read(samples, offset, samples.size - offset)
            if (n > 0) offset += n
        }
        recorder.stop()
        recorder.release()
        ImaAdpcm.downsampleHalf(samples.copyOf(offset))
    }

    fun encode(pcmAir: ShortArray): ByteArray = ImaAdpcm.encode(pcmAir)

    fun decodeToPcm(adpcm: ByteArray): ShortArray = ImaAdpcm.decode(adpcm)

    suspend fun play(pcm: ShortArray, sampleRate: Int = VoiceFraming.AIR_RATE) = withContext(Dispatchers.IO) {
        if (pcm.isEmpty()) return@withContext
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(pcm, 0, pcm.size)
        track.play()
        Thread.sleep((pcm.size * 1000L / sampleRate) + 80)
        track.stop()
        track.release()
    }

    fun pcmToBytes(pcm: ShortArray): ByteArray {
        val out = ByteArray(pcm.size * 2)
        pcm.forEachIndexed { index, sample ->
            out[index * 2] = (sample.toInt() and 0xFF).toByte()
            out[index * 2 + 1] = ((sample.toInt() shr 8) and 0xFF).toByte()
        }
        return out
    }

    fun bytesToPcm(bytes: ByteArray): ShortArray {
        val out = ShortArray(bytes.size / 2)
        for (i in out.indices) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt()
            out[i] = ((hi shl 8) or lo).toShort()
        }
        return out
    }
}
