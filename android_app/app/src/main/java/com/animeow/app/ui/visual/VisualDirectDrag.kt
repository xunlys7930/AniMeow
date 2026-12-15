package com.animeow.app.ui.visual

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun Rect.expandToMinTouchSize(minSizePx: Float): Rect {
    val extraW = (minSizePx - width).coerceAtLeast(0f) / 2f
    val extraH = (minSizePx - height).coerceAtLeast(0f) / 2f
    return Rect(left - extraW, top - extraH, right + extraW, bottom + extraH)
}

internal fun computeResizeHandleRect(targetScreenRect: Rect?, density: Float): Rect? {
    if (targetScreenRect == null || targetScreenRect.isEmpty) return null
    val half = 24f * density
    val cx = targetScreenRect.right
    val cy = targetScreenRect.bottom
    return Rect(cx - half, cy - half, cx + half, cy + half)
}

internal fun screenDeltaToOffsetUnits(
    totalDeltaPx: Offset,
    cameraScale: Float,
    density: Float,
    snap: Boolean,
    baseX: Int,
    baseY: Int,
    guideDx: Float?,
    guideDy: Float?,
): Pair<Int, Int> {
    val safeScale = cameraScale.coerceAtLeast(0.5f)
    val canvasDxDp = totalDeltaPx.x / safeScale / density
    val canvasDyDp = totalDeltaPx.y / safeScale / density
    fun units(value: Float, adjustPx: Float?) = when {
        adjustPx != null -> (value + adjustPx / density).roundToInt()
        snap -> (value / 4f).roundToInt() * 4
        else -> value.roundToInt()
    }
    return units(baseX + canvasDxDp, guideDx) to units(baseY + canvasDyDp, guideDy)
}

