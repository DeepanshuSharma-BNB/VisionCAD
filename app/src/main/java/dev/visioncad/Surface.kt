package dev.visioncad

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.*

internal const val GRID=161
internal const val COUNT=GRID*GRID
private const val MODEL=256
internal const val STRIDE=5 // x,y,z,u,v

internal data class Surface(
    val reference: Bitmap, val captured: Int,
    val geometry: Geometry,
    val vertices: FloatArray,
    val faces: ShortArray,
    val depthImage: Bitmap,
    val ai: Boolean,
    val sample: Boolean
) {
    val multi get()=geometry.anchors.isNotEmpty()
    val kind get()=if(multi) "Multi-view scan" else "AI depth estimate"
    fun distance(i: Int,j: Int): Double {
        var d=0.0
        for(k in 0..2) d+=(vertices[i*STRIDE+k]-vertices[j*STRIDE+k]).toDouble().pow(2)
        return sqrt(d)
    }
}

internal fun estimate(app: Context, image: Bitmap): FloatArray {
    val model=app.assets.openFd("midas_small_256_fp16.tflite").use { fd ->
        FileInputStream(fd.fileDescriptor).channel.use {
            it.map(FileChannel.MapMode.READ_ONLY,fd.startOffset,fd.declaredLength)
        }
    }
    // Some CPU delegates reject the fp16 graph during allocation or the first run.
    return try {
        infer(model,image,true)
    } catch (_: RuntimeException) {
        model.rewind()
        infer(model,image,false)
    }
}

private fun infer(model: ByteBuffer, image: Bitmap, useXnnpack: Boolean): FloatArray {
    val session=Interpreter(model,Interpreter.Options().setNumThreads(3).setUseXNNPACK(useXnnpack))
    try {
        val n=MODEL*MODEL
        val inTensor=session.getInputTensor(0)
        check(inTensor.numBytes()==12*n && session.getOutputTensor(0).numBytes()==4*n)
        val hwc=inTensor.shape().last()==3
        val rgb=IntArray(n)
        Bitmap.createScaledBitmap(image,MODEL,MODEL,true).getPixels(rgb,0,MODEL,0,0,MODEL,MODEL)
        val input=ByteBuffer.allocateDirect(12*n).order(ByteOrder.nativeOrder())
        val output=ByteBuffer.allocateDirect(4*n).order(ByteOrder.nativeOrder())
        val mean=floatArrayOf(.485f,.456f,.406f)
        val std=floatArrayOf(.229f,.224f,.225f)
        for(i in 0 until n) for(c in 0..2) {
            val value=((rgb[i] ushr (16-8*c)) and 255)/255f
            input.putFloat(4*(if(hwc) i*3+c else c*n+i),(value-mean[c])/std[c])
        }
        session.run(input,output)
        val depth=FloatArray(n)
        output.rewind()
        output.asFloatBuffer().get(depth)
        check(depth.all { it.isFinite() })
        val sorted=depth.sortedArray()
        val low=sorted[n/50]
        val range=max(.00001f,sorted[n*49/50]-low)
        for(i in depth.indices) depth[i]=((depth[i]-low)/range).coerceIn(0f,1f)
        return depth
    } finally { session.close() }
}

private fun FloatArray.at(x: Double,y: Double): Double {
    val u=x*(MODEL-1)/(SIDE-1)
    val v=y*(MODEL-1)/(SIDE-1)
    val ix=u.toInt().coerceIn(0,MODEL-2)
    val iy=v.toInt().coerceIn(0,MODEL-2)
    val fx=u-ix
    val fy=v-iy
    val i=iy*MODEL+ix
    return (this[i]*(1-fx)+this[i+1]*fx)*(1-fy)+
        (this[i+MODEL]*(1-fx)+this[i+MODEL+1]*fx)*fy
}

/** Use inverse depth for interpolation. Each track casts a short-range vote,
 * falling off across both distance and MiDaS discontinuities. The prior has
 * little influence at tracked pixels and fills gaps without metric claims. */
