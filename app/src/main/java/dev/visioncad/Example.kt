package dev.visioncad

import android.graphics.Bitmap
import kotlin.math.*

/** A procedural ceramic vessel, rendered independently from each camera position.
 * No precomputed depth is exposed to the reconstruction. Units are arbitrary. */
internal object Example {
    private val ys=doubleArrayOf(-1.06,-.97,-.93,-.62,-.51,-.26,-.04,.62,.91,.98)
    private val widths=doubleArrayOf(.37,.37,.31,.31,.405,.67,.737,.682,.54,.50)

    private fun hash(x:Int,y:Int):Double {
        var n=x*13856347 + y*8657429
        n=(n xor (n ushr 13))*1274126177
        return ((n xor (n ushr 16)) and 65535)/65535.0
    }

    private fun tint(base:Int,f:Double):Int {
        fun channel(k:Int)=(((base shr k) and 255)*f).toInt().coerceIn(0,255)
        return (255 shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    fun render(offset:Double):Bitmap {
        val out=IntArray(SIDE*SIDE)
        for(i in out.indices) {
            val rx=(i%SIDE-C)/FOCAL
            val ry=(i/SIDE-C)/FOCAL
            var z=if(ry>.98/4.7) .98/ry else 4.7
            var hit=-1
            var slope=0.0
            // Solve (offset + rx*z)^2 + (z-3.1)^2 = radius(ry*z)^2.
            for(j in 0 until widths.lastIndex) {
                val m=(widths[j+1]-widths[j])/(ys[j+1]-ys[j])
                val q=widths[j]-m*ys[j]
                val a=rx*rx+1-m*m*ry*ry
                val b=offset*rx-3.1-q*m*ry
                val d=b*b-a*(offset*offset+3.1*3.1-q*q)
                if(d<0) continue
                val t=(-b-sqrt(d))/a
                if(t>0 && t<z && ry*t>=ys[j] && ry*t<=ys[j+1]) {
                    hit=j
                    z=t
                    slope=m
                }
            }
            val x=offset+rx*z
            val y=ry*z
            if(hit<0) {
                val floor=z<4.7
                val v=if(floor) z else y
                val gx=(x+5)*3
                val gy=(v+5)*3
                val grout=gx%1<.030 || gy%1<.030
                val h=hash((gx*9).toInt(),(gy*9).toInt())
                val fleck=if(h>.89) 0.79 else 1.0
                val grain=hash((gx*43).toInt(),(gy*43).toInt())
                val shadow=if(floor) 1-.7*exp(-2.2*(x-.2)*(x-.2)-2*(z-3.25)*(z-3.25)) else 1.0
                val color=if(grout) 0x798684 else if(floor) 0xe7d2ab else 0xadbdbd
                out[i]=tint(color,shadow*fleck*(.82+.24*hash(gx.toInt(),gy.toInt())+.08*grain))
            } else {
                val angle=atan2(x,3.1-z)
                val u=angle+4
                val v=y+1.1
                val light=(-.52*sin(angle)+.48*slope+.65*cos(angle))/sqrt(1+slope*slope)
                val band=abs(y-.14)
                val wave=sin(21*u)*.042
                val spot=hash((u*21).toInt(),(v*25).toInt())
                val grain=hash((u*110).toInt(),(v*130).toInt())
                val glaze=when {
                    hit==0 || hit==8 || abs(band-.402)<.022 -> 0xd98949
                    abs(band-.34)<.029 || abs(y-.14-wave)<.029 -> 0xffe6ab
                    band<.27 && cos(21*u)+cos(29*v)>1.08 -> 0xffb76b
                    spot>.88 && (u*21)%1 in .12..0.80 && (v*25)%1 in .12..0.80 -> 0x73c2be
                    band<.27 -> 0x174665
                    else -> 0x1b999b
                }
                out[i]=tint(glaze,(.48+.65*max(0.0,light))*(.83+.19*grain+.13*spot))
            }
        }
        return Bitmap.createBitmap(out,SIDE,SIDE,Bitmap.Config.ARGB_8888)
    }
}
