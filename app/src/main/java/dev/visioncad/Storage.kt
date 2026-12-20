package dev.visioncad

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.provider.MediaStore
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.*
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.*

internal data class Project(val dir: File, val time: Long, val thumbnail: Bitmap)
private const val MAGIC=0x56434431
private fun folder(base: File)=File(base,"projects")
private fun Bitmap.writePng(out: OutputStream) { check(compress(Bitmap.CompressFormat.PNG,100,out)) }
private fun Bitmap.save(file: File)=file.outputStream().use { writePng(it) }

internal fun listProjects(base: File): List<Project> = folder(base).listFiles().orEmpty()
    .sortedByDescending { it.name }.mapNotNull { dir ->
        val time=dir.name.toLongOrNull() ?: return@mapNotNull null
        val bmp=BitmapFactory.decodeFile(File(dir,"thumb.png").path) ?: return@mapNotNull null
        Project(dir,time,bmp)
    }

/** Only the middle photo is retained. The rest of the capture is transient. */
internal fun storeProject(base: File, scan: Surface, scale: Double?) {
    val root=folder(base)
    val time=System.currentTimeMillis().toString()
    val tmp=File(root,".$time.tmp")
    check(tmp.mkdirs())
    try {
        scan.reference.save(File(tmp,"color.png"))
        scan.depthImage.save(File(tmp,"depth.png"))
        Bitmap.createScaledBitmap(scan.reference,128,128,true).save(File(tmp,"thumb.png"))
        DataOutputStream(File(tmp,"data").outputStream().buffered()).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(scan.captured)
            out.writeBoolean(scan.ai)
            out.writeBoolean(scan.sample)
            out.writeDouble(scale ?: 0.0)
            out.writeInt(scan.geometry.center)
            out.writeInt(scan.geometry.views)
            out.writeInt(scan.geometry.anchors.size)
            scan.geometry.anchors.forEach {
                out.writeDouble(it.x)
                out.writeDouble(it.y)
                out.writeDouble(it.z)
            }
            scan.vertices.forEach { out.writeFloat(it) }
            out.writeInt(scan.faces.size)
            scan.faces.forEach { out.writeShort(it.toInt()) }
        }
        check(tmp.renameTo(File(root,time)))
    } finally { if(tmp.exists()) tmp.deleteRecursively() }
}

internal fun readProject(project: Project): Pair<Surface,Double?> {
    val photo=checkNotNull(BitmapFactory.decodeFile(File(project.dir,"color.png").path))
    val depth=checkNotNull(BitmapFactory.decodeFile(File(project.dir,"depth.png").path))
    return DataInputStream(File(project.dir,"data").inputStream().buffered()).use { input ->
        require(input.readInt()==MAGIC)
        val count=input.readInt()
        val ai=input.readBoolean()
        val sample=input.readBoolean()
        val scale=input.readDouble().takeIf { it>0.0 }
        val center=input.readInt()
        val views=input.readInt()
        val anchors=List(input.readInt().also { require(it in 0..1200) }) {
            Anchor(input.readDouble(),input.readDouble(),input.readDouble())
        }
        val vertices=FloatArray(COUNT*STRIDE) { input.readFloat() }
        val faces=ShortArray(input.readInt().also { require(it in 0..COUNT*6 && it%3==0) }) {
            input.readShort().also { require(it.toInt() in 0 until COUNT) }
        }
        Surface(photo,count,Geometry(center,views,anchors),vertices,faces,depth,ai,sample) to scale
    }
}

private fun ZipOutputStream.entry(name: String, block: ()->Unit) {
    putNextEntry(ZipEntry(name))
    block()
    closeEntry()
}

