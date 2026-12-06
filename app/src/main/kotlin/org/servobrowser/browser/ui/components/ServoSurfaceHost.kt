package org.servobrowser.browser.ui.components

import android.content.Context
import android.os.Build
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.servobrowser.api.RefreshRateMode

class ServoGpuSurfaceView(
    context: Context,
    private val onSurfaceReady: (Surface, Int, Int, Float) -> Unit,
    private val onSurfaceChangedSize: (Int, Int, Float) -> Unit,
    private val onSurfaceLost: () -> Unit,
    private val onTouchAction: (Int, Int, Float, Float) -> Unit,
    private val onPinchZoom: (Float, Float, Float) -> Unit,
    private val onPullProgress: (Float) -> Unit,
    private val onPullRefreshTrigger: () -> Unit,
    private val onImeCommit: (String) -> Unit,
    private val onImeCompose: (String) -> Unit,
    private val onImeKey: (Int, Int, Boolean) -> Unit,
) : SurfaceView(context), SurfaceHolder.Callback {

    private var desiredRefreshMode: RefreshRateMode = RefreshRateMode.AUTO
    private var currentSurface: Surface? = null
    var pullToRefreshEnabled: Boolean = false

    private var pullActive: Boolean = false
    private var pullStartX: Float = 0f
    private var pullStartY: Float = 0f
    private var pullCurrentProgress: Float = 0f

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                onPinchZoom(detector.scaleFactor, detector.focusX, detector.focusY)
                return true
            }
        },
    )

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        holder.addCallback(this)
    }

    fun applyRefreshRateMode(mode: RefreshRateMode): Float {
        desiredRefreshMode = mode
        val surface = currentSurface
        val targetHz = when (mode) {
            RefreshRateMode.HZ_60 -> 60f
            RefreshRateMode.HZ_120 -> 120f
            RefreshRateMode.AUTO -> display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 120f
        }
        if (surface != null && surface.isValid && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val compatibility = if (mode == RefreshRateMode.AUTO) {
                Surface.FRAME_RATE_COMPATIBILITY_DEFAULT
            } else {
                Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                surface.setFrameRate(
                    targetHz,
                    compatibility,
                    Surface.CHANGE_FRAME_RATE_ALWAYS,
                )
            } else {
                surface.setFrameRate(targetHz, compatibility)
            }
        }
        return targetHz
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        currentSurface = holder.surface
        applyRefreshRateMode(desiredRefreshMode)
        val frame = holder.surfaceFrame
        val w = frame.width().coerceAtLeast(width.coerceAtLeast(1))
        val h = frame.height().coerceAtLeast(height.coerceAtLeast(1))
        onSurfaceReady(holder.surface, w, h, resources.displayMetrics.density)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        currentSurface = holder.surface
        applyRefreshRateMode(desiredRefreshMode)
        onSurfaceChangedSize(width.coerceAtLeast(1), height.coerceAtLeast(1), resources.displayMetrics.density)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        currentSurface = null
        onSurfaceLost()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        val masked = event.actionMasked
        val density = resources.displayMetrics.density
        when (masked) {
            MotionEvent.ACTION_DOWN -> {
                requestFocus()
                val idx = event.actionIndex
                val x = event.getX(idx)
                val y = event.getY(idx)
                pullActive = pullToRefreshEnabled && y <= (height.coerceAtLeast(1) * 0.35f)
                pullStartX = x
                pullStartY = y
                pullCurrentProgress = 0f
                onTouchAction(0, event.getPointerId(idx), x, y)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (pullActive) {
                    pullActive = false
                    pullCurrentProgress = 0f
                    onPullProgress(0f)
                }
                val idx = event.actionIndex
                onTouchAction(0, event.getPointerId(idx), event.getX(idx), event.getY(idx))
            }
            MotionEvent.ACTION_MOVE -> {
                if (pullActive && event.pointerCount == 1) {
                    val dx = kotlin.math.abs(event.getX(0) - pullStartX)
                    val dy = event.getY(0) - pullStartY
                    val threshold = 28f * density
                    val triggerDist = 110f * density
                    if (dy < 0f || dx > dy * 0.7f) {
                        if (pullCurrentProgress > 0f) {
                            pullCurrentProgress = 0f
                            onPullProgress(0f)
                        }
                        pullActive = false
                    } else if (dy > threshold) {
                        val progress = ((dy - threshold) / triggerDist).coerceIn(0f, 1.2f)
                        pullCurrentProgress = progress
                        onPullProgress(progress)
                    }
                }
                for (idx in 0 until event.pointerCount) {
                    onTouchAction(1, event.getPointerId(idx), event.getX(idx), event.getY(idx))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (masked == MotionEvent.ACTION_UP && pullActive) {
                    val shouldRefresh = pullCurrentProgress >= 1f
                    pullActive = false
                    pullCurrentProgress = 0f
                    onPullProgress(0f)
                    if (shouldRefresh) {
                        onPullRefreshTrigger()
                    }
                }
                val idx = event.actionIndex
                onTouchAction(2, event.getPointerId(idx), event.getX(idx), event.getY(idx))
            }
            MotionEvent.ACTION_CANCEL -> {
                if (pullActive || pullCurrentProgress > 0f) {
                    pullActive = false
                    pullCurrentProgress = 0f
                    onPullProgress(0f)
                }
                for (idx in 0 until event.pointerCount) {
                    onTouchAction(3, event.getPointerId(idx), event.getX(idx), event.getY(idx))
                }
            }
        }
        return true
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        outAttrs.inputType = EditorInfo.TYPE_CLASS_TEXT
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (!text.isNullOrEmpty()) {
                    onImeCommit(text.toString())
                }
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                onImeCompose(text?.toString().orEmpty())
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                onImeKey(event.keyCode, event.unicodeChar, event.action == KeyEvent.ACTION_DOWN)
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength > 0) {
                    repeat(beforeLength) {
                        onImeKey(KeyEvent.KEYCODE_DEL, 0, true)
                        onImeKey(KeyEvent.KEYCODE_DEL, 0, false)
                    }
                }
                return true
            }
        }
    }
}

