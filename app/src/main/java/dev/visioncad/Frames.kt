package dev.visioncad

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import org.opencv.video.Video
import java.nio.ByteBuffer
import kotlin.math.*

internal const val SIDE = 448
internal const val LIMIT = 24
internal const val FOCAL = 445.0
internal const val C = (SIDE - 1) / 2.0

private val loaded by lazy { OpenCVLoader.initLocal() }
internal fun initVision() { check(loaded) { "OpenCV could not start" } }

// Explicit lifetimes for native matrices, including exits due to bad camera data.
internal class Arena : AutoCloseable {
    private val buffers = mutableListOf<Mat>()
    fun <T:Mat> hold(mat: T): T = mat.also { buffers.add(it) }
    fun mat() = hold(Mat())
    override fun close() { for (i in buffers.indices.reversed()) buffers[i].release() }
}

internal fun readShot(app: Context, uri: Uri): Bitmap {
    val source = ImageDecoder.createSource(app.contentResolver, uri)
    return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val w = info.size.width
        val h = info.size.height
        require(min(w,h) >= 80 && max(w,h).toLong() < 8L * min(w,h))
        val scale = SIDE.toDouble() / min(w,h)
        val tw = (w*scale).roundToInt()
        val th = (h*scale).roundToInt()
        decoder.setTargetSize(tw, th)
        val x=(tw-SIDE)/2
        val y=(th-SIDE)/2
        decoder.crop = Rect(x,y,x+SIDE,y+SIDE)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
    }
}

internal fun videoImage(source: ByteBuffer, w: Int, h: Int): Bitmap? {
    if (w !in 64..4096 || h !in 64..4096 || (w or h) and 1 != 0) return null
    val size = w*h*3/2
    val raw = source.duplicate()
    if (raw.remaining() < size) raw.rewind()
    if (raw.remaining() < size) return null
    return Arena().use { a ->
        val bytes = ByteArray(size)
        raw.get(bytes)
        val i420 = a.hold(Mat(h*3/2,w,CvType.CV_8UC1))
        i420.put(0,0,bytes)
        val rgb = a.mat()
        Imgproc.cvtColor(i420,rgb,Imgproc.COLOR_YUV2RGBA_I420)
        val n=min(w,h)
        val square=a.hold(rgb.submat((h-n)/2,(h-n)/2+n,(w-n)/2,(w-n)/2+n))
        val out=a.mat()
        Imgproc.resize(square,out,Size(SIDE.toDouble(),SIDE.toDouble()))
        Bitmap.createBitmap(SIDE,SIDE,Bitmap.Config.ARGB_8888).also { Utils.matToBitmap(out,it) }
    }
}

internal fun Arena.gray(image: Bitmap): Mat {
    val rgba = mat()
    Utils.bitmapToMat(image,rgba)
    val gray = mat()
    Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2GRAY)
    rgba.release()
    return gray
}

internal fun features(gray: Mat, maximum: Int): Array<Point> = Arena().use { a ->
    val points=a.hold(MatOfPoint())
    Imgproc.goodFeaturesToTrack(gray,points,maximum,0.008,if(maximum>400) 8.0 else 15.0)
    if (points.empty()) emptyArray() else points.toArray()
}

internal data class Track(val id: Int, val here: Point)

/** Reject tracks that don't make the round trip or terminate outside the crop. */
internal fun follow(from: Mat, to: Mat, seeds: List<Track>): List<Track> = Arena().use { a ->
    if (seeds.isEmpty()) return emptyList()
    val start=a.hold(MatOfPoint2f(*seeds.map { it.here }.toTypedArray()))
    val forward=a.hold(MatOfPoint2f())
    val backward=a.hold(MatOfPoint2f())
    val ok=a.hold(MatOfByte())
    val valid=a.hold(MatOfByte())
    val diff=a.hold(MatOfFloat())
    Video.calcOpticalFlowPyrLK(from,to,start,forward,ok,diff)
    Video.calcOpticalFlowPyrLK(to,from,forward,backward,valid,a.hold(MatOfFloat()))
    val f=forward.toArray()
    val b=backward.toArray()
    val m=ok.toArray()
    val v=valid.toArray()
    val err=diff.toArray()
    seeds.mapIndexedNotNull { i, t ->
        val p=f[i]
        if (m[i].toInt()==0 || v[i].toInt()==0 || err[i]>27f ||
            p.x !in 3.0..(SIDE-4.0) || p.y !in 3.0..(SIDE-4.0) ||
            distance(b[i],t.here)>1.3) null else Track(t.id,p)
    }
}

internal fun distance(a: Point, b: Point) = hypot(a.x-b.x,a.y-b.y)
internal fun List<Double>.median() = sorted()[size/2]
internal data class Advice(val keep: Boolean, val tip: String)

internal fun assess(previous: Bitmap?, next: Bitmap): Advice = Arena().use { a ->
    val gray=a.gray(next)
    val edges=a.mat()
    Imgproc.Laplacian(gray,edges,CvType.CV_32F)
    val spread=a.hold(MatOfDouble())
    Core.meanStdDev(edges,a.hold(MatOfDouble()),spread)
    if (spread.toArray()[0]<3.2) return Advice(false,"Hold steady and add more light.")
    val points=features(gray,150)
    if(points.size<28) return Advice(false,"Aim at a surface with more detail.")
    if(previous==null) return Advice(true,"Step slowly sideways. Keep the subject centred.")
    val old=a.gray(previous)
    val seeds=features(old,180)
    val links=follow(old,gray,seeds.mapIndexed { i,p -> Track(i,p) })
    if(links.size<max(18,seeds.size/4)) return Advice(false,"Move back towards your last view to restore overlap.")
    val travel=links.map { distance(it.here,seeds[it.id]) }.median()
    when {
        travel<9 -> Advice(false,"Move sideways a little more. Keep facing the object.")
        travel>0.22*SIDE -> Advice(false,"Return slightly and move more slowly.")
        else -> Advice(true,"Good overlap. Continue a slow arc.")
    }
}
