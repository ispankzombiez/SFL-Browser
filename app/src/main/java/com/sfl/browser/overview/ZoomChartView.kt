package com.sfl.browser.overview

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import kotlin.math.roundToInt

/** Horizontally scrollable table with pinch-to-zoom; vertical scrolling belongs to the page. */
class ZoomChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : HorizontalScrollView(context, attrs) {
    var onZoomChanged: ((Float) -> Unit)? = null

    private val zoomLayout: ZoomLayout get() = getChildAt(0) as ZoomLayout
    val zoom: Float get() = zoomLayout.zoom

    private val detector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            setZoom(zoom * detector.scaleFactor, detector.focusX)
            return true
        }
    })

    /** Keep the horizontal point under the fingers in place while resizing. */
    fun setZoom(value: Float, focusX: Float = width / 2f) {
        val oldZoom = zoom
        val newZoom = value.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (oldZoom == newZoom) return
        val targetScroll = ((scrollX + focusX) * newZoom / oldZoom - focusX).roundToInt()
        zoomLayout.setZoom(newZoom)
        onZoomChanged?.invoke(newZoom)
        post { scrollTo(targetScroll, 0) }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.pointerCount > 1) parent?.requestDisallowInterceptTouchEvent(true)
        detector.onTouchEvent(event)
        // Do not let the horizontal scroller interpret a pinch as a drag.
        if (event.pointerCount > 1) return true
        return super.dispatchTouchEvent(event)
    }

    companion object {
        const val MIN_ZOOM = 0.5f
        const val MAX_ZOOM = 2.5f
    }
}

/** Reports the scaled size to both scrollers, unlike View.scaleX/scaleY alone. */
class ZoomLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {
    var zoom: Float = 1f
        private set

    fun setZoom(value: Float) {
        zoom = value.coerceIn(ZoomChartView.MIN_ZOOM, ZoomChartView.MAX_ZOOM)
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val child = getChildAt(0)
        if (child == null) {
            setMeasuredDimension(0, 0)
            return
        }
        val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        child.measure(unspecified, unspecified)
        setMeasuredDimension(
            (child.measuredWidth * zoom).roundToInt(),
            (child.measuredHeight * zoom).roundToInt(),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val child: View = getChildAt(0) ?: return
        child.pivotX = 0f
        child.pivotY = 0f
        child.scaleX = zoom
        child.scaleY = zoom
        child.layout(0, 0, child.measuredWidth, child.measuredHeight)
    }
}
