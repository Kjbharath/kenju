package com.example.kenju.media

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.concurrent.thread

/**
 * Handles audio recording (16kHz mono 16-bit PCM saved as WAV) and audio playback.
 * 16kHz mono WAV format is required by the Gemma 4 E2B audio encoder.
 */
class AudioHelper(private val context: Context) {

    companion object {
        private const val TAG = "KenjuAudio"
        private const val SAMPLE_RATE = 16000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
    }

    private var audioRecord: AudioRecord? = null
    private var isRecording = false
    private var recordingThread: Thread? = null
    
    private var player: MediaPlayer? = null
    private var currentRecordingFile: File? = null

    val isRecordingActive: Boolean get() = isRecording
    val isPlaying: Boolean get() = player?.isPlaying == true

    /**
     * Start recording raw 16kHz PCM audio, which will be converted to WAV on stop.
     */
    @SuppressLint("MissingPermission")
    fun startRecording(): String {
        stopPlayback()
        val rawFile = File(context.cacheDir, "voice_temp.pcm")
        val wavFile = File(context.cacheDir, "voice_${System.currentTimeMillis()}.wav")
        currentRecordingFile = wavFile

        val bufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            CHANNEL_CONFIG,
            AUDIO_FORMAT,
            bufferSize
        )

        isRecording = true
        audioRecord?.startRecording()
        Log.d(TAG, "AudioRecord started recording raw PCM...")

        recordingThread = thread(start = true) {
            val data = ByteArray(bufferSize)
            FileOutputStream(rawFile).use { out ->
                while (isRecording) {
                    val read = audioRecord?.read(data, 0, bufferSize) ?: -1
                    if (read > 0) {
                        out.write(data, 0, read)
                    }
                }
            }
            // Convert the temp PCM to WAV
            convertToWav(rawFile, wavFile)
            rawFile.delete()
        }

        return wavFile.absolutePath
    }

    /**
     * Stop recording and return the path to the WAV file.
     */
    fun stopRecording(): String? {
        isRecording = false
        try {
            audioRecord?.apply {
                if (state == AudioRecord.STATE_INITIALIZED) {
                    stop()
                }
                release()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping AudioRecord: ${e.message}")
        }
        audioRecord = null
        recordingThread?.join()
        recordingThread = null
        
        val path = currentRecordingFile?.absolutePath
        Log.d(TAG, "Recording completed and saved to WAV: $path")
        return path
    }

    private fun convertToWav(pcmFile: File, wavFile: File) {
        val totalAudioLen = pcmFile.length()
        val totalDataLen = totalAudioLen + 36
        val channels = 1
        val byteRate = SAMPLE_RATE * 2L // 16-bit mono = 2 bytes per sample

        FileOutputStream(wavFile).use { out ->
            writeWavHeader(out, totalAudioLen, totalDataLen, SAMPLE_RATE.toLong(), channels, byteRate)
            FileInputStream(pcmFile).use { input ->
                val buffer = ByteArray(4096)
                var read: Int
                while (input.read(buffer).also { read = it } != -1) {
                    out.write(buffer, 0, read)
                }
            }
        }
    }

    private fun writeWavHeader(out: FileOutputStream, totalAudioLen: Long, totalDataLen: Long, longSampleRate: Long, channels: Int, byteRate: Long) {
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte() // RIFF/WAVE header
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte()
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte() // 'fmt ' chunk
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        header[16] = 16 // 4 bytes: size of 'fmt ' chunk
        header[17] = 0
        header[18] = 0
        header[19] = 0
        header[20] = 1 // format = 1 (PCM)
        header[21] = 0
        header[22] = channels.toByte()
        header[23] = 0
        header[24] = (longSampleRate and 0xff).toByte()
        header[25] = ((longSampleRate shr 8) and 0xff).toByte()
        header[26] = ((longSampleRate shr 16) and 0xff).toByte()
        header[27] = ((longSampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = (channels * 2).toByte() // block align
        header[33] = 0
        header[34] = 16 // bits per sample
        header[35] = 0
        header[36] = 'd'.code.toByte()
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        header[40] = (totalAudioLen and 0xff).toByte()
        header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
        header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
        header[43] = ((totalAudioLen shr 24) and 0xff).toByte()
        out.write(header, 0, 44)
    }

    fun play(filePath: String, onComplete: () -> Unit = {}) {
        stopPlayback()
        player = MediaPlayer().apply {
            setDataSource(filePath)
            setOnCompletionListener {
                onComplete()
                release()
                player = null
            }
            prepare()
            start()
        }
        Log.d(TAG, "Playing: $filePath")
    }

    fun stopPlayback() {
        player?.apply {
            if (isPlaying) stop()
            release()
        }
        player = null
    }

    fun getDurationSeconds(filePath: String): Int {
        return try {
            val mp = MediaPlayer()
            mp.setDataSource(filePath)
            mp.prepare()
            val duration = mp.duration / 1000
            mp.release()
            duration
        } catch (e: Exception) {
            0
        }
    }

    fun release() {
        stopPlayback()
        isRecording = false
        try {
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null
    }
}