internal fun writeArchive(out: OutputStream, scan: Surface, scale: Double?) {
    val factor=scale ?: 1.0
    val unit=if(scale==null) "relative units" else "millimetres (user reference)"
    val v=scan.vertices
    val tri=scan.faces
    fun coord(i: Int,axis: Int)=(v[i*STRIDE+axis]*factor).toFloat()
    ZipOutputStream(out.buffered(65536)).use { zip ->
        fun body(name: String,write: BufferedWriter.()->Unit) {
            zip.entry(name) {
                val text=zip.bufferedWriter()
                write.invoke(text)
                text.flush()
            }
        }
        fun point(text: BufferedWriter,x: Double,y: Double,z: Double,rgb: Int) {
            text.appendLine((x*factor).toFloat().toString()+" "+(y*factor).toFloat()+" "+(z*factor).toFloat()+
                " "+((rgb shr 16) and 255)+" "+((rgb shr 8) and 255)+" "+(rgb and 255))
        }
        fun ply(name:String,n:Int,write:BufferedWriter.()->Unit) {
            body(name) {
                appendLine("ply")
                appendLine("format ascii 1.0")
                appendLine("comment VisionCAD $unit")
                appendLine("element vertex $n")
                for(axis in listOf("x","y","z")) appendLine("property float $axis")
                for(c in listOf("red","green","blue")) appendLine("property uchar $c")
                appendLine("end_header")
                write.invoke(this)
            }
        }
        body("README.txt") {
            appendLine("VisionCAD 1.0   /   "+scan.kind+if(scan.sample) "   /   Synthetic example" else "")
            appendLine("Units in OBJ, STL and PLY are $unit. +X right, +Y up, +Z toward the viewer.")
            appendLine("Views used "+scan.geometry.views+" of "+scan.captured+". Triangulated points "+scan.geometry.anchors.size+".")
            appendLine("MiDaS relative depth used = "+scan.ai+". Scale factor = $factor.")
            appendLine("surface.obj uses surface.mtl and color.png. Keep these files together.")
            appendLine("cloud.ply samples the estimated surface. depth.png is a near-bright preview.")
            if(scan.multi) appendLine("matches.ply contains only triangulated landmarks before interpolation.")
            appendLine("This is an open, approximate visible surface with missing and inferred detail.")
            appendLine("No hidden sides, solid volume, guaranteed physical accuracy or printability.")
        }
        zip.entry("color.png") { scan.reference.writePng(zip) }
        zip.entry("depth.png") { scan.depthImage.writePng(zip) }
        body("surface.mtl") { appendLine("newmtl scan\nKd 1 1 1\nKa 0 0 0\nillum 1\nmap_Kd color.png") }
        body("surface.obj") {
            appendLine("# VisionCAD $unit")
            appendLine("mtllib surface.mtl")
            appendLine("o VisionCAD")
            for(i in 0 until COUNT) appendLine("v "+coord(i,0)+" "+coord(i,1)+" "+coord(i,2))
            for(i in 0 until COUNT) appendLine("vt "+v[i*STRIDE+3]+" "+(1f-v[i*STRIDE+4]))
            appendLine("usemtl scan")
            for(i in tri.indices step 3) {
                val a=tri[i]+1
                val b=tri[i+1]+1
                val c=tri[i+2]+1
                appendLine("f $a/$a $b/$b $c/$c")
            }
        }
        ply("cloud.ply",COUNT) {
            for(i in 0 until COUNT) {
                val s=i*STRIDE
                val rgb=scan.reference.getPixel((v[s+3]*(SIDE-1)).roundToInt(),(v[s+4]*(SIDE-1)).roundToInt())
                point(this,v[s].toDouble(),v[s+1].toDouble(),v[s+2].toDouble(),rgb)
            }
        }
        if(scan.multi) ply("matches.ply",scan.geometry.anchors.size) {
            for(p in scan.geometry.anchors) {
                point(this,(p.x-C)*p.z/FOCAL,(C-p.y)*p.z/FOCAL,1-p.z,
                    scan.reference.getPixel(p.x.roundToInt(),p.y.roundToInt()))
            }
        }
        zip.entry("surface.stl") {
            val header=ByteArray(80)
            "VisionCAD open surface in $unit".toByteArray().copyInto(header)
            zip.write(header)
            val bytes=ByteBuffer.allocate(50).order(ByteOrder.LITTLE_ENDIAN)
            bytes.putInt(tri.size/3)
            zip.write(bytes.array(),0,4)
            for(i in tri.indices step 3) {
                val a=tri[i].toInt()*STRIDE
                val b=tri[i+1].toInt()*STRIDE
                val c=tri[i+2].toInt()*STRIDE
                val ux=v[b]-v[a]
                val uy=v[b+1]-v[a+1]
                val uz=v[b+2]-v[a+2]
                val wx=v[c]-v[a]
                val wy=v[c+1]-v[a+1]
                val wz=v[c+2]-v[a+2]
                val x=uy*wz-uz*wy
                val y=uz*wx-ux*wz
                val z=ux*wy-uy*wx
                val len=max(1e-12f,sqrt(x*x+y*y+z*z))
                bytes.clear()
                bytes.putFloat(x/len).putFloat(y/len).putFloat(z/len)
                for(j in i..i+2) for(axis in 0..2) bytes.putFloat(coord(tri[j].toInt(),axis))
                bytes.putShort(0)
                zip.write(bytes.array())
            }
        }
    }
}

internal fun writeExport(app: Context, scan: Surface, scale: Double?): String {
    val stamp=SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(Date())
    val name="VisionCAD_$stamp.zip"
    val resolver=app.contentResolver
    val target=checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME,name)
        put(MediaStore.MediaColumns.MIME_TYPE,"application/zip")
        put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/VisionCAD")
        put(MediaStore.MediaColumns.IS_PENDING,1)
    }))
    try {
        checkNotNull(resolver.openOutputStream(target)).use { writeArchive(it,scan,scale) }
        check(resolver.update(target,ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING,0) },null,null)==1)
        return name
    } catch(e:Exception) {
        resolver.delete(target,null,null)
        throw e
    }
}
