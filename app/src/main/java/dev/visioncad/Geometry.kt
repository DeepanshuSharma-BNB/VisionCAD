package dev.visioncad

import android.graphics.Bitmap
import org.opencv.calib3d.Calib3d
import org.opencv.core.*
import kotlin.math.*

internal data class Anchor(val x: Double, val y: Double, val z: Double)
internal data class Geometry(val center: Int, val views: Int, val anchors: List<Anchor>)
private data class PairDepth(val depths: Map<Int,Double>,val baseline: Double)

/** Track once outwards in each direction so each corner retains the same identity.
 * Each accepted pair has its own unknown scale. Fit these using common landmarks. */
internal fun reconstruct(images: List<Bitmap>, progress: (Int) -> Unit): Geometry = Arena().use { a ->
    val ref=images.size/2
    val fallback=Geometry(ref,1,emptyList())
    if(images.size<2) return fallback
    val gray=images.map { a.gray(it) }
    val start=features(gray[ref],1200)
    if(start.size<32) return fallback
    val camera=a.hold(Mat.eye(3,3,CvType.CV_64F))
    camera.put(0,0,FOCAL,0.0,C,0.0,FOCAL,C,0.0,0.0,1.0)
    val fits=mutableListOf<PairDepth>()
    var step=0
    for(direction in listOf(1,-1)) {
        var tracks=start.mapIndexed { i,p -> Track(i,p) }
        var k=ref+direction
        while(k in gray.indices && tracks.size>=30) {
            progress(++step)
            tracks=follow(gray[k-direction],gray[k],tracks)
            if(tracks.size>=30) {
                val fit=try { solvePair(start,tracks,camera) } catch (_: CvException) { null }
                if(fit!=null) fits.add(fit)
            }
            k+=direction
        }
    }
    if(fits.isEmpty()) return fallback
    val samples=Array(start.size) { mutableListOf<Double>() }
    var used=1
    for(fit in fits.sortedByDescending { sqrt(it.depths.size.toDouble())*min(it.baseline,0.13) }) {
        val scale = if(used==1) 1.0/fit.depths.values.toList().median() else {
            val common=fit.depths.mapNotNull { (i,d) ->
                if(samples[i].isEmpty()) null else samples[i].median()/d
            }
            if(common.size<18) continue
            val factor=common.median()
            if(common.map { abs(it/factor-1) }.median()>0.17) continue
            factor
        }
        fit.depths.forEach { (i,z) ->
            val scaled=z*scale
            if(scaled in 0.23..3.0 && (samples[i].isEmpty() ||
                    abs(scaled/samples[i].median()-1)<0.32)) samples[i].add(scaled)
        }
        used++
    }
    val anchors=start.indices.mapNotNull { i ->
        if(samples[i].isEmpty()) null else Anchor(start[i].x,start[i].y,samples[i].median())
    }
    if(anchors.size<26) fallback else Geometry(ref,used,anchors)
}

private fun solvePair(origin: Array<Point>, tracks: List<Track>, k: Mat): PairDepth? = Arena().use { a ->
    val left=tracks.map { origin[it.id] }
    val right=tracks.map { it.here }
    if(tracks.indices.map { distance(left[it],right[it]) }.median()<5.0) return null
    val first=a.hold(MatOfPoint2f(*left.toTypedArray()))
    val second=a.hold(MatOfPoint2f(*right.toTypedArray()))
    // One homography explains a flat wall, an unmoving camera or a pure turn.
    val planar=a.mat()
    val h=a.hold(Calib3d.findHomography(first,second,Calib3d.RANSAC,1.5,planar))
    if(h.empty() || Core.countNonZero(planar)>tracks.size*0.92) return null
    val mask=a.mat()
    val e=a.hold(Calib3d.findEssentialMat(first,second,k,Calib3d.RANSAC,0.999,0.85,1500,mask))
    if(e.rows()!=3 || e.cols()!=3) return null
    val r=a.mat()
    val t=a.mat()
    val count=Calib3d.recoverPose(e,first,second,k,r,t,mask)
    if(count<26 || count<0.44*tracks.size) return null
    val rot=DoubleArray(9)
    val trans=DoubleArray(3)
    r.get(0,0,rot)
    t.get(0,0,trans)
    val keep=ByteArray(tracks.size)
    mask.get(0,0,keep)
    val depths=mutableMapOf<Int,Double>()
    val cells=mutableSetOf<Int>()
    // Linear least squares for depth in the reference camera. For each bearing
    // d, project R*d*z + t into the other camera and solve both equations.
    val (tx,ty,tz)=trans
    for(i in tracks.indices) {
        if(keep[i].toInt()==0) continue
        val x=(left[i].x-C)/FOCAL
        val y=(left[i].y-C)/FOCAL
        val u=(right[i].x-C)/FOCAL
        val v=(right[i].y-C)/FOCAL
        val rx=rot[0]*x+rot[1]*y+rot[2]
        val ry=rot[3]*x+rot[4]*y+rot[5]
        val rz=rot[6]*x+rot[7]*y+rot[8]
        val ax=rx-u*rz
        val ay=ry-v*rz
        val d2=ax*ax+ay*ay
        if(d2<0.00032) continue
        val depth=((u*tz-tx)*ax+(v*tz-ty)*ay)/d2
        val z2=depth*rz+tz
        if(depth !in 0.6..49.9 || z2<0.6) continue
        val error=FOCAL*hypot((depth*rx+tx)/z2-u,(depth*ry+ty)/z2-v)
        if(error>1.8) continue
        cells.add((left[i].y*4/SIDE).toInt()*4+(left[i].x*4/SIDE).toInt())
        depths[tracks[i].id]=depth
    }
    if(depths.size<26 || cells.size<4 || depths.size<tracks.size*0.38) return null
    val sorted=depths.values.sorted()
    val mid=sorted[sorted.size/2]
    if(sorted[sorted.size*9/10]-sorted[sorted.size/10] < 0.045*mid) return null
    PairDepth(depths,1.0/mid)
}