@Composable
fun ServoSurfaceHost(
    modifier: Modifier = Modifier,
    refreshRateMode: RefreshRateMode,
    pullToRefreshEnabled: Boolean,
    imeVisible: Boolean,
    onRefreshApplied: (Float) -> Unit,
    onSurfaceReady: (Surface, Int, Int, Float) -> Unit,
    onSurfaceResized: (Int, Int, Float) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    onTouchAction: (Int, Int, Float, Float) -> Unit,
    onPinchZoom: (Float, Float, Float) -> Unit,
    onPullProgress: (Float) -> Unit,
    onPullRefreshTrigger: () -> Unit,
    onImeCommit: (String) -> Unit,
    onImeCompose: (String) -> Unit,
    onImeKey: (Int, Int, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val surfaceView = remember {
        ServoGpuSurfaceView(
            context = context,
            onSurfaceReady = onSurfaceReady,
            onSurfaceChangedSize = onSurfaceResized,
            onSurfaceLost = onSurfaceDestroyed,
            onTouchAction = onTouchAction,
            onPinchZoom = onPinchZoom,
            onPullProgress = onPullProgress,
            onPullRefreshTrigger = onPullRefreshTrigger,
            onImeCommit = onImeCommit,
            onImeCompose = onImeCompose,
            onImeKey = onImeKey,
        )
    }

    LaunchedEffect(pullToRefreshEnabled) {
        surfaceView.pullToRefreshEnabled = pullToRefreshEnabled
    }

    LaunchedEffect(refreshRateMode) {
        val appliedHz = surfaceView.applyRefreshRateMode(refreshRateMode)
        onRefreshApplied(appliedHz)
    }

    LaunchedEffect(imeVisible) {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        if (imeVisible) {
            surfaceView.requestFocus()
            imm?.showSoftInput(surfaceView, InputMethodManager.SHOW_IMPLICIT)
        } else {
            imm?.hideSoftInputFromWindow(surfaceView.windowToken, 0)
        }
    }

    AndroidView(
        factory = { surfaceView },
        modifier = modifier,
    )
}
