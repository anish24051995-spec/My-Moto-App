package com.personal.motoiphone

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.os.Handler
import android.os.Looper
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * Rolling buffer for Live photos. While LIVE is on, the camera records one-second segments
 * back to back in the app cache and keeps the last few. When you press the shutter, the
 * segments around that moment are joined into a clip covering about 1.5 s before and 1.5 s
 * after the press. Samples are copied, not re-encoded.
 *
 * Limits: CameraX restarts the encoder at each segment boundary, so a short gap (roughly
 * 100 ms) can appear in the clip. Recording runs continuously while LIVE is on, which
 * uses more battery and heat.
 */
class LiveBuffer(private val context: Context) {

    private class Segment(val file: File, var startMs: Long, var endMs: Long = 0L)

    private val handler = Handler(Looper.getMainLooper())
    private val dir = File(context.cacheDir, "live").apply { mkdirs() }
    private val segments = mutableListOf<Segment>()   // finished segments, oldest first
    private var videoCapture: VideoCapture<Recorder>? = null
    private var current: Recording? = null
    private var running = false
    private var generation = 0                         // bumps on every start/stop; stale callbacks ignore themselves
    private var seq = 0

    private val segmentMs = 1000L
    private val keepMs = 6000L
    private val preMs = 1500L
    private val postMs = 1500L

    fun isRunning(): Boolean = running && videoCapture != null

    fun start(video: VideoCapture<Recorder>) {
        generation++
        segments.forEach { it.file.delete() }
        segments.clear()
        videoCapture = video
        running = true
        startSegment(generation)
    }

    fun stop() {
        generation++
        running = false
        current?.stop()
        current = null
        videoCapture = null
    }

