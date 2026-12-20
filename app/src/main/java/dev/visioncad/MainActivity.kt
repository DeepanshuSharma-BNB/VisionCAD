package dev.visioncad

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    internal var linked by mutableStateOf(false)
    internal var ready by mutableStateOf(false)
    internal var busy by mutableStateOf(false)
    internal var denied by mutableStateOf(false)
    internal var hd by mutableStateOf(true)
    internal var live by mutableStateOf<Glasses?>(null)
    internal var pending by mutableStateOf<List<Bitmap>>(emptyList())
    internal var model by mutableStateOf<Surface?>(null)
    internal var scale by mutableStateOf<Double?>(null)
    internal var status by mutableStateOf<String?>(null)
    internal var phase by mutableStateOf<String?>(null)
    internal var fraction by mutableFloatStateOf(0f)
    internal var exporting by mutableStateOf(false)
    internal var saved by mutableStateOf(false)
    internal var local by mutableStateOf<List<Project>>(emptyList())
    // DAT is process-wide. Activity recreation only needs new lifecycle collectors.
    private companion object {
        var datInitialized=false
    }
    private var active=false
    private var asking=false
    private val selector by lazy { AutoDeviceSelector() }
    private var job: Job?=null
    private var linkTimer: Job?=null
    private var access: Job?=null

    private val media=registerForActivityResult(PickMultipleVisualMedia(LIMIT)) { uris ->
        if(uris.isNotEmpty()) process(uris.take(LIMIT))
    }
    private val bluetooth=registerForActivityResult(RequestPermission()) { allow ->
        busy=false
        denied=!allow
        if(allow) lifecycleScope.launch { lifecycle.withResumed { connect() } }
        else status="Enable Nearby devices in Settings to use your glasses. Photo import works without this permission."
    }
    private val requestCamera=registerForActivityResult(Wearables.RequestPermissionContract()) { answer ->
        if(!asking) return@registerForActivityResult
        asking=false
        lifecycleScope.launch {
            lifecycle.withResumed {
                busy=false
                answer.onSuccess { if(it==PermissionStatus.Granted) preview() else status="Allow camera access for VisionCAD in Meta AI." }
                    .onFailure { error,_ -> status=error.description }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT),SystemBarStyle.dark(Color.TRANSPARENT))
        hd=getPreferences(MODE_PRIVATE).getBoolean("hd",true)
        refresh()
        setContent { VisionApp(this) }
    }

    internal fun changeQuality(best:Boolean) {
        hd=best
        getPreferences(MODE_PRIVATE).edit().putBoolean("hd",best).apply()
    }

    private fun allowed() = checkSelfPermission(BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED

    override fun onResume() {
        super.onResume()
        if(allowed()) {
            if(denied) status=null
            denied=false
            initialize()
        }
    }

    private fun initialize(): Boolean {
        if(active) return true
        try {
            if(!datInitialized) {
                Wearables.initialize(applicationContext).onFailure { error,_ -> status=error.description }
                    .onSuccess { datInitialized=true }
            }
            active=datInitialized
        } catch (_:Exception) {
            status="Check that Meta AI is installed and updated."
        }
        if(!active) return false
        lifecycleScope.launch {
            Wearables.registrationState.collect { state ->
                val before=linked
                linked=state==RegistrationState.REGISTERED
                if(linked && !before) status=null
                if(before && !linked) live?.close("VisionCAD disconnected from Meta AI.")
                if(state!=RegistrationState.REGISTERING && state!=RegistrationState.UNREGISTERING && linkTimer!=null) {
                    linkTimer?.cancel()
                    linkTimer=null
                    busy=false
                }
            }
        }
        lifecycleScope.launch {
            Wearables.registrationErrorStream.collect {
                linkTimer?.cancel()
                linkTimer=null
                busy=false
                status=it.description
            }
        }
        lifecycleScope.launch { selector.activeDeviceFlow().collect { ready=it!=null } }
        return true
    }

    internal fun connect(remove:Boolean=false) {
        if(busy || live!=null || job!=null) return
        status=null
        try {
            if(!allowed()) {
                if(denied && !shouldShowRequestPermissionRationale(BLUETOOTH_CONNECT)) {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                } else {
                    busy=true
                    bluetooth.launch(BLUETOOTH_CONNECT)
                }
                return
            }
            if(!initialize()) return
            busy=true
            if(remove || Wearables.registrationState.value!=RegistrationState.REGISTERED) {
                linkTimer=lifecycleScope.launch {
                    delay(35000)
                    busy=false
                    linkTimer=null
                    status="Check the glasses in Meta AI and enable Developer Mode, then retry."
                }
                if(remove) Wearables.startUnregistration(this) else Wearables.startRegistration(this)
                return
            }
            access=lifecycleScope.launch {
                try {
                    val ok=withTimeoutOrNull(12000) {
                        Wearables.checkPermissionStatus(Permission.CAMERA).onSuccess { grant ->
                            if(grant==PermissionStatus.Granted) preview()
                            else {
                                asking=true
                                requestCamera.launch(Permission.CAMERA)
                            }
                        }.onFailure { error,_ -> status=error.description }
                        true
                    }
                    if(ok==null) status="Meta AI did not respond. Try again."
                } catch(e:CancellationException) {
                    throw e
                } catch(_:Exception) {
                    asking=false
                    status="Check the glasses camera permission in Meta AI."
                } finally { if(!asking) busy=false }
            }
        } catch (_:Exception) {
            linkTimer?.cancel()
            linkTimer=null
            busy=false
            status="Couldn’t open Meta AI. Open it manually and check Developer Mode."
        }
    }

    private fun preview() {
        if(!allowed() || live!=null || job!=null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        window.addFlags(FLAG_KEEP_SCREEN_ON)
        status=null
        val stream=Glasses(selector,hd) { message ->
            val taken=live?.images?.toList().orEmpty()
            if(message!=null && taken.isNotEmpty()) pending=taken
            live=null
            status=message
            window.clearFlags(FLAG_KEEP_SCREEN_ON)
        }
        live=stream
        stream.start(lifecycleScope)
    }

    override fun onStop() {
        access?.cancel()
        live?.let { it.close(if(it.images.isEmpty()) null else "Camera stopped. Your captured views are still here.") }
        super.onStop()
    }

    internal fun finishCapture(stream:Glasses) {
        pending=stream.images.toList()
        stream.close()
        if(pending.isNotEmpty()) process()
    }

    internal fun pick() {
        status=null
        try {
            val request=PickVisualMediaRequest.Builder()
                .setMediaType(PickVisualMedia.ImageOnly)
                .setOrderedSelection(true)
                .build()
            media.launch(request)
        } catch (_: ActivityNotFoundException) {
            status="No photo picker is available on this device."
        }
    }

    private fun task(block:suspend CoroutineScope.()->Unit) {
        if(job!=null) return
        status=null
        fraction=0f
        phase="Preparing views"
        window.addFlags(FLAG_KEEP_SCREEN_ON)
        job=lifecycleScope.launch(start=CoroutineStart.LAZY) {
            try {
                block()
            } catch(_: CancellationException) {
                status="Processing cancelled."
            } catch(_: UnsatisfiedLinkError) {
                status="The native scanner could not load on this device."
            } catch(_: Exception) {
                status="Couldn’t reconstruct this set. Try a sharp, well-lit photo or a smaller group of overlapping views."
            } finally {
                job=null
                phase=null
                window.clearFlags(FLAG_KEEP_SCREEN_ON)
            }
        }
        job?.start()
    }

    internal fun process(uris: List<Uri> = emptyList(), example:Boolean=false) = task {
        val frames=when {
            example -> (0..8).map { i ->
                fraction=.2f*i/9f
                phase="Rendering sample view " + (i+1) + " of 9"
                withContext(Dispatchers.Default) { Example.render((i-4)*.070) }
            }
            uris.isNotEmpty() -> uris.mapIndexed { i,uri ->
                fraction=.2f*i/uris.size
                phase="Reading photo " + (i+1) + " of " + uris.size
                withContext(Dispatchers.IO) { readShot(applicationContext,uri) }
            }
            else -> pending
        }
        require(frames.isNotEmpty())
        fraction=.20f
        phase="Matching details between views"
        val geometry=withContext(Dispatchers.Default) {
            initVision()
            val worker=coroutineContext
            reconstruct(frames) { n ->
                worker.ensureActive()
                fraction=.2f+.37f*n/frames.size
            }
        }
        phase="Estimating depth on this phone"
        fraction=.6f
        val prediction=withContext(Dispatchers.Default) {
            try { estimate(applicationContext,frames[geometry.center]) }
            catch(e:Exception) { if(geometry.anchors.isEmpty()) throw e else null }
        }
        phase="Building the surface"
        fraction=.88f
        model=withContext(Dispatchers.Default) {
            surface(frames,geometry,prediction ?: FloatArray(256*256),prediction!=null,example)
        }
        pending=emptyList()
        scale=null
        saved=false
    }

    internal fun cancelTask() { job?.cancel() }

    private fun refresh() {
        lifecycleScope.launch { local=withContext(Dispatchers.IO) { listProjects(filesDir) } }
    }

    internal fun open(project:Project) = task {
        phase="Opening scan"
        val (scan,scaling)=withContext(Dispatchers.IO) { readProject(project) }
        model=scan
        scale=scaling
        saved=true
    }

    internal fun delete(project:Project) {
        lifecycleScope.launch {
            if(!withContext(Dispatchers.IO) { project.dir.deleteRecursively() }) status="Couldn’t delete this scan."
            refresh()
        }
    }

    internal fun home() {
        if(exporting) return
        model=null
        status=null
        scale=null
        saved=false
    }

    internal fun save(export:Boolean) {
        val scan=model ?: return
        if(exporting) return
        val factor=scale
        status=null
        exporting=true
        lifecycleScope.launch {
            try {
                if(export) {
                    val name=withContext(Dispatchers.IO) { writeExport(applicationContext,scan,factor) }
                    status="Saved in Downloads/VisionCAD/$name"
                } else {
                    withContext(Dispatchers.IO) { storeProject(filesDir,scan,factor) }
                    saved=true
                    refresh()
                    status="Saved on this phone."
                }
            } catch(e: CancellationException) {
                throw e
            } catch(_:Exception) {
                status="Couldn’t save. Check free space and retry."
            } finally { exporting=false }
        }
    }
}
