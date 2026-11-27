package com.example.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.SoundPool
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

enum class SynthKind {
    LAUNCH,
    HIT,
    BIG_HIT,
    CHASE,
    CHARGE,
    WIN,
}

class ShinobiAudioEngine(private val context: Context) {
    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(12)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    @Volatile
    var isMuted: Boolean = false

    private val synthPcmCache = mutableMapOf<SynthKind, ShortArray>()

    init {
        SynthKind.entries.forEach { kind ->
            synthPcmCache[kind] = generateSynthPcm(kind)
        }
    }

    fun loadFromAsset(assetPath: String): Int? {
        return try {
            context.assets.openFd(assetPath).use { afd ->
                soundPool.load(afd, 1)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun loadFromFile(filePath: String): Int? {
        return try {
            if (!File(filePath).exists()) return null
            soundPool.load(filePath, 1)
        } catch (_: Exception) {
            null
        }
    }

    fun unloadSound(soundId: Int) {
        try {
            soundPool.unload(soundId)
        } catch (_: Exception) {
        }
    }

    fun release() {
        try {
            soundPool.release()
        } catch (_: Exception) {
        }
    }

    fun playBuffer(soundId: Int?, volume: Float = 0.56f): Boolean {
        if (isMuted || soundId == null || soundId <= 0) return false
        return try {
            val streamId = soundPool.play(soundId, volume, volume, 1, 0, 1f)
            streamId != 0
        } catch (_: Exception) {
            false
        }
    }

    fun playSynth(kind: SynthKind) {
        if (isMuted) return
        val pcm = synthPcmCache[kind] ?: return
        Thread {
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(22050)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep((pcm.size * 1000L) / 22050L + 40L)
                track.release()
            } catch (_: Exception) {
            }
        }.start()
    }

    private fun generateSynthPcm(kind: SynthKind): ShortArray {
        val sr = 22050
        val durSec = when (kind) {
            SynthKind.LAUNCH -> 0.17
            SynthKind.HIT -> 0.14
            SynthKind.BIG_HIT -> 0.25
            SynthKind.CHASE -> 0.19
            SynthKind.CHARGE -> 0.15
            SynthKind.WIN -> 0.56
        }
        val n = (sr * durSec).toInt().coerceAtLeast(1)
        val out = ShortArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / sr
            val freq: Double
            val amp: Double
            val sample: Double
            when (kind) {
                SynthKind.LAUNCH -> {
                    val p = (t / 0.14).coerceIn(0.0, 1.0)
                    freq = 240.0 * Math.pow(520.0 / 240.0, p)
                    amp = 0.16 * exp(-t * 18.0)
                    phase += 2.0 * PI * freq / sr
                    val tri = 2.0 * kotlin.math.abs(2.0 * ((phase / (2.0 * PI)) % 1.0) - 1.0) - 1.0
                    sample = tri * amp
                }
                SynthKind.HIT, SynthKind.BIG_HIT -> {
                    val d = if (kind == SynthKind.BIG_HIT) 0.24 else 0.13
                    val startF = if (kind == SynthKind.BIG_HIT) 140.0 else 190.0
                    val p = (t / d).coerceIn(0.0, 1.0)
                    freq = startF * Math.pow(42.0 / startF, p)
                    amp = (if (kind == SynthKind.BIG_HIT) 0.26 else 0.18) * exp(-t * (if (kind == SynthKind.BIG_HIT) 10.0 else 16.0))
                    phase += 2.0 * PI * freq / sr
                    val saw = 2.0 * ((phase / (2.0 * PI)) % 1.0) - 1.0
                    sample = saw * amp
                }
                SynthKind.CHASE -> {
                    val p = (t / 0.16).coerceIn(0.0, 1.0)
                    freq = 480.0 * Math.pow(880.0 / 480.0, p)
                    amp = 0.16 * exp(-t * 15.0)
                    phase += 2.0 * PI * freq / sr
                    sample = sin(phase) * amp
                }
                SynthKind.CHARGE -> {
                    val p = (t / 0.12).coerceIn(0.0, 1.0)
                    freq = 360.0 * Math.pow(640.0 / 360.0, p)
                    amp = 0.12 * exp(-t * 18.0)
                    phase += 2.0 * PI * freq / sr
                    sample = sin(phase) * amp
                }
                SynthKind.WIN -> {
                    freq = when {
                        t < 0.12 -> 523.25
                        t < 0.24 -> 659.25
                        else -> 783.99
                    }
                    amp = 0.18 * exp(-maxOf(0.0, t - 0.18) * 6.0)
                    phase += 2.0 * PI * freq / sr
                    val tri = 2.0 * kotlin.math.abs(2.0 * ((phase / (2.0 * PI)) % 1.0) - 1.0) - 1.0
                    sample = tri * amp
                }
            }
            out[i] = (sample.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }
}
