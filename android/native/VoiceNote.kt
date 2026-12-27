package org.moqui.mobile

import android.app.AlertDialog
import android.media.MediaPlayer
import android.media.MediaRecorder
import java.io.File

/** Capture only while the recording dialog is visible. Sending always requires a separate tap. */
internal class VoiceNote(private val host: PhoneHomeActivity) {
    private var dialog: AlertDialog? = null
    fun cancel() { dialog?.dismiss() }

    @Suppress("DEPRECATION")
    fun start(attach: (MmsFile) -> Unit) = with(host) {
        if (dialog != null) return@with
        val file = File(cacheDir, "voice-draft.m4a")
        val recorder = MediaRecorder()
        var recording = true
        var player: MediaPlayer? = null
        val sheet = host.dialog(AlertDialog.Builder(host).setTitle("Recording voice message")
            .setMessage("Up to 45 seconds. Stop to listen before attaching.")
            .setNegativeButton("Discard", null).setPositiveButton("Stop", null)
            .setNeutralButton("Play", null))
        dialog = sheet
        val done = sheet.getButton(AlertDialog.BUTTON_POSITIVE)
        val play = sheet.getButton(AlertDialog.BUTTON_NEUTRAL)
        play.isEnabled = false
        sheet.setOnDismissListener {
            if (recording) runCatching { recorder.release() }
            player?.release()
            file.delete()
            dialog = null
        }
        fun stop() {
            if (!recording || !sheet.isShowing) return
            recording = false
            val ok = runCatching { recorder.stop() }.isSuccess
            recorder.release()
            if (!ok || file.length() !in 1L..MmsFile.MAX_SIZE.toLong()) {
                sheet.dismiss()
                toast("Could not record. Try speaking for a little longer.")
                return
            }
            sheet.setTitle("Voice message")
            sheet.setMessage("Listen before attaching to your MMS.")
            play.isEnabled = true
            done.text = "Attach"
        }
        done.setOnClickListener {
            if (recording) stop() else {
                val note = runCatching { MmsFile("voice.m4a", "audio/mp4", file.readBytes()) }.getOrNull()
                sheet.dismiss()
                if (note != null) attach(note) else toast("Could not attach voice message")
            }
        }
        play.setOnClickListener {
            runCatching {
                val audio = player ?: MediaPlayer().also {
                    player = it
                    it.setDataSource(file.absolutePath)
                    it.prepare()
                    it.setOnCompletionListener { play.text = "Play" }
                }
                if (audio.isPlaying) { audio.pause(); play.text = "Play" }
                else { audio.start(); play.text = "Pause" }
            }.onFailure { toast("Could not play voice message") }
        }
        runCatching {
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioSamplingRate(44100)
            recorder.setAudioEncodingBitRate(40000)
            recorder.setOutputFile(file.absolutePath)
            recorder.setOnInfoListener { _, event, _ ->
                if (event == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) stop()
            }
            recorder.setMaxDuration(46000)
            recorder.prepare()
            recorder.start()
            done.postDelayed({ stop() }, 45000)
        }.onFailure {
            sheet.dismiss()
            toast("Microphone unavailable")
        }
        Unit
    }
}
