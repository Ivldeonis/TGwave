package ua.tgwave.app

import android.content.Context
import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.SystemClock
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max

/**
 * Fullscreen shader audio effects (v0.7), inspired by the idea of
 * Shadertoy audio visuals but written from scratch for TGWave — no
 * Shadertoy code is used (their licences do not fit an app).
 *
 * OpenGL ES 2.0 because the owner's phone is Android 12 (AGSL needs
 * Android 13+). Audio comes from [AudioLevel], tapped from our own
 * ExoPlayer PCM pipeline: no microphone, no RECORD_AUDIO permission.
 * Rendering is capped near 30 fps and at a bounded resolution so a
 * Helio G95 / Mali-G76 stays cool; the view only exists on the
 * fullscreen effects screen and pauses with the activity. Any GL
 * failure calls [onFailure] once and the UI falls back to the Canvas
 * visualizer instead of crashing.
 */
class ShaderFxView(ctx: Context) : GLSurfaceView(ctx) {

    /** tunnel | plasma | ring | particles */
    @Volatile var preset: String = "tunnel"
        set(value) {
            field = if (value in PRESETS) value else "tunnel"
            queueEvent { renderer.presetIndex = PRESETS.indexOf(field) }
        }

    /** False = static frame (reduced/off/battery saver): draw once, no loop. */
    @Volatile var animating: Boolean = true
        set(value) {
            field = value
            renderMode = if (value) RENDERMODE_CONTINUOUSLY else RENDERMODE_WHEN_DIRTY
            if (!value) requestRender()
        }

    var onFailure: (() -> Unit)? = null
    private var failureReported = false

    private val renderer = FxRenderer { msg ->
        Logg.log("ShaderFx failed preset=$preset stage=$msg, Canvas fallback")
        if (!failureReported) {
            failureReported = true
            post { onFailure?.invoke() }
        }
    }

    init {
        setEGLContextClientVersion(2)
        // Standard RGBA8888, no depth/stencil. The old RGB565 config is
        // legal but some Mali drivers handle it poorly with preserved
        // contexts; the plain config is the safest common denominator.
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        // Do not preserve the context across pause/detach: a fresh
        // context + recompiled program is predictable, a preserved one
        // re-attached to a new surface is where Mali drivers crash.
        preserveEGLContextOnPause = false
        // Render at bounded resolution, compositor upscales: fragment
        // shaders are fill-rate bound on Mali-G76.
        runCatching {
            val dm = ctx.resources.displayMetrics
            val scale = minOf(1f, 1280f / max(dm.widthPixels, dm.heightPixels).toFloat())
            if (scale < 1f) {
                holder.setFixedSize(
                    (dm.widthPixels * scale).toInt().coerceAtLeast(1),
                    (dm.heightPixels * scale).toInt().coerceAtLeast(1)
                )
            }
        }
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    override fun onPause() {
        // Stop the GL thread work while backgrounded; context is preserved.
        super.onPause()
    }

    companion object {
        val PRESETS = listOf("tunnel", "plasma", "ring", "particles")
    }
}

private class FxRenderer(private val fail: (String) -> Unit) : GLSurfaceView.Renderer {

    @Volatile var presetIndex: Int = 0

    private var program = 0
    private var posLoc = -1
    private var timeLoc = -1
    private var resLoc = -1
    private var levelLoc = -1
    private var bassLoc = -1
    private var midLoc = -1
    private var highLoc = -1
    private var presetLoc = -1
    private var colALoc = -1
    private var colBLoc = -1
    private var colCLoc = -1
    private var width = 1
    private var height = 1
    private var startedAt = SystemClock.uptimeMillis()
    private var lastFrameAt = 0L
    private var smoothLevel = 0f
    private var smoothBass = 0f
    private var smoothMid = 0f
    private var smoothHigh = 0f