internal fun depths(anchors: List<Anchor>, model: FloatArray): FloatArray {
    val sums=DoubleArray(COUNT)
    val weights=DoubleArray(COUNT)
    val prior=DoubleArray(COUNT)
    val step=(SIDE-1).toDouble()/(GRID-1)
    for(i in prior.indices) prior[i]=model.at((i%GRID)*step,(i/GRID)*step)
    if(anchors.isEmpty()) return FloatArray(COUNT) { (1.0/(0.76+prior[it]*.50)).toFloat() }
    val disp=anchors.map { 1.0/it.z }.sorted()
    val minD=disp[disp.size/50]
    val maxD=disp[disp.size*49/50]
    val center=disp[disp.size/2]
    val midAI=anchors.map { model.at(it.x,it.y) }.median()
    var cov=0.0
    var variance=0.0
    for(p in anchors) {
        val d=model.at(p.x,p.y)-midAI
        cov+=d*((1/p.z).coerceIn(minD,maxD)-center)
        variance+=d*d
    }
    val slope=(cov/max(variance,.001)).coerceIn(0.0,maxD-minD)
    for(p in anchors) {
        val dis=(1.0/p.z).coerceIn(minD,maxD)
        val ai=model.at(p.x,p.y)
        val x=p.x/step
        val y=p.y/step
        for(gy in max(0,y.toInt()-15)..min(GRID-1,y.toInt()+15)) {
            for(gx in max(0,x.toInt()-15)..min(GRID-1,x.toInt()+15)) {
                val i=gy*GRID+gx
                val dr=(gy-y)*(gy-y)+(gx-x)*(gx-x)
                val diff=prior[i]-ai
                val weight=exp(-dr/95.0-16*diff*diff)/(dr+0.8)
                weights[i]+=weight
                sums[i]+=weight*(dis+slope*diff*0.35)
            }
        }
    }
    return FloatArray(COUNT) { i ->
        val global=(center+slope*(prior[i]-midAI)).coerceIn(minD,maxD)
        val d=(sums[i]+global*.004)/(weights[i]+.004)
        (1.0/d.coerceIn(minD,maxD)).toFloat()
    }
}

internal fun surface(images: List<Bitmap>, geometry: Geometry, model: FloatArray,
                     ai: Boolean, sample: Boolean): Surface {
    val depth=depths(geometry.anchors,model)
    val near=depth.min()
    val far=depth.max()
    val pixels=IntArray(COUNT)
    val vertices=FloatArray(STRIDE*COUNT)
    val faces=ShortArray((GRID-1)*(GRID-1)*6)
    var length=0
    fun triangle(i: Int,j: Int,k: Int) {
        val lo=minOf(depth[i],depth[j],depth[k])
        if(maxOf(depth[i],depth[j],depth[k])-lo>0.065f*lo) return
        faces[length++]=i.toShort()
        faces[length++]=j.toShort()
        faces[length++]=k.toShort()
    }
    for(i in 0 until COUNT) {
        val u=(i%GRID).toFloat()/(GRID-1)
        val v=(i/GRID).toFloat()/(GRID-1)
        val z=depth[i]
        val s=i*STRIDE
        vertices[s]=((u*(SIDE-1)-C)*z/FOCAL).toFloat()
        vertices[s+1]=((C-v*(SIDE-1))*z/FOCAL).toFloat()
        vertices[s+2]=1f-z
        vertices[s+3]=u
        vertices[s+4]=v
        val d=((far-z)/max(.00001f,far-near)).coerceIn(0f,1f)
        pixels[i]=Color.rgb((10+222*d*d).toInt(),(23+223*d).toInt(),(64+162*sin(d*2.7)).toInt())
        if(i%GRID<GRID-1 && i/GRID<GRID-1) {
            triangle(i,i+GRID,i+1)
            triangle(i+1,i+GRID,i+GRID+1)
        }
    }
    val map=Bitmap.createBitmap(pixels,GRID,GRID,Bitmap.Config.ARGB_8888)
    return Surface(images[geometry.center],images.size,geometry,vertices,faces.copyOf(length),map,ai,sample)
}
