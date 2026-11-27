package it.tuoprogetto.copione.tts

import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Riproduce i file MP3 generati dal cloud con il MediaPlayer di Android. */
class MediaAudioSink : AudioSink {

    private var current: MediaPlayer? = null

    override suspend fun play(file: File) = suspendCancellableCoroutine<Unit> { cont ->
        val player = MediaPlayer()
        current = player

        fun release() {
            try {
                player.release()
            } catch (e: Exception) {
                // già rilasciato
            }
            if (current === player) current = null
        }

        cont.invokeOnCancellation { release() }

        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            player.setDataSource(file.absolutePath)
            player.setOnPreparedListener { it.start() }
            player.setOnCompletionListener {
                release()
                if (cont.isActive) cont.resume(Unit)
            }
            player.setOnErrorListener { _, what, extra ->
                release()
                if (cont.isActive) cont.resumeWithException(IOException("Errore di riproduzione ($what/$extra)"))
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            release()
            if (cont.isActive) cont.resumeWithException(e)
        }
    }

    override fun stop() {
        val p = current ?: return
        current = null
        try {
            p.release()
        } catch (e: Exception) {
            // niente
        }
    }
}