    private val quad = java.nio.ByteBuffer
        .allocateDirect(8 * 4)
        .order(java.nio.ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
      try {
        startedAt = SystemClock.uptimeMillis()
        program = buildProgram(VERT, FRAG)
        if (program == 0) return
        posLoc = GLES20.glGetAttribLocation(program, "aPos")
        timeLoc = GLES20.glGetUniformLocation(program, "uTime")
        resLoc = GLES20.glGetUniformLocation(program, "uRes")
        levelLoc = GLES20.glGetUniformLocation(program, "uLevel")
        bassLoc = GLES20.glGetUniformLocation(program, "uBass")
        midLoc = GLES20.glGetUniformLocation(program, "uMid")
        highLoc = GLES20.glGetUniformLocation(program, "uHigh")
        presetLoc = GLES20.glGetUniformLocation(program, "uPreset")
        colALoc = GLES20.glGetUniformLocation(program, "uColA")
        colBLoc = GLES20.glGetUniformLocation(program, "uColB")
        colCLoc = GLES20.glGetUniformLocation(program, "uColC")
        val err = GLES20.glGetError()
        if (err != GLES20.GL_NO_ERROR) fail("surfaceCreated gl error $err")
        else Logg.log("ShaderFx started preset=" +
            ShaderFxView.PRESETS.getOrElse(presetIndex) { "tunnel" })
      } catch (t: Throwable) {
        fail("surfaceCreated ${t.javaClass.simpleName}: ${t.message}")
      }
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        // Surface is already size-bounded via holder.setFixedSize, so the
        // viewport is the full surface. The old code shrank only the
        // viewport, leaving the rest of the surface undrawn.
        width = max(1, w)
        height = max(1, h)
        runCatching { GLES20.glViewport(0, 0, width, height) }
            .onFailure { fail("surfaceChanged ${it.javaClass.simpleName}: ${it.message}") }
    }

    override fun onDrawFrame(gl: GL10?) {
      try { drawFrame() } catch (t: Throwable) {
        fail("drawFrame ${t.javaClass.simpleName}: ${t.message}")
        runCatching {
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        }
      }
    }

    private fun drawFrame() {
        // ~30 fps cap: sleep the GL thread a little between frames.
        val now = SystemClock.uptimeMillis()
        val since = now - lastFrameAt
        if (lastFrameAt != 0L && since < 33) {
            try {
                Thread.sleep(33 - since)
            } catch (_: InterruptedException) {
            }
        }
        lastFrameAt = SystemClock.uptimeMillis()
        if (program == 0) {
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            return
        }
        // v0.7.4: read ONLY the volatile snapshot. Touching the player
        // from the GL thread crashed with "Player is accessed on the
        // wrong thread" (user log, preset=particles stage=drawFrame).
        val snap = AudioLevel.snapshot
        val fresh = System.currentTimeMillis() - snap.updatedAtMs < 700
        val playing = snap.playing && fresh
        fun smooth(old: Float, target: Float): Float =
            old + (target - old) * if (target > old) 0.5f else 0.18f
        smoothLevel = smooth(smoothLevel, if (playing) (snap.rms * 2.6f).coerceIn(0f, 1f) else 0f)
        smoothBass = smooth(smoothBass, if (playing) snap.bass else 0f)
        smoothMid = smooth(smoothMid, if (playing) snap.mid else 0f)
        smoothHigh = smooth(smoothHigh, if (playing) snap.high else 0f)

        GLES20.glUseProgram(program)
        if (timeLoc >= 0) GLES20.glUniform1f(timeLoc, (SystemClock.uptimeMillis() - startedAt) / 1000f)
        if (resLoc >= 0) GLES20.glUniform2f(resLoc, width.toFloat(), height.toFloat())
        if (levelLoc >= 0) GLES20.glUniform1f(levelLoc, smoothLevel)
        if (bassLoc >= 0) GLES20.glUniform1f(bassLoc, smoothBass)
        if (midLoc >= 0) GLES20.glUniform1f(midLoc, smoothMid)
        if (highLoc >= 0) GLES20.glUniform1f(highLoc, smoothHigh)
        if (presetLoc >= 0) GLES20.glUniform1i(presetLoc, presetIndex)
        // Theme colours, read per frame so a theme switch re-tints live.
        setColor(colALoc, Th.bg)
        setColor(colBLoc, Th.accent)
        setColor(colCLoc, Th.waveform)
        if (posLoc < 0) { fail("draw missing aPos attribute"); return }
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posLoc)
        val err = GLES20.glGetError()
        if (err != GLES20.GL_NO_ERROR) fail("draw gl error $err")
    }

