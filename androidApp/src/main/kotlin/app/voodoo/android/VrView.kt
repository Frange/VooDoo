package app.voodoo.android

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.media3.exoplayer.ExoPlayer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class VrMode(val label: String, val full360: Boolean, val layout: Int) {
    OFF("Normal", false, 0),
    V180_SBS("VR 180° · izquierda/derecha", false, 1),
    V180_TB("VR 180° · arriba/abajo", false, 2),
    V360_MONO("VR 360°", true, 0),
    V360_TB("VR 360° · arriba/abajo", true, 2),
}

/**
 * Reproductor VR: proyecta el vídeo en una semiesfera (180°) o esfera (360°) y orienta la cámara con el
 * giroscopio. Con [glasses] dibuja pantalla partida (un ojo por mitad) para gafas tipo cardboard; sin él,
 * una sola vista a pantalla completa que se mueve al mover el móvil.
 * No aplica corrección de distorsión de lentes.
 */
class VrView(context: Context, private val player: ExoPlayer) : GLSurfaceView(context), GLSurfaceView.Renderer, SensorEventListener {
    @Volatile var mode: VrMode = VrMode.V180_SBS
    @Volatile var glasses: Boolean = true
    @Volatile var dragYaw = 0f
    @Volatile var dragPitch = 0f
    @Volatile private var recenterPending = true

    private val main = Handler(Looper.getMainLooper())
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val rotLock = Any()
    private val rot = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private var hasRot = false
    private var yaw0 = 0f

    private var program = 0
    private var texId = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    @Volatile private var frameAvailable = false
    private val texMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private var width = 1
    private var height = 1

    private class Mesh(val pos: FloatBuffer, val uv: FloatBuffer, val idx: ShortBuffer, val count: Int)
    private lateinit var mesh180: Mesh
    private lateinit var mesh360: Mesh

    init {
        setEGLContextClientVersion(2)
        setRenderer(this)
        renderMode = RENDERMODE_CONTINUOUSLY
        keepScreenOn = true
    }

    fun recenter() { dragYaw = 0f; dragPitch = 0f; recenterPending = true }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sensor?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    override fun onDetachedFromWindow() {
        sensors.unregisterListener(this)
        val s = surface
        main.post { if (s != null) player.clearVideoSurface(s) }
        super.onDetachedFromWindow()
    }