    private fun startSegment(gen: Int) {
        val vc = videoCapture ?: return
        if (!running || gen != generation) return
        val seg = Segment(File(dir, "seg_${seq++}.mp4"), 0L, 0L)
        val options = FileOutputOptions.Builder(seg.file).build()
        current = vc.output
            .prepareRecording(context, options)
            .withAudioEnabled()
            .start(ContextCompat.getMainExecutor(context)) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> {
                        seg.startMs = System.currentTimeMillis()
                        handler.postDelayed({
                            if (gen == generation) current?.stop()
                        }, segmentMs)
                    }
                    is VideoRecordEvent.Finalize -> {
                        if (event.hasError()) {
                            seg.file.delete()
                        } else {
                            seg.endMs = System.currentTimeMillis()
                            segments.add(seg)
                            prune()
                        }
                        current = null
                        startSegment(gen)
                    }
                }
            }
    }

    private fun prune() {
        val cutoff = System.currentTimeMillis() - keepMs
        val old = segments.filter { it.endMs < cutoff }
        old.forEach { it.file.delete() }
        segments.removeAll(old)
    }

    /**
     * Calls onDone with the clip file (or null) on a worker thread, once the segments
     * covering the post-press window have finished.
     */
    fun exportClip(pressMs: Long, onDone: (File?) -> Unit) {
        val deadline = System.currentTimeMillis() + 8000L
        fun attempt() {
            val ready = segments.any { it.endMs >= pressMs + postMs }
            if (ready || System.currentTimeMillis() > deadline) {
                val snapshot = segments.toList()
                Thread { onDone(build(pressMs, snapshot)) }.start()
            } else {
                handler.postDelayed({ attempt() }, 150L)
            }
        }
        attempt()
    }

    private fun build(pressMs: Long, snapshot: List<Segment>): File? {
        val from = pressMs - preMs
        val to = pressMs + postMs
        val chosen = snapshot.filter { it.endMs > from && it.startMs < to }.sortedBy { it.startMs }
        if (chosen.isEmpty()) return null
        val originMs = keyframeWall(chosen.first(), from) ?: return null
        val originUs = originMs * 1000L

        val out = File(context.cacheDir, "clip_${System.currentTimeMillis()}.mp4")
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            // Output tracks come from the first segment's formats (video and audio).
            val tracks = mutableMapOf<String, Int>()
            val first = MediaExtractor()
            first.setDataSource(chosen.first().file.absolutePath)
            for (i in 0 until first.trackCount) {
                val format = first.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                val kind = mime.substringBefore('/')
                if ((kind == "video" || kind == "audio") && !tracks.containsKey(kind)) {
                    tracks[kind] = muxer.addTrack(format)
                }
            }
            first.release()
            muxer.start()

            var buffer = ByteBuffer.allocate(1 shl 20)
            val info = MediaCodec.BufferInfo()
            for (seg in chosen) {
                val ex = MediaExtractor()
                ex.setDataSource(seg.file.absolutePath)
                val map = mutableMapOf<Int, Int>()
                for (i in 0 until ex.trackCount) {
                    val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                    val outTrack = tracks[mime.substringBefore('/')] ?: continue
                    map[i] = outTrack
                    ex.selectTrack(i)
                }
                val relUs = max(0L, from - seg.startMs) * 1000L
                ex.seekTo(relUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

                while (true) {
                    val track = ex.sampleTrackIndex
                    if (track < 0) break
                    val outTrack = map[track]
                    val sampleUs = ex.sampleTime
                    val wallUs = seg.startMs * 1000L + sampleUs
                    if (outTrack != null && wallUs >= originUs && wallUs <= to * 1000L) {
                        buffer.clear()
                        val size = ex.readSampleData(buffer, 0)
                        if (size > buffer.capacity()) {
                            buffer = ByteBuffer.allocate(size * 2)
                            ex.seekTo(sampleUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                            buffer.clear()
                            ex.readSampleData(buffer, 0)
                        }
                        info.set(0, size, wallUs - originUs, if ((ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        muxer.writeSampleData(outTrack, buffer, info)
                    }
                    if (!ex.advance()) break
                }
                ex.release()
            }
            muxer.stop()
        } catch (e: Exception) {
            out.delete()
            return null
        } finally {
            muxer.release()
        }
        return out
    }

    /** Start time (ms) of the keyframe at or before fromMs in a segment, so the clip can start decoding. */
    private fun keyframeWall(seg: Segment, fromMs: Long): Long? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(seg.file.absolutePath)
            for (i in 0 until ex.trackCount) {
                val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) ex.selectTrack(i)
            }
            ex.seekTo(max(0L, fromMs - seg.startMs) * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val t = ex.sampleTime
            return if (t < 0) null else seg.startMs + t / 1000L
        } catch (e: Exception) {
            return null
        } finally {
            ex.release()
        }
    }
}

/** Picks the sharpest frame from a clip (variance of a Laplacian filter, a common focus measure). */
object BestFrame {

    fun pick(path: String): Bitmap? {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(path)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: return null
            var best: Bitmap? = null
            var bestScore = -1.0
            var tMs = 0L
            while (tMs <= durationMs) {
                val frame = retriever.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                if (frame != null) {
                    val score = sharpness(frame)
                    if (score > bestScore) {
                        best?.recycle()
                        best = frame
                        bestScore = score
                    } else {
                        frame.recycle()
                    }
                }
                tMs += 100L
            }
            return best
        } catch (e: Exception) {
            return null
        } finally {
            retriever.release()
        }
    }

    private fun sharpness(bitmap: Bitmap): Double {
        val w = 160
        val h = max(3, bitmap.height * w / bitmap.width)
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        small.recycle()
        val gray = DoubleArray(w * h) { i ->
            val c = px[i]
            0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)
        }
        var sum = 0.0
        var sumSq = 0.0
        var n = 0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                val lap = 4 * gray[i] - gray[i - 1] - gray[i + 1] - gray[i - w] - gray[i + w]
                sum += lap
                sumSq += lap * lap
                n++
            }
        }
        if (n == 0) return 0.0
        val mean = sum / n
        return sumSq / n - mean * mean
    }
}
