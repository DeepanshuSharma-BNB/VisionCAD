package dev.visioncad

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.runtime.*
import com.meta.wearable.dat.camera.Camera
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.DeviceSelector
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.DeviceSessionError
import kotlinx.coroutines.*

internal class Glasses(
    private val selector: DeviceSelector, private val high: Boolean,
    private val end: (String?) -> Unit,
) {
    var image by mutableStateOf<Bitmap?>(null)
        private set
    var capturing by mutableStateOf(false)
        private set
    var guidance by mutableStateOf("Centre a stationary, textured subject.")
        private set
    val images = mutableStateListOf<Bitmap>()
    val full get() = images.size>=LIMIT
    private var running: Job?=null
    private var device: DeviceSession?=null
    private var camera: Camera?=null
    private var closed=false
    private var tick=0L
    private var lastChoice=0L

    fun start(scope: CoroutineScope) {
        tick=SystemClock.elapsedRealtime()
        running=scope.launch(start=CoroutineStart.LAZY) {
            try {
                withContext(Dispatchers.Default) { initVision() }
                Wearables.createSession(selector).onFailure { error,_ -> problem(error) }
                    .onSuccess { session ->
                        device=session
                        launch(start=CoroutineStart.UNDISPATCHED) {
                            session.errors.collect { error ->
                                if(error!=DeviceSessionError.DWA_OUT_OF_STU_RANGE) problem(error)
                            }
                        }
                        launch(start=CoroutineStart.UNDISPATCHED) {
                            session.state.collect { state ->
                                if(!closed) when(state) {
                                    DeviceSessionState.STARTED -> if(camera==null) openCamera(this,session)
                                    DeviceSessionState.STOPPED -> close("Glasses disconnected.")
                                    DeviceSessionState.PAUSED -> guidance="Camera paused. Check the glasses."
                                    else -> Unit
                                }
                            }
                        }
                        if(!closed) session.start()
                    }
                while(isActive && !closed) {
                    delay(500)
                    val elapsed=SystemClock.elapsedRealtime()-tick
                    if(elapsed>3500) guidance="Waiting for video. Put on your glasses and check Meta AI."
                    if(elapsed>19000) close("No video received. Check Meta AI or try Standard quality.")
                }
            } catch(e: CancellationException) {
                throw e
            } catch(_: Exception) {
                close("Couldn’t open the glasses camera. Check Meta AI and try again.")
            } catch(_: UnsatisfiedLinkError) {
                close("This device cannot load the camera libraries.")
            }
        }
        running?.start()
    }

    private fun problem(error: DeviceSessionError) {
        close(when(error) {
            DeviceSessionError.NO_ELIGIBLE_DEVICE -> "Check Bluetooth, put on the glasses and enable Developer Mode in Meta AI."
            DeviceSessionError.DEVICE_NOT_WORN -> "Put on your glasses and start the preview again."
            DeviceSessionError.DAT_APP_ON_THE_GLASSES_UPDATE_REQUIRED -> "Update the developer app on your glasses in Meta AI."
            else -> error.description
        })
    }

    private fun openCamera(scope: CoroutineScope,session: DeviceSession) {
        val quality=if(high) VideoQuality.HIGH else VideoQuality.MEDIUM
        session.addCamera(StreamConfiguration(videoQuality=quality,frameRate=24,compressVideo=false))
            .onFailure { error,_ -> close(error.description) }
            .onSuccess { source ->
                camera=source
                val stream=source.stream
                scope.launch(Dispatchers.Default) {
                    var previous=0L
                    stream.videoStream.collect { frame ->
                        val now=SystemClock.elapsedRealtime()
                        if(frame.isCodecConfig || frame.isCompressed || now-previous<75) return@collect
                        previous=now
                        val preview=videoImage(frame.buffer,frame.width,frame.height) ?: return@collect
                        withContext(Dispatchers.Main.immediate) { accept(preview,now) }
                    }
                }
                scope.launch(start=CoroutineStart.UNDISPATCHED) {
                    stream.errorStream.collect { issue ->
                        if(issue.toString()!="STREAM_ERROR") close(issue.description)
                    }
                }
                scope.launch(start=CoroutineStart.UNDISPATCHED) {
                    var streamed=false
                    stream.state.collect { state ->
                        when(state) {
                            StreamState.STREAMING -> { streamed=true; tick=SystemClock.elapsedRealtime() }
                            StreamState.CLOSED -> close("Camera closed.")
                            StreamState.STOPPED -> if(streamed) close("The camera stopped.")
                            else -> Unit
                        }
                    }
                }
                if(!closed) stream.start().onFailure { error,_ -> close(error.description) }
            }
    }

    private suspend fun accept(frame: Bitmap, now: Long) {
        if(closed) return
        tick=now
        image=frame
        if(!capturing || full || now-lastChoice<290) return
        lastChoice=now
        val last=images.lastOrNull()
        val check=withContext(Dispatchers.Default) { assess(last,frame) }
        if(!closed && capturing) {
            if(check.keep) images.add(frame)
            guidance=if(full) "All 24 views collected. Finish your scan." else check.tip
        }
    }

    fun record() {
        if(closed || image==null) return
        guidance="Hold still for the first view."
        capturing=true
    }

    fun close(reason: String?=null) {
        if(closed) return
        closed=true
        running?.cancel()
        runCatching { camera?.stop() }
        runCatching { device?.stop() }
        camera=null
        device=null
        image=null
        end(reason)
    }
}
