package app.igstickers.media

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Recibe los fotogramas del decodificador en una textura y los entrega como bitmap ya girados,
 * reducidos y en SDR. Todo ocurre en el hilo que crea la instancia.
 */
internal class GlFrames(
    /** Píxeles visibles del video, sin girar ni corregir su proporción. */
    private val sourceWidth: Int,
    private val sourceHeight: Int,
    private val outWidth: Int,
    private val outHeight: Int,
    private val rotation: Int,
) : AutoCloseable {
    enum class Transfer(val code: Int) { SDR(0), HLG(1), PQ(2) }

    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val context: android.opengl.EGLContext
    private val pbuffer: android.opengl.EGLSurface
    private val listenerThread = HandlerThread("fotogramas").apply { start() }
    private val arrived = Semaphore(0)
    private val texture: SurfaceTexture
    val surface: Surface
    private val program: Int
    private val matrix = FloatArray(16)
    private val pixels = ByteBuffer.allocateDirect(outWidth * outHeight * 4).order(ByteOrder.nativeOrder())
    private val bitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize" }
        val attributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val found = IntArray(1)
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, found, 0) && found[0] > 0) { "eglChooseConfig" }
        context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
        )
        pbuffer = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, outWidth, EGL14.EGL_HEIGHT, outHeight, EGL14.EGL_NONE), 0,
        )
        check(EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)) { "eglMakeCurrent" }

        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, ids[0])
        for ((name, value) in listOf(
            GLES30.GL_TEXTURE_MIN_FILTER to GLES30.GL_LINEAR, GLES30.GL_TEXTURE_MAG_FILTER to GLES30.GL_LINEAR,
            GLES30.GL_TEXTURE_WRAP_S to GLES30.GL_CLAMP_TO_EDGE, GLES30.GL_TEXTURE_WRAP_T to GLES30.GL_CLAMP_TO_EDGE,
        )) GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, name, value)
        texture = SurfaceTexture(ids[0])
        texture.setDefaultBufferSize(sourceWidth, sourceHeight)
        texture.setOnFrameAvailableListener({ arrived.release() }, Handler(listenerThread.looper))
        surface = Surface(texture)
        program = link(VERTEX, FRAGMENT)
    }

    /** Espera el fotograma que el decodificador acaba de soltar y lo dibuja. */
    fun awaitFrame(transfer: Transfer): Bitmap {
        if (!arrived.tryAcquire(3, TimeUnit.SECONDS)) throw IOException("El decodificador no entregó el fotograma")
        texture.updateTexImage()
        texture.getTransformMatrix(matrix)
        untrim(0, 12, sourceWidth)
        untrim(5, 13, sourceHeight)

        GLES30.glViewport(0, 0, outWidth, outHeight)
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(location("uTexture"), 1, false, matrix, 0)
        GLES30.glUniform1i(location("uRotation"), rotation / 90)
        GLES30.glUniform1i(location("uTransfer"), transfer.code)
        // Al reducir mucho, un solo toque bilineal produce dientes de sierra: se promedia el área cubierta.
        val ratio = minOf(sourceWidth, sourceHeight).toFloat() / minOf(outWidth, outHeight)
        GLES30.glUniform1i(location("uTaps"), ceil(ratio / 2f).toInt().coerceIn(1, 4))
        GLES30.glUniform1i(location("uCubic"), if (ratio < 1f) 1 else 0)
        GLES30.glUniform2f(location("uSource"), sourceWidth.toFloat(), sourceHeight.toFloat())
        GLES30.glUniform2f(location("uPixel"), 1f / outWidth, 1f / outHeight)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        pixels.clear()
        GLES30.glReadPixels(0, 0, outWidth, outHeight, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        val error = GLES30.glGetError()
        if (error != GLES30.GL_NO_ERROR) throw IOException("OpenGL $error")
        pixels.rewind()
        bitmap.copyPixelsFromBuffer(pixels)
        return bitmap
    }

    /**
     * Cuando el búfer es mayor que la imagen, SurfaceTexture recorta hasta un píxel por lado para no leer
     * basura del borde. Eso desplaza el muestreo fuera del centro de los píxeles y desenfoca todo el cuadro.
     * Se deduce el tamaño real del búfer, que siempre está alineado, y se restaura la escala exacta.
     */
    private fun untrim(scaleAt: Int, offsetAt: Int, visible: Int) {
        val scale = matrix[scaleAt]
        val size = abs(scale)
        if (size >= 1f || size < 0.05f) return
        val buffer = (0..2).map { (visible - it) / size }.minBy { abs(it - (it / 16f).roundToInt() * 16f) }.roundToInt()
        val exact = visible.toFloat() / buffer * if (scale < 0) -1 else 1
        matrix[offsetAt] += (scale - exact) / 2
        matrix[scaleAt] = exact
    }

    private fun location(name: String) = GLES30.glGetUniformLocation(program, name)

    private fun link(vertex: String, fragment: String): Int {
        val result = GLES30.glCreateProgram()
        for ((type, code) in listOf(GLES30.GL_VERTEX_SHADER to vertex, GLES30.GL_FRAGMENT_SHADER to fragment)) {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, code)
            GLES30.glCompileShader(shader)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { GLES30.glGetShaderInfoLog(shader) }
            GLES30.glAttachShader(result, shader)
            GLES30.glDeleteShader(shader)
        }
        GLES30.glLinkProgram(result)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(result, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { GLES30.glGetProgramInfoLog(result) }
        return result
    }

    override fun close() {
        surface.release()
        texture.release()
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, pbuffer)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
        listenerThread.quitSafely()
        bitmap.recycle()
    }

    private companion object {
        // glReadPixels lee de abajo arriba, así que la imagen se dibuja invertida para salir derecha.
        const val VERTEX = """#version 300 es
            out vec2 vPosition;
            void main() {
                vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
                vPosition = corner;
                gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
            }"""

        const val FRAGMENT = """#version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision highp float;
            uniform samplerExternalOES uFrame;
            uniform mat4 uTexture;
            uniform int uRotation;
            uniform int uTransfer;
            uniform int uTaps;
            uniform int uCubic;
            uniform vec2 uSource;
            uniform vec2 uPixel;
            in vec2 vPosition;
            out vec4 outColor;

            vec2 unrotate(vec2 p) {
                if (uRotation == 1) return vec2(p.y, 1.0 - p.x);
                if (uRotation == 2) return vec2(1.0 - p.x, 1.0 - p.y);
                if (uRotation == 3) return vec2(1.0 - p.y, p.x);
                return p;
            }

            vec3 fetch(vec2 s) {
                s = clamp(s, 0.5 / uSource, 1.0 - 0.5 / uSource);
                return texture(uFrame, (uTexture * vec4(s.x, 1.0 - s.y, 0.0, 1.0)).xy).rgb;
            }

            vec4 catmullRom(float t) {
                return 0.5 * vec4(
                    t * (-1.0 + t * (2.0 - t)), 2.0 + t * t * (-5.0 + 3.0 * t),
                    t * (1.0 + t * (4.0 - 3.0 * t)), t * t * (t - 1.0));
            }

            // Ampliar con interpolación bicúbica conserva el detalle fino que la bilineal difumina.
            vec3 cubic(vec2 s) {
                vec2 at = s * uSource - 0.5;
                vec2 base = floor(at);
                vec4 wx = catmullRom(at.x - base.x);
                vec4 wy = catmullRom(at.y - base.y);
                vec3 sum = vec3(0.0);
                for (int y = 0; y < 4; y++) {
                    vec3 row = vec3(0.0);
                    for (int x = 0; x < 4; x++) row += wx[x] * fetch((base + vec2(float(x), float(y)) - 0.5) / uSource);
                    sum += wy[y] * row;
                }
                return clamp(sum, 0.0, 1.0);
            }

            vec3 sampleFrame(vec2 p) {
                vec2 s = unrotate(p);
                return uCubic == 1 ? cubic(s) : fetch(s);
            }

            vec3 hlgToLinear(vec3 e) {
                vec3 low = e * e / 3.0;
                vec3 high = (exp((e - 0.55991073) / 0.17883277) + 0.28466892) / 12.0;
                vec3 scene = mix(low, high, step(vec3(0.5), e));
                float y = dot(scene, vec3(0.2627, 0.6780, 0.0593));
                return scene * pow(max(y, 1e-6), 0.2) * 1000.0 / 203.0;
            }

            vec3 pqToLinear(vec3 e) {
                vec3 p = pow(max(e, 0.0), vec3(1.0 / 78.84375));
                vec3 l = pow(max(p - 0.8359375, 0.0) / (18.8515625 - 18.6875 * p), vec3(1.0 / 0.1593017578125));
                return l * 10000.0 / 203.0;
            }

            vec3 toSdr(vec3 c) {
                vec3 linear = uTransfer == 1 ? hlgToLinear(c) : pqToLinear(c);
                float peak = max(max(linear.r, linear.g), max(linear.b, 1e-6));
                float mapped = peak <= 0.7 ? peak : 0.7 + 0.3 * (1.0 - exp(-(peak - 0.7) / 0.6));
                linear *= mapped / peak;
                vec3 rgb = mat3(1.6605, -0.1246, -0.0182, -0.5876, 1.1329, -0.1006, -0.0728, -0.0083, 1.1187) * linear;
                rgb = clamp(rgb, 0.0, 1.0);
                return mix(rgb * 12.92, 1.055 * pow(rgb, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), rgb));
            }

            void main() {
                vec3 sum = vec3(0.0);
                for (int y = 0; y < uTaps; y++) {
                    for (int x = 0; x < uTaps; x++) {
                        vec2 offset = (vec2(float(x), float(y)) + 0.5) / float(uTaps) - 0.5;
                        sum += sampleFrame(vPosition + offset * uPixel);
                    }
                }
                vec3 color = sum / float(uTaps * uTaps);
                outColor = vec4(uTransfer == 0 ? color : toSdr(color), 1.0);
            }"""
    }
}
