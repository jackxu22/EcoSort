package com.ecosort.app.ml

import android.graphics.BitmapFactory
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import android.util.Log
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device latency of one detect() call on the shipped model: letterbox,
 * normalise, LiteRT inference and decode, i.e. the per-frame cost the
 * analyzer pays. Results are logged under the EcoSortBenchmark tag.
 */
@RunWith(AndroidJUnit4::class)
class InferenceLatencyBenchmark {

    @Test
    fun reportLatency(): Unit = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        val frame = inst.context.assets.open("1a97bb789f4361f6.jpg").use {
            checkNotNull(BitmapFactory.decodeStream(it))
        }
        val t0 = SystemClock.elapsedRealtimeNanos()
        val detector = LiteRtWasteDetector.fromAssets(inst.targetContext)
        val loadMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
        try {
            val c0 = SystemClock.elapsedRealtimeNanos()
            detector.detect(frame)
            val coldMs = (SystemClock.elapsedRealtimeNanos() - c0) / 1e6
            repeat(WARMUP) { detector.detect(frame) }
            val samples = DoubleArray(RUNS) {
                val s = SystemClock.elapsedRealtimeNanos()
                detector.detect(frame)
                (SystemClock.elapsedRealtimeNanos() - s) / 1e6
            }
            samples.sort()
            fun p(q: Double) = samples[((samples.size - 1) * q).toInt()]
            val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "?"
            Log.i(
                "EcoSortBenchmark",
                listOf(
                    "BM",
                    "dev ${Build.MODEL} $soc",
                    "frame ${frame.width}x${frame.height} n=$RUNS",
                    "load %.1f".format(loadMs),
                    "cold %.1f".format(coldMs),
                    "mean %.2f".format(samples.average()),
                    "p50 %.2f".format(p(0.5)),
                    "p90 %.2f".format(p(0.9)),
                    "p99 %.2f".format(p(0.99)),
                    "min %.2f".format(samples.first()),
                    "max %.2f".format(samples.last()),
                ).joinToString("\n")
            )
        } finally {
            detector.close()
        }
    }

    private companion object {
        const val WARMUP = 30
        const val RUNS = 300
    }
}