internal fun Modifier.visualStageGestures(
    editor: VisualController,
    history: History,
    liveCameraState: State<FocusCameraTransform>,
    selectedScreenRectState: State<Rect?>,
    feedback: HapticFeedback,
): Modifier = this.pointerInput(
    history,
    editor.busy,
    editor.preview,
    editor.focusMode,
    editor.page,
) {
    if (editor.busy) return@pointerInput
    val minTouchPx = 48f * density
    val longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis
    val touchSlop = viewConfiguration.touchSlop

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (editor.preview) {
            // Tap exits preview cleanly.
            var moved = false
            do {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if ((change.position - down.position).getDistance() > touchSlop) moved = true
                if (!change.pressed) {
                    if (!moved) editor.preview = false
                    break
                }
            } while (true)
            return@awaitEachGesture
        }

        val startCamera = liveCameraState.value
        val startPoint = down.position
        val canvasStart = startCamera.screenToCanvas(startPoint)
        val resizeEnabled = editor.focusMode &&
            editor.selected.isStylable &&
            (editor.activeIntentGroup == IntentGroup.SIZE || editor.dragMode == DragMode.SIZE)
        val resizeHandleRect = if (resizeEnabled) computeResizeHandleRect(selectedScreenRectState.value, density) else null
        val hitResizeHandle = resizeHandleRect != null && resizeHandleRect.contains(startPoint)

        val selectedKey = editor.selected.styleKey
        val selectedCardNode = if (editor.focusMode && editor.selected.isMovable) {
            editor.resolveSelectedNode(requirePreferred = true)
        } else null
        val selectedCanvasRect = selectedCardNode?.second?.coords?.let(editor::localRectOf)
        val hitSelectedDirect = editor.focusMode &&
            selectedCanvasRect != null &&
            !selectedCanvasRect.isEmpty &&
            selectedCanvasRect.expandToMinTouchSize(minTouchPx / startCamera.scale.coerceAtLeast(1f))
                .contains(canvasStart)

        var origin = history.current
        var draggingMode: String? = null // "RESIZE", "MOVE", "SCALE", "PAN", "SCROLL"
        var targetPart: Part? = null
        var targetBounds = Rect.Zero
        var ownerCardRect: Rect? = null
        var baseWidthDp = 0
        var baseHeightDp = 0
        var baseOffset = 0 to 0
        var totalScreenDelta = Offset.Zero
        var multiTouchOccurred = false
        var previousPos = startPoint
        val downTime = down.uptimeMillis

        fun beginElementDrag(mode: String, part: Part, bounds: Rect) {
            draggingMode = mode
            targetPart = part
            origin = history.current
            targetBounds = bounds
            ownerCardRect = editor.nodes.values.firstOrNull { record ->
                (record.part == Part.CARD || record.part == Part.SERIES_CARD) && record.coords.isAttached &&
                    editor.localRectOf(record.coords).contains(bounds.center)
            }?.coords?.let(editor::localRectOf)
            val key = part.styleKey
            if (key != null) {
                val style = origin.styleByKey(key, editor.styleScope)
                baseWidthDp = if (style.widthDp > 0) style.widthDp else (bounds.width / density).roundToInt().coerceIn(24, 360)
                baseHeightDp = if (style.heightDp > 0) style.heightDp else (bounds.height / density).roundToInt().coerceIn(16, 240)
                baseOffset = Positions(editor.activeOffsetScope, origin.tracker.visualOffsets).get(key)
            }
            editor.isDraggingElement = true
            if (mode == "RESIZE") {
                editor.activeResizeLabel = liveCameraState.value.canvasToScreen(bounds) to "${baseWidthDp} × ${baseHeightDp} dp"
            }
        }

        fun abortElementDrag() {
            if (targetPart != null) {
                history.preview(origin)
            }
            targetPart = null
            draggingMode = null
            editor.isDraggingElement = false
            editor.guides = Guides()
            editor.activeResizeLabel = null
            editor.activeDragCoordLabel = null
        }

        fun commitElementDrag() {
            val part = targetPart
            if (part != null) {
                val finalState = history.current
                if (finalState != origin) {
                    history.change(finalState, origin)
                }
            }
            targetPart = null
            draggingMode = null
            editor.isDraggingElement = false
            editor.guides = Guides()
            editor.activeResizeLabel = null
            editor.activeDragCoordLabel = null
        }

        try {
            var releasedNormally = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val pressedChanges = event.changes.filter { it.pressed }
                if (pressedChanges.size >= 2) {
                    if (!multiTouchOccurred) {
                        multiTouchOccurred = true
                        // Immediately roll back any in-flight single-pointer edit before zooming/panning.
                        if (targetPart != null) abortElementDrag()
                    }
                    if (editor.focusMode) {
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        if (zoom != 1f || pan != Offset.Zero) {
                            editor.focusUserZoom = (editor.focusUserZoom * zoom).coerceIn(0.75f, 3.0f)
                            editor.focusUserPan += pan
                            event.changes.forEach { it.consume() }
                        }
                    }
                    if (event.changes.none { it.pressed }) break
                    continue
                }

                if (multiTouchOccurred) {
                    if (event.changes.none { it.pressed }) break
                    continue
                }

                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    releasedNormally = true
                    break
                }

                val stepDelta = change.positionChange()
                val totalDist = (change.position - startPoint).getDistance()

                if (draggingMode == null) {
                    if (editor.focusMode) {
                        if (totalDist > touchSlop) {
                            when {
                                hitResizeHandle && selectedCanvasRect != null -> {
                                    beginElementDrag("RESIZE", editor.selected, selectedCanvasRect)
                                    feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                hitSelectedDirect && selectedCanvasRect != null -> {
                                    val mode = when (editor.dragMode) {
                                        DragMode.SCALE -> "SCALE"
                                        DragMode.SIZE -> "RESIZE"
                                        DragMode.MOVE -> "MOVE"
                                    }
                                    beginElementDrag(mode, editor.selected, selectedCanvasRect)
                                    feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                else -> {
                                    draggingMode = "PAN"
                                }
                            }
                        }
                    } else {
                        // Overview mode: hold without moving > longPressTimeout triggers element drag; quick drag scrolls page.
                        val heldMs = change.uptimeMillis - downTime
                        if (totalDist > touchSlop) {
                            draggingMode = "SCROLL"
                        } else if (heldMs >= longPressTimeoutMs) {
                            val hit = editor.hitRecordWithTouchSlop(canvasStart, minTouchPx)
                            val node = hit?.second
                            if (hit != null && node != null && node.part.isMovable) {
                                editor.lastSelectedToken = hit.first
                                editor.select(node.part)
                                beginElementDrag(
                                    mode = when (editor.dragMode) {
                                        DragMode.SCALE -> "SCALE"
                                        DragMode.SIZE -> "RESIZE"
                                        DragMode.MOVE -> "MOVE"
                                    },
                                    part = node.part,
                                    bounds = editor.localRectOf(node.coords),
                                )
                                feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        }
                    }
                }

                if (draggingMode != null && stepDelta != Offset.Zero) {
                    totalScreenDelta += stepDelta
                    when (draggingMode) {
                        "PAN" -> {
                            editor.focusUserPan += stepDelta
                            change.consume()
                        }
                        "SCROLL" -> {
                            // 始终动态读取最新的 editor.scroll，确保切换展示布局后新 ScrollableState 仍可响应滚动
                            val currentScroll = editor.scroll
                            if (currentScroll != null && abs(stepDelta.y) > 0f) {
                                currentScroll.dispatchRawDelta(-stepDelta.y)
                                change.consume()
                            }
                        }
                        "RESIZE", "SCALE", "MOVE" -> {
                            val styleKey = targetPart?.styleKey
                            if (styleKey != null) {
                                val currentCamera = liveCameraState.value
                                val cameraScale = currentCamera.scale.coerceAtLeast(0.5f)
                                val canvasDelta = totalScreenDelta / cameraScale
                                when (draggingMode) {
                                    "SCALE" -> {
                                        val style = origin.styleByKey(styleKey, editor.styleScope)
                                        val percent = (style.scale + (canvasDelta.x - canvasDelta.y) / density)
                                            .roundToInt().coerceIn(50, 200)
                                        history.preview(origin.styledByKey(styleKey, editor.styleScope, style.copy(scale = percent)))
                                        editor.activeDragCoordLabel = currentCamera.canvasToScreen(targetBounds) to "缩放 ${percent}%"
                                    }
                                    "RESIZE" -> {
                                        fun snapSize(value: Float): Int =
                                            if (editor.snap) (value / 4f).roundToInt() * 4 else value.roundToInt()
                                        val nextW = snapSize(baseWidthDp + canvasDelta.x / density).coerceIn(24, 360)
                                        val nextH = snapSize(baseHeightDp + canvasDelta.y / density).coerceIn(16, 240)
                                        history.preview(origin.resized(styleKey, editor.styleScope, nextW, nextH))
                                        val previewRect = Rect(
                                            targetBounds.left,
                                            targetBounds.top,
                                            targetBounds.left + nextW * density,
                                            targetBounds.top + nextH * density,
                                        )
                                        val screenPreview = currentCamera.canvasToScreen(previewRect)
                                        editor.activeResizeLabel = screenPreview to "${nextW} × ${nextH} dp"
                                        editor.activeDragCoordLabel = null
                                    }
                                    "MOVE" -> {
                                        val scopeKey = editor.activeOffsetScope
                                        val guides = if (editor.snap) alignCard(targetBounds.translate(canvasDelta), ownerCardRect, density) else Guides()
                                        editor.guides = guides.copy(
                                            x = guides.x?.let { it * cameraScale + currentCamera.translationX },
                                            y = guides.y?.let { it * cameraScale + currentCamera.translationY },
                                        )
                                        val (nextX, nextY) = screenDeltaToOffsetUnits(
                                            totalDeltaPx = totalScreenDelta,
                                            cameraScale = cameraScale,
                                            density = density,
                                            snap = editor.snap,
                                            baseX = baseOffset.first,
                                            baseY = baseOffset.second,
                                            guideDx = guides.dx,
                                            guideDy = guides.dy,
                                        )
                                        history.preview(origin.moveByKey(styleKey, nextX, nextY, scopeKey, editor.all))
                                        val movedScreenRect = currentCamera.canvasToScreen(targetBounds.translate(canvasDelta))
                                        editor.activeDragCoordLabel = movedScreenRect to "X ${nextX} dp · Y ${nextY} dp"
                                    }
                                }
                                change.consume()
                            }
                        }
                    }
                }
                previousPos = change.position
            }

            if (releasedNormally && !multiTouchOccurred) {
                if (draggingMode == null && totalScreenDelta == Offset.Zero && (previousPos - startPoint).getDistance() <= touchSlop) {
                    // Clean single tap selection
                    val hit = editor.hitRecordWithTouchSlop(canvasStart, minTouchPx)
                    val hitPart = hit?.second?.part ?: Part.PAGE
                    if (hit != null) {
                        editor.lastSelectedToken = hit.first
                        hit.second.itemKey?.let { editor.targetItemKey = it }
                    }
                    if (editor.focusMode) {
                        if (hit != null && hitPart.supportsFocusOn(editor.page)) {
                            editor.select(hitPart)
                            editor.focusNodeToken = hit.first
                        }
                    } else {
                        editor.select(hitPart)
                        if (editor.sheetMode == VisualSheetMode.MINI) {
                            editor.sheetMode = VisualSheetMode.COMPACT
                        }
                    }
                } else if (targetPart != null) {
                    commitElementDrag()
                }
            } else if (targetPart != null) {
                abortElementDrag()
            }
        } finally {
            if (targetPart != null) abortElementDrag()
            editor.isDraggingElement = false
        }
    }
}
