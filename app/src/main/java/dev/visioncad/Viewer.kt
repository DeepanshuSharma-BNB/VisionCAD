package dev.visioncad

import android.content.Context
import android.opengl.GLES20.*
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

internal enum class Mode(val label:String) {
    Texture("Texture"), Cloud("Points"), Wire("Wire"), Depth("Depth")
}

internal class Viewer(context: Context,scan: Surface) : GLSurfaceView(context) {
    private val scene=Scene(scan)
    private var x=0f
    private var y=0f
    private var moved=false
    private val pinch=ScaleGestureDetector(context, object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
        override fun onScale(detector:ScaleGestureDetector):Boolean {
            scene.zoom=(scene.zoom*detector.scaleFactor).coerceIn(.35f,6f)
            requestRender()
            return true
        }
    })
    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8,8,8,8,16,0)
        setRenderer(scene)
        renderMode=RENDERMODE_WHEN_DIRTY
        contentDescription="3D preview. Drag to rotate and pinch to zoom."
    }

    fun configure(mode:Mode,reset:Int) {
        if(scene.reset!=reset) {
            scene.turn=0f
            scene.tilt=0f
            scene.zoom=1f
            scene.reset=reset
        }
        scene.mode=mode
        requestRender()
    }

    override fun performClick():Boolean { super.performClick(); return true }
    override fun onTouchEvent(event:MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                moved=false
                x=event.x
                y=event.y
            }
            MotionEvent.ACTION_MOVE -> {
                moved=true
                if(event.pointerCount==1 && !pinch.isInProgress) {
                    scene.turn+=(event.x-x)*155f/width
                    scene.tilt=(scene.tilt+(event.y-y)*155f/height).coerceIn(-89f,89f)
                    requestRender()
                }
                x=event.x
                y=event.y
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val index=if(event.actionIndex==0) 1 else 0
                x=event.getX(index)
                y=event.getY(index)
            }
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> {
                parent.requestDisallowInterceptTouchEvent(false)
                if(!moved && event.actionMasked==MotionEvent.ACTION_UP) performClick()
            }
        }
        return true
    }
}

private class Scene(val scan: Surface): GLSurfaceView.Renderer {
    @Volatile var mode=Mode.Texture
    @Volatile var zoom=1f
    @Volatile var turn=-14f
    @Volatile var tilt=8f
    var reset=0
    private val matrix=FloatArray(16)
    private val transform=FloatArray(16)
    private val projection=FloatArray(16)
    private val textures=IntArray(2)
    private var program=0
    private var width=1
    private var height=1
    private val vertices=ByteBuffer.allocateDirect(scan.vertices.size*4).order(ByteOrder.nativeOrder())
        .asFloatBuffer().apply { put(scan.vertices); position(0) }
    private fun indices(n:Int): ShortBuffer = ByteBuffer.allocateDirect(n*2).order(ByteOrder.nativeOrder()).asShortBuffer()
    private val faces=indices(scan.faces.size).apply { put(scan.faces); position(0) }
    private val wire=indices(scan.faces.size*2).apply {
        val f=scan.faces
        for(i in f.indices step 3) {
            put(f[i]); put(f[i+1]); put(f[i+1]); put(f[i+2]); put(f[i+2]); put(f[i])
        }
        position(0)
    }

    private fun shader(type:Int,src:String): Int {
        val id=glCreateShader(type)
        glShaderSource(id,src)
        glCompileShader(id)
        val ready=IntArray(1)
        glGetShaderiv(id,GL_COMPILE_STATUS,ready,0)
        check(ready[0]==GL_TRUE) { glGetShaderInfoLog(id) }
        return id
    }

    override fun onSurfaceCreated(gl:GL10?,config:EGLConfig?) {
        val vert=shader(GL_VERTEX_SHADER,"""
            uniform mat4 mvp;
            uniform float size;
            attribute vec3 position;
            attribute vec2 uv;
            varying mediump vec2 coord;
            void main() {
                coord=uv;
                gl_Position=mvp*vec4(position,1.0);
                gl_PointSize=size;
            }
        """)
        val frag=shader(GL_FRAGMENT_SHADER,"""
            precision mediump float;
            varying mediump vec2 coord;
            uniform sampler2D image;
            uniform float grid;
            void main() {
                vec3 rgb=texture2D(image,coord).rgb;
                gl_FragColor=vec4(mix(rgb,vec3(0.20,0.88,0.83),grid),1.0);
            }
        """)
        program=glCreateProgram()
        glAttachShader(program,vert)
        glAttachShader(program,frag)
        glLinkProgram(program)
        glDeleteShader(vert)
        glDeleteShader(frag)
        glGenTextures(2,textures,0)
        for(i in textures.indices) {
            glBindTexture(GL_TEXTURE_2D,textures[i])
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GL_TEXTURE_2D,0,if(i==0) scan.reference else scan.depthImage,0)
        }
        glEnable(GL_DEPTH_TEST)
        glDepthFunc(GL_LEQUAL)
        glClearColor(.032f,.070f,.116f,1f)
    }
    override fun onSurfaceChanged(gl:GL10?,w:Int,h:Int) {
        width=w
        height=h
        glViewport(0,0,w,h)
    }
    override fun onDrawFrame(gl:GL10?) {
        val show=mode
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        glUseProgram(program)
        val side=.03f/zoom
        val ratio=width.toFloat()/height
        Matrix.frustumM(projection,0,-side*ratio,side*ratio,-side,side,.05f,12f)
        Matrix.setIdentityM(transform,0)
        Matrix.translateM(transform,0,0f,0f,-1f)
        Matrix.rotateM(transform,0,tilt,1f,0f,0f)
        Matrix.rotateM(transform,0,turn,0f,1f,0f)
        Matrix.multiplyMM(matrix,0,projection,0,transform,0)
        glUniformMatrix4fv(glGetUniformLocation(program,"mvp"),1,false,matrix,0)
        glUniform1f(glGetUniformLocation(program,"size"),(width*zoom/290f).coerceIn(1.3f,9f))
        glUniform1f(glGetUniformLocation(program,"grid"),if(show==Mode.Wire) .86f else 0f)
        glBindTexture(GL_TEXTURE_2D,textures[if(show==Mode.Depth) 1 else 0])
        val pos=glGetAttribLocation(program,"position")
        val uv=glGetAttribLocation(program,"uv")
        glEnableVertexAttribArray(pos)
        glEnableVertexAttribArray(uv)
        vertices.position(0)
        glVertexAttribPointer(pos,3,GL_FLOAT,false,STRIDE*4,vertices)
        vertices.position(3)
        glVertexAttribPointer(uv,2,GL_FLOAT,false,STRIDE*4,vertices)
        when(show) {
            Mode.Cloud -> glDrawArrays(GL_POINTS,0,COUNT)
            Mode.Wire -> {
                glEnable(GL_POLYGON_OFFSET_FILL)
                glPolygonOffset(1f,2f)
                glColorMask(false,false,false,false)
                glDrawElements(GL_TRIANGLES,faces.capacity(),GL_UNSIGNED_SHORT,faces)
                glColorMask(true,true,true,true)
                glDisable(GL_POLYGON_OFFSET_FILL)
                glDrawElements(GL_LINES,wire.capacity(),GL_UNSIGNED_SHORT,wire)
            }
            else -> glDrawElements(GL_TRIANGLES,faces.capacity(),GL_UNSIGNED_SHORT,faces)
        }
    }
}