    private fun setColor(loc: Int, color: Int) {
        if (loc < 0) return
        GLES20.glUniform3f(
            loc,
            Color.red(color) / 255f,
            Color.green(color) / 255f,
            Color.blue(color) / 255f
        )
    }

    private fun buildProgram(vert: String, frag: String): Int {
        fun shader(type: Int, src: String): Int {
            val id = GLES20.glCreateShader(type)
            GLES20.glShaderSource(id, src)
            GLES20.glCompileShader(id)
            val status = IntArray(1)
            GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES20.glGetShaderInfoLog(id)
                GLES20.glDeleteShader(id)
                fail("shader compile: $log")
                return 0
            }
            return id
        }
        val vs = shader(GLES20.GL_VERTEX_SHADER, vert)
        if (vs == 0) return 0
        val fs = shader(GLES20.GL_FRAGMENT_SHADER, frag)
        if (fs == 0) return 0
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, vs)
        GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)
        val status = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            fail("program link: " + GLES20.glGetProgramInfoLog(p))
            GLES20.glDeleteProgram(p)
            return 0
        }
        return p
    }

    companion object {
        private const val VERT = """
            attribute vec2 aPos;
            varying vec2 vUv;
            void main() {
                vUv = aPos * 0.5 + 0.5;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """

        // Original TGWave fragment shader. Four presets share helpers:
        // 0 neon tunnel, 1 plasma aurora, 2 wave ring, 3 bass particles.
        private const val FRAG = """
            precision mediump float;
            varying vec2 vUv;
            uniform float uTime;
            uniform vec2 uRes;
            uniform float uLevel;
            uniform float uBass;
            uniform float uMid;
            uniform float uHigh;
            uniform int uPreset;
            uniform vec3 uColA;
            uniform vec3 uColB;
            uniform vec3 uColC;

            float hash(vec2 p) {
                return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
            }
            float noise(vec2 p) {
                vec2 i = floor(p);
                vec2 f = fract(p);
                f = f * f * (3.0 - 2.0 * f);
                return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x),
                           mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
            }
            vec3 palette(float t) {
                return mix(uColA, mix(uColB, uColC, clamp(t, 0.0, 1.0)), clamp(t * 1.4, 0.0, 1.0));
            }

            vec3 tunnel(vec2 uv) {
                vec2 p = uv - 0.5;
                p.x *= uRes.x / uRes.y;
                float r = length(p) + 0.0001;
                float a = atan(p.y, p.x);
                float speed = 0.55 + uBass * 2.2;
                float z = 0.28 / r + uTime * speed;
                float rings = smoothstep(0.45, 0.95, sin(z * 6.2831) * 0.5 + 0.5);
                float spokes = smoothstep(0.75, 1.0, sin(a * 12.0 + sin(z * 2.0)) * 0.5 + 0.5);
                float glow = rings * (0.35 + uLevel * 0.9) + spokes * uHigh * 0.8;
                vec3 col = palette(glow + r * 0.35);
                col += uColC * pow(clamp(1.0 - r * 1.6, 0.0, 1.0), 3.0) * (0.25 + uBass * 0.9);
                return col * (0.55 + uLevel * 0.75);
            }

            vec3 plasma(vec2 uv) {
                vec2 p = uv * vec2(uRes.x / uRes.y, 1.0) * 2.2;
                float t = uTime * (0.30 + uMid * 0.55);
                float n = noise(p + vec2(t, -t * 0.7));
                n += 0.6 * noise(p * 2.1 - vec2(t * 1.4, t));
                n += 0.35 * noise(p * 4.3 + vec2(-t * 2.0, t * 1.2));
                n /= 1.95;
                float band = smoothstep(0.18, 0.85, n + uBass * 0.55);
                vec3 col = palette(band);
                float sparkle = step(0.997, hash(floor(uv * uRes / 3.0))) * uHigh;
                col += uColC * sparkle * 0.8;
                return col * (0.78 + uLevel * 0.75 + uBass * 0.25);
            }

            vec3 ring(vec2 uv) {
                vec2 p = uv - 0.5;
                p.x *= uRes.x / uRes.y;
                float r = length(p);
                float a = atan(p.y, p.x);
                float wave = sin(a * 9.0 + uTime * 1.7) * 0.03
                    + sin(a * 23.0 - uTime * 2.6) * 0.015 * (0.4 + uHigh);
                float radius = 0.30 + uBass * 0.10 + wave * (0.5 + uLevel);
                float d = abs(r - radius);
                float glow = exp(-d * (26.0 - uLevel * 10.0));
                float inner = exp(-r * (5.0 - uBass * 2.0)) * (0.15 + uLevel * 0.5);
                vec3 col = uColA * 0.7;
                col += mix(uColB, uColC, 0.5 + 0.5 * sin(a * 3.0 + uTime)) * glow * (0.7 + uLevel);
                col += uColC * inner;
                float spokes = pow(abs(sin(a * 36.0)), 24.0) * (1.0 - smoothstep(0.32, 0.55, r))
                    * smoothstep(0.10, 0.30, r) * uMid;
                col += uColB * spokes * 0.7;
                return col;
            }

            vec3 particles(vec2 uv) {
                vec3 col = uColA * (0.65 + 0.35 * uv.y);
                vec2 asp = vec2(uRes.x / uRes.y, 1.0);
                for (int layer = 0; layer < 3; layer++) {
                    float fl = float(layer);
                    vec2 grid = uv * asp * (7.0 + fl * 5.0);
                    grid.y += uTime * (0.10 + fl * 0.07 + uBass * 0.25);
                    vec2 cell = floor(grid);
                    vec2 f = fract(grid) - 0.5;
                    float h = hash(cell + fl * 17.0);
                    vec2 off = vec2(hash(cell + 3.1) - 0.5, hash(cell + 7.7) - 0.5) * 0.55;
                    float d = length(f - off);
                    float size = 0.05 + h * 0.10 + uBass * 0.06;
                    float star = (1.0 - smoothstep(0.0, size, d)) * step(0.45, h);
                    float twinkle = 0.55 + 0.45 * sin(uTime * (2.0 + h * 4.0) + h * 40.0);
                    vec3 tint = mix(uColB, uColC, h);
                    col += tint * star * twinkle * (0.35 + uLevel * 0.9) / (1.0 + fl * 0.6);
                }
                float horizon = exp(-abs(uv.y - 0.22 - uBass * 0.05) * 9.0);
                col += uColB * horizon * (0.10 + uLevel * 0.35);
                return col;
            }

            void main() {
                vec3 col;
                if (uPreset == 1) col = plasma(vUv);
                else if (uPreset == 2) col = ring(vUv);
                else if (uPreset == 3) col = particles(vUv);
                else col = tunnel(vUv);
                // Gentle vignette keeps titles/controls readable.
                float vig = (1.0 - smoothstep(0.45, 1.25, length(vUv - 0.5) * 1.6));
                col *= 0.55 + 0.45 * vig;
                gl_FragColor = vec4(col, 1.0);
            }
        """
    }
}
