package org.wayland.xdgbridge

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class CompositorActivity : AppCompatActivity(), SurfaceHolder.Callback {

    companion object {
        init {
            System.loadLibrary("wayland_bridge")
        }

        private const val ACTION_RIGHT_CLICK = 99
    }

    private external fun nativeStartCompositor(surface: Surface, runtimeDir: String, width: Int, height: Int)
    private external fun nativeResizeCompositor(width: Int, height: Int)
    private external fun nativeStopCompositor()
    private external fun nativeSendPointer(action: Int, x: Float, y: Float)
    private external fun nativeSendKey(keyCode: Int, down: Boolean)
    private external fun nativeGetConnectedClients(): Int

    @Volatile
    private var compositorStarted = false
    private var compositorThread: Thread? = null
    private lateinit var surfaceView: SurfaceView
    private lateinit var titleText: TextView
    private var appName: String = "WineDroid"
    private var lastPointerX = 240f
    private var lastPointerY = 240f

    private val uiHandler = Handler(Looper.getMainLooper())
    private val statusPollRunnable = object : Runnable {
        override fun run() {
            if (compositorStarted && ::titleText.isInitialized) {
                val clients = runCatching { nativeGetConnectedClients() }.getOrDefault(0)
                titleText.text = "  $appName · wayland-0 ($clients)"
                uiHandler.postDelayed(this, 1000L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        appName = intent.getStringExtra("APP_NAME") ?: "WineDroid"
        val container = FrameLayout(this)

        surfaceView = SurfaceView(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            holder.addCallback(this@CompositorActivity)
            setOnTouchListener { v, event ->
                lastPointerX = event.x
                lastPointerY = event.y
                nativeSendPointer(event.actionMasked, event.x, event.y)
                if (event.actionMasked == android.view.MotionEvent.ACTION_UP) {
                    v.performClick()
                }
                true
            }
        }
        container.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#E60F172A"))
            setPadding(20, 18, 20, 18)
        }

        val btnBack = Button(this).apply {
            text = "Voltar"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#334155"))
                cornerRadius = 16f
            }
            setOnClickListener { finish() }
        }

        titleText = TextView(this).apply {
            text = "  $appName · wayland-0 (0)"
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnEsc = Button(this).apply {
            text = "Esc"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = 16f
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = 8 }
            setOnClickListener {
                nativeSendKey(KeyEvent.KEYCODE_ESCAPE, true)
                surfaceView.postDelayed({ nativeSendKey(KeyEvent.KEYCODE_ESCAPE, false) }, 60L)
            }
        }

        val btnRightClick = Button(this).apply {
            text = "Botão Dir."
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = 16f
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = 8 }
            setOnClickListener {
                nativeSendPointer(ACTION_RIGHT_CLICK, lastPointerX, lastPointerY)
                Toast.makeText(this@CompositorActivity, "BTN_RIGHT enviado ao wl_seat", Toast.LENGTH_SHORT).show()
            }
        }

        val btnKeyboard = Button(this).apply {
            text = "Teclado"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2563EB"))
                cornerRadius = 16f
            }
            setOnClickListener { showSoftKeyboard() }
        }

        bar.addView(btnBack)
        bar.addView(titleText)
        bar.addView(btnEsc)
        bar.addView(btnRightClick)
        bar.addView(btnKeyboard)

        container.addView(
            bar,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )

        setContentView(container)
    }

    private fun showSoftKeyboard() {
        surfaceView.requestFocus()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.show(WindowInsets.Type.ime())
        } else {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(surfaceView, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        nativeSendKey(keyCode, true)
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        nativeSendKey(keyCode, false)
        return super.onKeyUp(keyCode, event)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (!compositorStarted) {
            compositorStarted = true
            val runtimeDir = filesDir.resolve("wayland-runtime").apply { mkdirs() }.absolutePath
            val frame = holder.surfaceFrame
            val t = Thread({
                nativeStartCompositor(holder.surface, runtimeDir, frame.width(), frame.height())
            }, "WineDroidCompositorThread")
            compositorThread = t
            t.start()
            uiHandler.removeCallbacks(statusPollRunnable)
            uiHandler.postDelayed(statusPollRunnable, 500L)
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (compositorStarted) {
            nativeResizeCompositor(width, height)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        uiHandler.removeCallbacks(statusPollRunnable)
        compositorStarted = false
        nativeStopCompositor()
        runCatching { compositorThread?.join(500L) }
        compositorThread = null
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(statusPollRunnable)
        super.onDestroy()
    }
}
