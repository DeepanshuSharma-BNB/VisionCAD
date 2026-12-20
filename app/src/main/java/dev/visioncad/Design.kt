package dev.visioncad

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.*

internal val Ink=Color(0xFF07111F)
internal val Panel=Color(0xFF101F32)
internal val Border=Color(0xFF263B51)
internal val Paper=Color(0xFFF0F7FF)
internal val Muted=Color(0xFFA8BBCF)
internal val Sea=Color(0xFF47E4D2)
internal val Honey=Color(0xFFFFCC89)
internal val Rim=RoundedCornerShape(18.dp)
internal val Colors=darkColorScheme(primary=Sea,onPrimary=Ink,surface=Ink,background=Ink,
    surfaceContainerHigh=Panel,surfaceVariant=Panel,onSurface=Paper,onBackground=Paper,onSurfaceVariant=Muted)

@Composable internal fun Action(label:String,modifier:Modifier=Modifier,enabled:Boolean=true,primary:Boolean=false,
                                action:()->Unit) {
    Button(onClick=action,modifier=modifier.heightIn(min=54.dp),enabled=enabled,shape=RoundedCornerShape(15.dp),
        border=if(primary) null else BorderStroke(1.dp,Border),
        colors=ButtonDefaults.buttonColors(containerColor=if(primary) Sea else Panel,contentColor=if(primary) Ink else Paper),
        contentPadding=PaddingValues(horizontal=12.dp,vertical=12.dp)) {
        Text(label,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
    }
}

@Composable internal fun Sub(text:String,color:Color=Muted,modifier:Modifier=Modifier) {
    Text(text,modifier,fontSize=14.sp,lineHeight=20.sp,color=color)
}
@Composable internal fun Label(text:String,color:Color=Sea,modifier:Modifier=Modifier) {
    Text(text,modifier,color=color,fontFamily=FontFamily.Monospace,fontWeight=FontWeight.Medium,
        fontSize=11.sp,letterSpacing=1.1.sp)
}
@Composable internal fun Heading(text:String) {
    Text(text,color=Paper,fontSize=25.sp,letterSpacing=(-.7).sp,fontWeight=FontWeight.SemiBold)
}
@Composable internal fun Hint(message:String?) {
    if(message!=null) Sub(message,Honey,Modifier.fillMaxWidth().background(Honey.copy(alpha=.075f),Rim).padding(14.dp))
}
@Composable internal fun Status(connected:Boolean, text:String) {
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
        Box(Modifier.size(8.dp).background(if(connected) Sea else Honey,CircleShape))
        Text(text,color=Paper,fontSize=14.sp,fontWeight=FontWeight.Medium)
    }
}

@Composable internal fun Brand(right:@Composable ()->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Image(painterResource(R.drawable.vision),null,modifier=Modifier.size(50.dp).clip(RoundedCornerShape(14.dp)))
        Spacer(Modifier.width(5.dp))
        Text("Vision",fontWeight=FontWeight.SemiBold,color=Paper,fontSize=23.sp,letterSpacing=(-.7).sp)
        Text("CAD",fontWeight=FontWeight.Bold,color=Sea,fontSize=23.sp,letterSpacing=(-.7).sp)
        Spacer(Modifier.weight(1f))
        right()
    }
}

/** Parametric profile illustration. The sample itself runs through the full scanner. */
@Composable internal fun Illustration() {
    Canvas(Modifier.fillMaxWidth().height(204.dp).clip(Rim).background(
        Brush.linearGradient(listOf(Color(0xFF10263B),Color(0xFF0A192C))))) {
        val scale=size.height/210f
        val mid=size.width/2
        val base=size.height*.51f
        val thin=scale*.7f
        fun project(x:Float,y:Float,z:Float)=Offset(mid+x*scale,base+(y*.90f+z*.31f)*scale)
        for(i in -18..18) {
            val p=i*17f
            val line=Color(0x193E8194)
            drawLine(line,project(p-440f,84f,-440f),project(p+440f,84f,440f),thin)
            drawLine(line,project(p+440f,84f,-440f),project(p-440f,84f,440f),thin)
        }
        drawCircle(Brush.radialGradient(listOf(Sea.copy(alpha=.14f),Color.Transparent),center,113*scale),
            radius=113*scale)
        val profile=listOf(-82f to 29f,-76f to 29f,-73f to 24f,-50f to 24f,-41f to 32f,
            -21f to 54f,-4f to 59f,49f to 55f,72f to 43f,77f to 40f)
        fun radius(y:Float):Float {
            val k=profile.indexOfFirst { it.first>=y }.coerceAtLeast(1)
            val (y0,r0)=profile[k-1]
            val (y1,r1)=profile[k]
            return r0+(y-y0)/(y1-y0)*(r1-r0)
        }
        fun node(y:Float,j:Int):Offset {
            val a=j*PI.toFloat()/22
            return project(cos(a)*radius(y),y,sin(a)*radius(y))
        }
        for(side in 1 downTo 0) {
            for(i in 0..40) {
                val y=-82f+159*i/40f
                for(j in side*22 until side*22+22) {
                    val p=node(y,j)
                    val light=if(side==1) .13f else .50f+.32f*(1-j/22f)
                    val color=if(y<0) Color(0xFFB7F9FF) else Sea
                    if(y<0 || i%2==0) drawLine(color.copy(alpha=light*.8f),p,node(y,j+1),thin)
                    if(i<40 && (y<0 || j%2==0)) drawLine(color.copy(alpha=light*.7f),p,node(y+159/40f,j),thin)
                    if(side==0) drawCircle(color.copy(alpha=light),if(y<0) thin else thin*1.65f,p)
                }
            }
        }
        val plane=Path().apply {
            val corners=listOf(project(-113f,2f,0f),project(0f,2f,-108f),project(113f,2f,0f),project(0f,2f,108f))
            moveTo(corners[0].x,corners[0].y)
            corners.drop(1).forEach { lineTo(it.x,it.y) }
            close()
        }
        drawPath(plane,Sea.copy(alpha=.14f))
        drawPath(plane,Sea.copy(alpha=.8f),style=Stroke(thin*1.5f))
        for(sx in listOf(-1,1)) for(sy in listOf(-1,1)) {
            val p=Offset(mid+sx*(mid-18*scale),base+sy*82*scale)
            drawLine(Muted,p,p-Offset(sx*11*scale,0f),thin*1.5f)
            drawLine(Muted,p,p-Offset(0f,sy*11*scale),thin*1.5f)
        }
    }
}
