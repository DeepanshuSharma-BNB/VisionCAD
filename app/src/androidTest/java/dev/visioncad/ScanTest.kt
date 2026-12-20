package dev.visioncad

import android.Manifest
import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.mockdevice.MockDeviceKit
import com.meta.wearable.dat.mockdevice.api.GlassesModel
import com.meta.wearable.dat.mockdevice.api.MockDeviceKitConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.*

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class ScanTest {
    @get:Rule(order=0) val grant=GrantPermissionRule.grant(Manifest.permission.BLUETOOTH_CONNECT)
    @get:Rule(order=1) val ui=createAndroidComposeRule<MainActivity>()
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private val app get()=instrumentation.targetContext
    private fun waitFor(label:String)=ui.waitUntilExactlyOneExists(hasText(label),timeoutMillis=65000L)
    private fun tap(text:String) { ui.onNodeWithText(text).performScrollTo().performClick() }
    private fun note(text:String) { Log.i("VisionTest",text) }

    @Test fun physicalParallaxAndNegativeControls() {
        initVision()
        // Displace a camera at the assumed focal length, rendering three depths.
        fun photo(dx: Double):Bitmap {
            val pixels=IntArray(SIDE*SIDE)
            for(i in pixels.indices) {
                val x=i%SIDE
                val y=i/SIDE
                var z=5.0
                var u=x+(dx*FOCAL/z).roundToInt()
                val mid=x+(dx*FOCAL/3.5).roundToInt()
                val front=x+(dx*FOCAL/2.5).roundToInt()
                if(mid in 60..355 && y in 35..359) { z=3.5; u=mid }
                if(front in 160..315 && y in 160..316) { z=2.5; u=front }
                var noise=(u/5)*43941+(y/5)*349347+(z*130177).toInt()
                noise=(noise xor (noise ushr 13))*1274126177
                val n=30+((noise ushr 11) and 191)
                pixels[i]=Color.rgb(n,255-n/2,n)
            }
            return Bitmap.createBitmap(pixels,SIDE,SIDE,Bitmap.Config.ARGB_8888)
        }
        val frames=(-4..4).map { photo(it*.065) }
        val r=reconstruct(frames) {}
        val near=r.anchors.filter { it.x in 174.0..295.0 && it.y in 176.0..300.0 }.map { it.z }
        val far=r.anchors.filter { it.x>380.0 || it.y>385.0 }.map { it.z }
        note("Three planes, views="+r.views+" tracks="+r.anchors.size+" near="+near.size+" far="+far.size)
        assertTrue(r.views>=3 && near.size>=5 && far.size>=5)
        val ratio=near.median()/far.median()
        note("Near/far depth ratio $ratio, target 0.500")
        assertEquals(.5,ratio,.12)
        val same=frames[4]
        assertFalse(assess(same,same).keep)
        assertFalse(assess(null,Bitmap.createBitmap(SIDE,SIDE,Bitmap.Config.ARGB_8888)).keep)
        assertTrue(reconstruct(listOf(same,same,same)) {}.anchors.isEmpty())
        val matrix=android.graphics.Matrix().apply { setRotate(4f,C.toFloat(),C.toFloat()) }
        val turned=Bitmap.createBitmap(SIDE,SIDE,Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(turned).drawBitmap(same,matrix,android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        assertTrue(reconstruct(listOf(same,turned)) {}.anchors.isEmpty())
        val file=File(app.cacheDir,"one.png")
        file.outputStream().use { same.compress(Bitmap.CompressFormat.PNG,100,it) }
        val imported=readShot(app,Uri.fromFile(file))
        assertEquals(SIDE,imported.width)
        val one=reconstruct(listOf(imported)) {}
        val predicted=estimate(app,imported)
        val scan=surface(listOf(imported),one,predicted,true,false)
        assertTrue(predicted.max()-predicted.min()>.9f)
        assertFalse(scan.multi)
        assertTrue(scan.vertices.all { it.isFinite() })
        file.delete()
        note("Rejected a blank, duplicate and pure camera turn. Single-image inference passed.")
    }

    private fun getExport():Uri? {
        val col=MediaStore.Downloads.EXTERNAL_CONTENT_URI
        app.contentResolver.query(col,arrayOf("_id"),"_display_name LIKE ? AND is_pending=0",
            arrayOf("VisionCAD_%.zip"),"date_added DESC")?.use {
            if(it.moveToFirst()) return ContentUris.withAppendedId(col,it.getLong(0))
        }
        return null
    }

    @Test fun viewerScaleArchiveAndPrivateProject() {
        try {
            tap("Try example")
            ui.waitUntil(timeoutMillis=70000) { ui.activity.model!=null }
            val scan=ui.activity.model!!
            note("Vessel "+scan.geometry.views+" views, "+scan.geometry.anchors.size+" anchors. AI="+scan.ai)
            assertTrue(scan.multi && scan.ai)
            waitFor("Multi-view scan")
            for(mode in listOf("Points","Wire","Depth","Texture")) tap(mode)
            ui.onNodeWithTag("viewer").performScrollTo().performTouchInput { swipeLeft() }
            tap("Reset view")
            tap("Set known distance")
            ui.onNodeWithTag("ruler").performScrollTo().performTouchInput {
                click(Offset(width*.25f,height*.50f))
                click(Offset(width*.75f,height*.50f))
            }
            ui.onNodeWithTag("length").performTextInput("100")
            ui.runOnIdle { ui.activity.currentFocus?.clearFocus() }
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_ESCAPE").close()
            tap("Apply scale")
            val factor=ui.activity.scale!!
            assertEquals(100.0,factor*scan.distance(80*GRID+40,80*GRID+120),.001)
            tap("Save scan")
            waitFor("Saved")
            val p=listProjects(app.filesDir).first()
            val (copy,scale)=readProject(p)
            assertEquals(factor,scale!!,1e-8)
            assertArrayEquals(scan.faces,copy.faces)
            assertArrayEquals(scan.vertices,copy.vertices,0f)
            tap("Export ZIP")
            ui.waitUntil(timeoutMillis=45000) { getExport()!=null }
            val uri=getExport()!!
            val items=mutableMapOf<String,ByteArray>()
            ZipInputStream(app.contentResolver.openInputStream(uri)!!).use { zip ->
                while(true) {
                    val entry=zip.nextEntry ?: break
                    items[entry.name]=zip.readBytes()
                }
            }
            note("Export "+items.keys.joinToString()+"  factor="+factor)
            val data=items.getValue("surface.stl")
            val faces=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt(80)
            assertEquals(scan.faces.size/3,faces)
            assertTrue(faces>1000)
            assertEquals(84+50*faces,data.size)
            val obj=items.getValue("surface.obj").decodeToString().lines()
            assertEquals(COUNT,obj.count { it.startsWith("v ") })
            assertEquals(COUNT,obj.count { it.startsWith("vt ") })
            assertEquals(faces,obj.count { it.startsWith("f ") })
            val points=obj.filter { it.startsWith("v ") }
            fun xyz(i:Int)=points[i].split(" ").drop(1).map { it.toDouble() }
            val a=xyz(80*GRID+40)
            val b=xyz(80*GRID+120)
            assertEquals(100.0,sqrt(a.indices.sumOf { (a[it]-b[it]).pow(2) }),.002)
            assertTrue(items.getValue("cloud.ply").decodeToString().contains("element vertex $COUNT"))
            assertTrue(items.getValue("matches.ply").isNotEmpty())
            assertTrue(items.getValue("color.png").size>100)
            assertTrue(items.getValue("depth.png").size>100)
            note("Saved project round trip and 100 mm scale in exported OBJ passed.")
            app.contentResolver.delete(uri,null,null)
            tap("Home")
            waitFor("Delete")
            ui.onNodeWithContentDescription("Scan thumbnail").performScrollTo().performClick()
            waitFor("Multi-view scan")
            assertEquals(factor,ui.activity.scale!!,1e-8)
            tap("Home")
            tap("Delete")
            waitFor("Delete saved scan?")
            ui.onAllNodesWithText("Delete").onLast().performClick()
            ui.waitUntil(timeoutMillis=8000) { !p.dir.exists() }
        } catch(e:Throwable) {
            runCatching { ui.onRoot().printToLog("VisionTest") }
            throw e
        }
    }

    @Test fun simulateRayBan() {
        val movie=File(app.cacheDir,"motion.mp4")
        instrumentation.context.assets.open("motion.mp4").use { src ->
            movie.outputStream().use { src.copyTo(it) }
        }
        val kit=MockDeviceKit.getInstance(app.applicationContext)
        kit.enable(MockDeviceKitConfig(initiallyRegistered=true,initialPermissionsGranted=false,isDevMode=true))
        try {
            kit.permissions.set(Permission.CAMERA,PermissionStatus.Denied)
            kit.permissions.setRequestResult(Permission.CAMERA,PermissionStatus.Granted)
            val glasses=kit.pairGlasses(GlassesModel.RAYBAN_META).getOrThrow()
            glasses.powerOn()
            glasses.unfold()
            glasses.don()
            glasses.services.camera.setCameraFeed(Uri.fromFile(movie))
            waitFor("Glasses connected")
            tap("Open preview")
            waitFor("LIVE")
            tap("Start scan")
            waitFor("SCANNING")
            ui.waitUntil(timeoutMillis=37000) { (ui.activity.live?.images?.size ?: 0)>=5 }
            note("Stream accepted "+ui.activity.live!!.images.size+" overlapping frames")
            instrumentation.uiAutomation.takeScreenshot()?.let { preview ->
                File(app.cacheDir,"scan.png").outputStream().use { preview.compress(Bitmap.CompressFormat.PNG,100,it) }
            }
            tap("Finish scan")
            ui.waitUntil(timeoutMillis=65000) { ui.activity.model!=null }
            val scan=ui.activity.model!!
            assertTrue(scan.captured>=5 && scan.ai && scan.faces.isNotEmpty())
            note("Mock device result "+scan.kind+" views="+scan.geometry.views+" matches="+scan.geometry.anchors.size)
            tap("Home")
            waitFor("Discard")
            ui.onNodeWithText("Discard").performClick()
            waitFor("Open preview")
            Thread.sleep(950)
            tap("Open preview")
            waitFor("LIVE")
            ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            waitFor("Open preview")
            assertNull(ui.activity.live)
            note("Mock registration, camera access, capture, stop, restart and foreground-only stream passed.")
        } catch (e:Throwable) {
            runCatching { ui.onRoot().printToLog("VisionTest") }
            throw e
        } finally {
            kit.disable()
            movie.delete()
        }
    }
}