    // ---------- sensor ----------
    private val tmpR = FloatArray(16)
    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(tmpR, e.values)
        val (ax, ay) = when (display?.rotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        synchronized(rotLock) {
            SensorManager.remapCoordinateSystem(tmpR, ax, ay, rot)
            hasRot = true
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ---------- GL ----------
    private fun buildMesh(lonSpan: Double): Mesh {
        val cols = 48; val rows = 24; val r = 50.0
        val pos = FloatArray((cols + 1) * (rows + 1) * 3)
        val uv = FloatArray((cols + 1) * (rows + 1) * 2)
        var p = 0; var t = 0
        for (j in 0..rows) {
            val v = j.toDouble() / rows
            val lat = (v - 0.5) * PI
            for (i in 0..cols) {
                val u = i.toDouble() / cols
                val lon = (u - 0.5) * lonSpan
                pos[p++] = (r * cos(lat) * sin(lon)).toFloat()
                pos[p++] = (r * sin(lat)).toFloat()
                pos[p++] = (-r * cos(lat) * cos(lon)).toFloat()
                uv[t++] = u.toFloat(); uv[t++] = v.toFloat()
            }
        }
        val idx = ShortArray(cols * rows * 6)
        var k = 0
        for (j in 0 until rows) for (i in 0 until cols) {
            val a = (j * (cols + 1) + i).toShort(); val b = (a + 1).toShort()
            val c = (a + cols + 1).toShort(); val d = (c + 1).toShort()
            idx[k++] = a; idx[k++] = c; idx[k++] = b; idx[k++] = b; idx[k++] = c; idx[k++] = d
        }
        fun fb(a: FloatArray) = ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }
        val sb = ByteBuffer.allocateDirect(idx.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply { put(idx); position(0) }
        return Mesh(fb(pos), fb(uv), sb, idx.size)
    }

    private fun shader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
        return s
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        mesh180 = buildMesh(PI)
        mesh360 = buildMesh(2 * PI)
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VS))
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FS))
        GLES20.glLinkProgram(program)

        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        texId = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val old = surface
        val st = SurfaceTexture(texId)
        st.setOnFrameAvailableListener { frameAvailable = true }
        val s = Surface(st)
        surfaceTexture = st
        surface = s
        main.post {
            player.setVideoSurface(s)
            old?.release()
        }
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { width = w; height = h }

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val mvp = FloatArray(16)
    private val a = FloatArray(16)
    private val b = FloatArray(16)
    private val sensorM = FloatArray(16)

    override fun onDrawFrame(gl: GL10?) {
        if (frameAvailable) {
            frameAvailable = false
            runCatching { surfaceTexture?.updateTexImage(); surfaceTexture?.getTransformMatrix(texMatrix) }
        }
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val m = mode
        if (m == VrMode.OFF) return

        // Cámara: giroscopio (si hay) + arrastre con el dedo.
        val gyro: Boolean
        synchronized(rotLock) { gyro = hasRot; if (gyro) System.arraycopy(rot, 0, sensorM, 0, 16) }
        if (gyro) {
            if (recenterPending) {
                recenterPending = false
                // Hacia dónde mira ahora la pantalla (en el mundo): ese rumbo pasa a ser el centro del vídeo.
                yaw0 = Math.toDegrees(atan2(-sensorM[2].toDouble(), -sensorM[6].toDouble())).toFloat()
            }
            Matrix.setRotateM(a, 0, -(yaw0 + dragYaw), 0f, 0f, 1f)   // rumbo
            Matrix.multiplyMM(b, 0, sensorM, 0, a, 0)
            Matrix.setRotateM(a, 0, 90f, 1f, 0f, 0f)                  // escena (Y arriba) → mundo (Z arriba)
            Matrix.multiplyMM(view, 0, b, 0, a, 0)
            Matrix.rotateM(view, 0, dragPitch, 1f, 0f, 0f)
        } else {
            Matrix.setRotateM(view, 0, -dragPitch, 1f, 0f, 0f)
            Matrix.rotateM(view, 0, dragYaw, 0f, 1f, 0f)
        }

        val mesh = if (m.full360) mesh360 else mesh180
        GLES20.glUseProgram(program)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uS"), 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uTex"), 1, false, texMatrix, 0)
        val aPos = GLES20.glGetAttribLocation(program, "aPos")
        val aUv = GLES20.glGetAttribLocation(program, "aUv")
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, mesh.pos)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 0, mesh.uv)

        fun eye(right: Boolean, x: Int, w: Int, fov: Float) {
            GLES20.glViewport(x, 0, w, height)
            Matrix.perspectiveM(proj, 0, fov, w.toFloat() / height, 0.1f, 100f)
            Matrix.multiplyMM(mvp, 0, proj, 0, view, 0)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uMvp"), 1, false, mvp, 0)
            // Recorte del fotograma para este ojo: escala.xy, desplazamiento.xy (v = 0 abajo).
            val r = when (m.layout) {
                1 -> if (right) floatArrayOf(.5f, 1f, .5f, 0f) else floatArrayOf(.5f, 1f, 0f, 0f)     // izq | der
                2 -> if (right) floatArrayOf(1f, .5f, 0f, 0f) else floatArrayOf(1f, .5f, 0f, .5f)     // arriba = ojo izq
                else -> floatArrayOf(1f, 1f, 0f, 0f)
            }
            GLES20.glUniform4fv(GLES20.glGetUniformLocation(program, "uRect"), 1, r, 0)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, mesh.count, GLES20.GL_UNSIGNED_SHORT, mesh.idx)
        }
        if (glasses) {
            eye(false, 0, width / 2, 95f)
            eye(true, width / 2, width / 2, 95f)
        } else {
            eye(false, 0, width, 75f)
        }
    }

    companion object {
        private const val VS = """
attribute vec4 aPos; attribute vec2 aUv;
uniform mat4 uMvp; uniform mat4 uTex; uniform vec4 uRect;
varying vec2 vUv;
void main() {
  gl_Position = uMvp * aPos;
  vUv = (uTex * vec4(aUv * uRect.xy + uRect.zw, 0.0, 1.0)).xy;
}"""
        private const val FS = """
#extension GL_OES_EGL_image_external : require
precision mediump float;
uniform samplerExternalOES uS; varying vec2 vUv;
void main() { gl_FragColor = texture2D(uS, vUv); }"""
    }
}
