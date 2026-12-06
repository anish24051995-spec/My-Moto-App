package com.personal.motoiphone

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.MediaController
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.personal.motoiphone.databinding.ActivityViewerBinding

/** Full-screen view of one saved photo, video, or Live photo, with share and delete. */
class ViewerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_IS_VIDEO = "is_video"
        const val EXTRA_LIVE_URI = "live_uri"
        private const val MODE_ONCE = 0
        private const val MODE_LOOP = 1
        private const val MODE_BOUNCE = 2
        private const val REVERSE_STEP_MS = 33
    }

    private lateinit var binding: ActivityViewerBinding
    private lateinit var uri: Uri
    private var isVideo = false
    private var liveUri: Uri? = null
    private var playMode = MODE_ONCE
    private val stepHandler = Handler(Looper.getMainLooper())

    /** Bounce: steps the clip backward frame group by frame group, then plays forward again. */
    private val reverseStep = object : Runnable {
        override fun run() {
            val live = binding.liveVideo
            val pos = live.currentPosition - REVERSE_STEP_MS
            if (pos <= 0) {
                live.seekTo(0)
                live.start()
            } else {
                live.seekTo(pos)
                stepHandler.postDelayed(this, REVERSE_STEP_MS.toLong())
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val raw = intent.getStringExtra(EXTRA_URI)
        if (raw == null) {
            finish()
            return
        }
        uri = Uri.parse(raw)
        isVideo = intent.getBooleanExtra(EXTRA_IS_VIDEO, false)
        liveUri = intent.getStringExtra(EXTRA_LIVE_URI)?.let { Uri.parse(it) }

        binding.backButton.setOnClickListener { finish() }
        binding.shareButton.setOnClickListener { share() }
        binding.deleteButton.setOnClickListener { confirmDelete() }

        if (isVideo) {
            binding.video.visibility = View.VISIBLE
            val controller = MediaController(this)
            controller.setAnchorView(binding.video)
            binding.video.setMediaController(controller)
            binding.video.setVideoURI(uri)
            binding.video.start()
        } else {
            binding.photo.visibility = View.VISIBLE
            Thread {
                val max = maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels) * 2
                val bmp = MotoMedia.decodeSampled(this, uri, max)
                runOnUiThread {
                    if (bmp != null) binding.photo.setImageBitmap(bmp)
                    else Toast.makeText(this, "Could not open this photo", Toast.LENGTH_SHORT).show()
                }
            }.start()
            liveUri?.let { setupLivePlayback(it) }
        }
    }

    /** Press and hold the photo to play its clip. The button sets Play once, Loop, or Bounce. */
    private fun setupLivePlayback(clip: Uri) {
        val live = binding.liveVideo
        live.setVideoURI(clip)
        binding.playbackButton.visibility = View.VISIBLE
        updatePlaybackLabel()
        binding.playbackButton.setOnClickListener {
            playMode = (playMode + 1) % 3
            updatePlaybackLabel()
        }
        live.setOnCompletionListener {
            when (playMode) {
                MODE_LOOP -> {
                    live.seekTo(0)
                    live.start()
                }
                MODE_BOUNCE -> {
                    live.pause()
                    stepHandler.post(reverseStep)
                }
                else -> live.visibility = View.GONE
            }
        }
        binding.photo.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    stepHandler.removeCallbacks(reverseStep)
                    live.visibility = View.VISIBLE
                    live.seekTo(0)
                    live.start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    stepHandler.removeCallbacks(reverseStep)
                    live.pause()
                    live.visibility = View.GONE
                }
            }
            true
        }
    }

    private fun updatePlaybackLabel() {
        binding.playbackButton.text = when (playMode) {
            MODE_LOOP -> "LOOP"
            MODE_BOUNCE -> "BOUNCE"
            else -> "PLAY ONCE"
        }
    }

    override fun onPause() {
        stepHandler.removeCallbacks(reverseStep)
        if (isVideo) binding.video.pause()
        if (liveUri != null) binding.liveVideo.pause()
        super.onPause()
    }

    private fun share() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = if (isVideo) "video/mp4" else "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share"))
    }

    private fun confirmDelete() {
        AlertDialog.Builder(this)
            .setMessage("Delete this item?")
            .setPositiveButton("Delete") { _, _ ->
                var deleted = contentResolver.delete(uri, null, null)
                liveUri?.let { deleted += contentResolver.delete(it, null, null) }
                if (deleted > 0) {
                    finish()
                } else {
                    Toast.makeText(this, "Could not delete", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
