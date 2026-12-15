package com.animeow.app.ui.visual

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import com.animeow.app.data.preferences.ConfigurationBundle
import com.animeow.app.data.preferences.ConfigurationProfileRepository
import com.animeow.app.data.preferences.FieldStyle
import com.animeow.app.ui.components.AniMeowContinuityEasing
import com.animeow.app.ui.components.motionAnimationSpec
import com.animeow.app.ui.components.motionBarEnter
import com.animeow.app.ui.components.motionBarExit
import com.animeow.app.ui.components.motionFadeIn
import com.animeow.app.ui.components.motionFadeOut
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal val LocalVisual = staticCompositionLocalOf<VisualController?> { null }
internal val LocalFieldStyles = staticCompositionLocalOf<Map<String, FieldStyle>> { emptyMap() }
internal val LocalCardSubject = staticCompositionLocalOf { "all" }

@Composable
internal fun fieldStyle(part: Part): FieldStyle? =
    part.styleKey?.let { LocalFieldStyles.current.styleFor(it, LocalCardSubject.current) }

internal val LocalPositions = staticCompositionLocalOf<Positions?> { null }

internal class VisualController(private val recovery: DraftRecovery) {
    var pending by mutableStateOf<VisualDraft?>(null)
    private var suppressCheckpoint = false

    fun begin(base: VisualDraft) {
        val existingDraft = recovery.read(base)
        pending = existingDraft
        suppressCheckpoint = existingDraft != null
        history = History(base) { next ->
            if (suppressCheckpoint) return@History
            if (next == base) recovery.clear() else recovery.checkpoint(next)
        }
    }

    val hasExtendedRecovery get() = recovery.extendedRecovery != null

    fun resolveDraft(restore: Boolean, includeOtherPages: Boolean = false) {
        val safe = pending ?: return
        val value = if (includeOtherPages) recovery.extendedRecovery ?: safe else safe
        suppressCheckpoint = false
        if (restore && value != history?.current) history?.change(value) else recovery.clear()
        pending = null
    }

    var requested by mutableStateOf(false)
    var pendingOpenRequest by mutableStateOf<VisualOpenRequest?>(null)
    var targetItemKey by mutableStateOf<String?>(null)
    var onExitRestore by mutableStateOf<(() -> Unit)?>(null)
    var initialScrollSnapshot by mutableStateOf<VisualScrollSnapshot?>(null)

    var history by mutableStateOf<History?>(null)
    val draft get() = history?.current
    var page by mutableStateOf(VisualPage.TRACKER)
    var collectionTab by mutableStateOf("all")
    var hasNavBar by mutableStateOf(true)
    var selected by mutableStateOf(Part.PAGE)
    var sheetMode by mutableStateOf(VisualSheetMode.MINI)
    val isSheetOpen: Boolean get() = sheetMode != VisualSheetMode.MINI
    var panelOpacity by mutableStateOf(VisualPanelOpacity.SOLID)
    var activeScrubKey by mutableStateOf<String?>(null)
    val isScrubbing: Boolean get() = activeScrubKey != null
    var preview by mutableStateOf(false)
    var top by mutableStateOf(false)
    var useSharedDefaults by mutableStateOf(false)
    val all get() = useSharedDefaults && page == VisualPage.TRACKER
    var snap by mutableStateOf(true)
    var nudgeStepDp by mutableIntStateOf(1)
    var busy by mutableStateOf(false)
    var scroll by mutableStateOf<ScrollableState?>(null)
    var guides by mutableStateOf(Guides())
    var dragMode by mutableStateOf(DragMode.MOVE)
    var details by mutableStateOf(false)
    var activeTab by mutableStateOf(VisualPanelTab.LAYOUT)
    var browseMode by mutableStateOf(false)
    var subject by mutableStateOf("all")
    val local get() = !all && activeSubjectScope != "all"

    var focusMode by mutableStateOf(false)
    var focusScope by mutableStateOf(VisualFocusScope.ELEMENT)
    var focusNodeToken by mutableStateOf<Any?>(null)
    var focusDarkBackdrop by mutableStateOf(true)
    var focusUserZoom by mutableFloatStateOf(1f)
    var focusUserPan by mutableStateOf(Offset.Zero)
    var activeFocusAttr by mutableStateOf<FocusAttr?>(null)
    var activeIntentGroup by mutableStateOf(IntentGroup.TEXT)
    val lastGroupByPart = mutableStateMapOf<Part, IntentGroup>()
    var lastSelectedToken by mutableStateOf<Any?>(null)
    var canvasCoords: LayoutCoordinates? = null

    var overlaps by mutableStateOf<List<OverlapIssue>>(emptyList())
    var ignoredOverlaps by mutableStateOf<Set<String>>(emptySet())
    var layoutTick by mutableIntStateOf(0)
    var isDraggingElement by mutableStateOf(false)
    var activeResizeLabel by mutableStateOf<Pair<Rect, String>?>(null)
    var activeDragCoordLabel by mutableStateOf<Pair<Rect, String>?>(null)

    var onNavigatePage: ((VisualPage) -> Unit)? = null
    var onSelectCollectionTab: ((String) -> Unit)? = null
    var onScrollToPart: (suspend (Part) -> Boolean)? = null

    val activeSubjectScope: String
        get() = page.styleSubject ?: if (page == VisualPage.TRACKER) subject else "all"

    val activeOffsetScope: String
        get() = page.offsetScope ?: com.animeow.app.data.preferences.CardOffsets.collectionScope(
            draft?.appearance?.homeLayout?.storageKey ?: "bento", styleScope,
        )

    val styleScope: String
        get() = if (local) activeSubjectScope else "all"

    val visibleOverlaps: List<OverlapIssue>
        get() = overlaps.filterNot { it.signature in ignoredOverlaps }

    fun localRectOf(coords: LayoutCoordinates): Rect {
        if (!coords.isAttached) return Rect.Zero
        val root = canvasCoords
        return if (root != null && root.isAttached) {
            root.localBoundingBoxOf(coords, clipBounds = false)
        } else {
            coords.boundsInRoot()
        }
    }

    fun visibleFractionOf(coords: LayoutCoordinates): Float {
        if (!coords.isAttached) return 0f
        val root = canvasCoords
        if (root == null || !root.isAttached) return 1f
        val full = root.localBoundingBoxOf(coords, clipBounds = false)
        val clipped = root.localBoundingBoxOf(coords, clipBounds = true)
        val fullArea = full.width * full.height
        if (fullArea <= 1f) return 0f
        val clippedArea = (clipped.width.coerceAtLeast(0f) * clipped.height.coerceAtLeast(0f))
        return (clippedArea / fullArea).coerceIn(0f, 1f)
    }

    fun select(part: Part) {
        if (part != selected) {
            dragMode = DragMode.MOVE
            details = false
            focusUserZoom = 1f
            focusUserPan = Offset.Zero
        }
        selected = part
        if (focusMode) {
            val desiredPart = if (focusScope == VisualFocusScope.CARD && (part.isCardChild || part.isSeriesCardChild)) {
                part.cardHostPart
            } else {
                part
            }
            focusNodeToken = resolveSelectedNode(desiredPart = desiredPart)?.first
        }
        if (part != Part.PAGE && activeTab == VisualPanelTab.LAYOUT) {
            activeTab = VisualPanelTab.COMPONENT
        } else if (part == Part.PAGE && activeTab == VisualPanelTab.COMPONENT) {
            activeTab = VisualPanelTab.LAYOUT
        }
        val groups = VisualCapabilities.groupsFor(page, part)
        val rememberedGroup = lastGroupByPart[part]?.takeIf { it in groups }
            ?: VisualCapabilities.defaultGroupFor(page, part)
        activeIntentGroup = rememberedGroup
        val groupAttrs = VisualCapabilities.attrsForGroup(page, part, rememberedGroup)
        val allAttrs = focusAttributesFor(page, part)
        if (activeFocusAttr !in groupAttrs) {
            activeFocusAttr = groupAttrs.firstOrNull() ?: allAttrs.firstOrNull()
        }
    }

    fun selectIntentGroup(group: IntentGroup) {
        activeIntentGroup = group
        lastGroupByPart[selected] = group
        val groupAttrs = VisualCapabilities.attrsForGroup(page, selected, group)
        if (activeFocusAttr !in groupAttrs) {
            activeFocusAttr = groupAttrs.firstOrNull()
        }
        dragMode = when (group) {
            IntentGroup.SIZE -> DragMode.SIZE
            else -> DragMode.MOVE
        }
    }

    fun resolveSelectedNode(
        desiredPart: Part = selected,
        requirePreferred: Boolean = false,
    ): Pair<Any, VisualNodeRecord>? {
        val preferred = (focusNodeToken ?: lastSelectedToken)?.let { token ->
            nodes[token]?.takeIf { it.coords.isAttached }?.let { token to it }
        }
        if (preferred != null && preferred.second.part == desiredPart) {
            return preferred
        }
        val itemKey = targetItemKey ?: preferred?.second?.itemKey
        if (!itemKey.isNullOrBlank()) {
            val matchedByItem = nodes.entries.asSequence()
                .filter { (_, record) ->
                    record.coords.isAttached && record.part == desiredPart && record.itemKey == itemKey
                }
                .maxByOrNull { (_, record) ->
                    val r = localRectOf(record.coords)
                    r.width * r.height
                }?.toPair()
            if (matchedByItem != null) return matchedByItem
        }
        if (requirePreferred && preferred != null && preferred.second.part == desiredPart) return preferred
        return selectBestFocusNodeToken(
            nodes = nodes,
            desiredPart = desiredPart,
            preferredToken = focusNodeToken ?: lastSelectedToken,
            rectOf = ::localRectOf,
            visibleFractionOf = ::visibleFractionOf,
        )
    }

    fun enterFocusMode(
        targetPart: Part = selected,
        preferredToken: Any? = lastSelectedToken,
    ): Boolean {
        if (!targetPart.supportsFocusOn(page)) return false
        val nextScope = targetPart.defaultFocusScope
        val desiredPart = if (nextScope == VisualFocusScope.CARD && (targetPart.isCardChild || targetPart.isSeriesCardChild)) {
            targetPart.cardHostPart
        } else {
            targetPart
        }
        val match = resolveSelectedNode(desiredPart = desiredPart)
            ?: selectBestFocusNodeToken(
                nodes = nodes,
                desiredPart = desiredPart,
                preferredToken = preferredToken,
                rectOf = ::localRectOf,
                visibleFractionOf = ::visibleFractionOf,
            ) ?: return false

        select(targetPart)
        focusScope = nextScope
        focusNodeToken = match.first
        lastSelectedToken = match.first
        match.second.itemKey?.let { targetItemKey = it }
        focusUserZoom = 1f
        focusUserPan = Offset.Zero
        activeScrubKey = null
        focusMode = true
        return true
    }

    fun exitFocusMode() {
        focusMode = false
        focusUserZoom = 1f
        focusUserPan = Offset.Zero
        activeScrubKey = null
        activeDragCoordLabel = null
        activeResizeLabel = null
        isDraggingElement = false
    }

    fun switchFocusScope(scope: VisualFocusScope) {
        focusScope = scope
        focusUserZoom = 1f
        focusUserPan = Offset.Zero
        val desiredPart = if (scope == VisualFocusScope.CARD && (selected.isCardChild || selected.isSeriesCardChild)) {
            selected.cardHostPart
        } else {
            selected
        }
        val match = resolveSelectedNode(desiredPart = desiredPart)
            ?: selectBestFocusNodeToken(
                nodes = nodes,
                desiredPart = desiredPart,
                preferredToken = focusNodeToken ?: lastSelectedToken,
                rectOf = ::localRectOf,
                visibleFractionOf = ::visibleFractionOf,
            )
        if (match != null) {
            focusNodeToken = match.first
            match.second.itemKey?.let { targetItemKey = it }
        }
    }

    fun resetFocusView() {
        focusUserZoom = 1f
        focusUserPan = Offset.Zero
    }

    fun ignoreCurrentOverlaps() {
        ignoredOverlaps = ignoredOverlaps + overlaps.map { it.signature }
    }

    val nodes = mutableMapOf<Any, VisualNodeRecord>()
    private var nextOrder = 0
    fun allocateOrder(): Int = nextOrder++

    fun open(request: VisualOpenRequest? = null) {
        pendingOpenRequest = request
        requested = true
    }

    fun close() {
        history?.forgetSlider() // A departing slider must not recreate the discarded recovery draft.
        suppressCheckpoint = false
        recovery.clear()
        pending = null
        pendingOpenRequest = null
        targetItemKey = null
        preview = false
        browseMode = false
        focusMode = false
        focusNodeToken = null
        lastSelectedToken = null
        focusUserZoom = 1f
        focusUserPan = Offset.Zero
        activeFocusAttr = null
        activeScrubKey = null
        isDraggingElement = false
        activeDragCoordLabel = null
        sheetMode = VisualSheetMode.MINI
        activeTab = VisualPanelTab.LAYOUT
        history = null
        requested = false
        overlaps = emptyList()
        ignoredOverlaps = emptySet()
        activeResizeLabel = null
        canvasCoords = null
        nodes.clear()
        lastGroupByPart.clear()
        onExitRestore?.invoke()
        onExitRestore = null
        onScrollToPart = null
    }

    private fun priorityOf(part: Part): Long = when {
        part.field != null || part.isDetailChild || (part.isSeriesCardChild && part != Part.SERIES_COVER) -> 0L
        part == Part.COVER || part == Part.SERIES_COVER -> 1L
        part != Part.CARD && part != Part.SERIES_CARD && part != Part.PAGE -> 2L
        else -> 3L
    }

    fun hitRecord(atCanvasPoint: Offset): Pair<Any, VisualNodeRecord>? =
        hitRecordWithTouchSlop(atCanvasPoint, minTouchPx = 0f)

    fun hitRecordWithTouchSlop(atCanvasPoint: Offset, minTouchPx: Float): Pair<Any, VisualNodeRecord>? {
        val candidates = nodes.entries.asSequence()
            .filter { (_, record) ->
                if (!record.coords.isAttached) return@filter false
                val rect = localRectOf(record.coords)
                if (rect.isEmpty) return@filter false
                val hitRect = if (minTouchPx > 0f && (record.part.field != null || record.part.isDetailChild || (record.part.isSeriesCardChild && record.part != Part.SERIES_COVER))) {
                    rect.expandToMinTouchSize(minTouchPx)
                } else {
                    rect
                }
                hitRect.contains(atCanvasPoint)
            }.toList()
        if (candidates.isEmpty()) return null
        // When overlapping, prefer the currently selected element if present inside its expanded touch box
        val preferred = candidates.firstOrNull { (token, record) ->
            record.part == selected && (token == focusNodeToken || token == lastSelectedToken || record.itemKey == targetItemKey)
        }
        if (focusMode && preferred != null && preferred.value.part.isMovable) {
            return preferred.toPair()
        }
        return candidates.minByOrNull { (_, record) ->
            priorityOf(record.part) * 1_000_000_000L +
                record.coords.size.width.toLong() * record.coords.size.height
        }?.toPair()
    }

    fun node(at: Offset): VisualNodeRecord? = hitRecord(at)?.second

    fun hit(at: Offset) = node(at)?.part ?: Part.PAGE
}

@Composable
internal fun VisualScroll(state: ScrollableState) {
    val editor = LocalVisual.current ?: return
    DisposableEffect(editor, state) {
        editor.scroll = state
        onDispose { if (editor.scroll === state) editor.scroll = null }
    }
}

internal fun Modifier.visual(part: Part, badge: Boolean = false): Modifier = composed {
    val editor = LocalVisual.current
    val offset = part.styleKey?.let { LocalPositions.current?.get(it) }
    val moved = if (offset == null || offset == (0 to 0)) this else this.offset(offset.first.dp, offset.second.dp)
    val style = fieldStyle(part)
    val sized = if (style == null || (style.widthDp <= 0 && style.heightDp <= 0)) moved else {
        moved.then(if (style.widthDp > 0) Modifier.width(style.widthDp.dp) else Modifier)
            .then(if (style.heightDp > 0) Modifier.height(style.heightDp.dp) else Modifier)
    }
    val styled = if (style == null || style == FieldStyle()) sized else {
        sized.zIndex(style.layer.toFloat()).graphicsLayer {
            scaleX = style.scale / 100f
            scaleY = scaleX
            alpha = style.opacity / 100f
        }.then(if (style.fill >= 0 && !badge) Modifier.background(Color(style.fill)) else Modifier)
            .then(if (style.ink >= 0 && !badge && part != Part.RATING) Modifier.drawWithCache {
                val paint = Paint().apply { colorFilter = ColorFilter.tint(Color(style.ink)) }
                onDrawWithContent {
                    val canvas = drawContext.canvas
                    canvas.saveLayer(Rect(Offset.Zero, size), paint)
                    drawContent()
                    canvas.restore()
                }
            } else Modifier)
    }
    if (editor?.history == null) styled else {
        val token = remember { Any() }
        val order = remember { editor.allocateOrder() }
        val itemKey = LocalVisualItemKey.current
        DisposableEffect(editor, token) {
            onDispose {
                editor.nodes.remove(token)
                editor.layoutTick++
            }
        }
        styled.onGloballyPositioned { coords ->
            editor.nodes[token] = VisualNodeRecord(
                part = part,
                coords = coords,
                layer = style?.layer ?: 0,
                order = order,
                hasExplicitSize = style != null && (style.widthDp > 0 || style.heightDp > 0),
                scale = style?.scale ?: 100,
                itemKey = itemKey,
            )
            editor.layoutTick++
        }
    }
}

private fun ConfigurationBundle.visualDraft() = VisualDraft(appearance, requireNotNull(tracker))

@Composable
internal fun VisualHost(content: @Composable (VisualController) -> Unit) {
    val context = LocalContext.current
    val editor = remember { VisualController(DraftRecovery(context)) }
    val scope = rememberCoroutineScope()
    val profiles = remember { ConfigurationProfileRepository(context) }
    val density = LocalDensity.current.density

    LaunchedEffect(editor.requested) {
        if (editor.requested) {
            try {
                val request = editor.pendingOpenRequest
                editor.pendingOpenRequest = null
                editor.initialScrollSnapshot = VisualScrollSnapshot.capture(editor.scroll)
                editor.targetItemKey = request?.targetItemKey
                editor.onExitRestore = request?.onExitRestore
                editor.details = false
                editor.browseMode = false
                editor.focusMode = false
                editor.focusNodeToken = null
                editor.lastSelectedToken = null
                editor.focusUserZoom = 1f
                editor.focusUserPan = Offset.Zero
                editor.activeFocusAttr = null
                editor.activeScrubKey = null
                editor.activeTab = VisualPanelTab.LAYOUT
                editor.dragMode = DragMode.MOVE
                editor.sheetMode = VisualSheetMode.MINI
                editor.top = false
                editor.useSharedDefaults = false
                editor.overlaps = emptyList()
                editor.ignoredOverlaps = emptySet()
                editor.isDraggingElement = false
                editor.activeResizeLabel = null
                editor.activeDragCoordLabel = null
                editor.begin(profiles.snapshotCurrent().visualDraft())
                request?.targetPage?.let { editor.page = it }
                val initialPart = request?.initialPart ?: Part.PAGE
                editor.select(initialPart)
                if (initialPart != Part.PAGE) {
                    editor.sheetMode = VisualSheetMode.COMPACT
                }
                if (request?.initialGroupId != null) {
                    VisualCapabilities.groupsFor(editor.page, initialPart)
                        .firstOrNull { it.id == request.initialGroupId }
                        ?.let { editor.selectIntentGroup(it) }
                }
                if (request?.openFocusDirectly == true && initialPart.supportsFocusOn(editor.page)) {
                    delay(60)
                    editor.enterFocusMode(initialPart)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                editor.requested = false
                Toast.makeText(context, "无法读取外观设置，请重试", Toast.LENGTH_LONG).show()
            }
        }
    }

    val history = editor.history
    LaunchedEffect(editor.page, history) {
        if (history != null) {
            val validParts = editor.page.parts(editor.hasNavBar)
            if (editor.selected !in validParts) {
                editor.select(Part.PAGE)
                if (editor.focusMode) editor.exitFocusMode()
            }
        }
    }

    LaunchedEffect(editor.layoutTick, history?.current, editor.page, editor.preview, editor.focusMode) {
        if (history == null || editor.preview || editor.focusMode) {
            editor.overlaps = emptyList()
            return@LaunchedEffect
        }
        delay(80)
        val detected = collectOverlaps(editor.nodes, density)
        editor.overlaps = detected
    }

    val feedback = LocalHapticFeedback.current
    var hostSize by remember { mutableStateOf(IntSize.Zero) }
    val densityObj = LocalDensity.current
    val safeTopPx = WindowInsets.safeDrawing.getTop(densityObj).toFloat()
    val safeBottomPx = WindowInsets.safeDrawing.getBottom(densityObj).toFloat()
    val imeBottomPx = WindowInsets.ime.getBottom(densityObj).toFloat()
    var topBarBottomPx by remember { mutableFloatStateOf(0f) }
    var panelTopPx by remember { mutableFloatStateOf(0f) }
    var panelBottomPx by remember { mutableFloatStateOf(0f) }

    val extraBottomPadding = when {
        history == null || editor.preview || editor.browseMode || editor.focusMode -> 0.dp
        editor.top -> 0.dp
        editor.isSheetOpen -> 260.dp
        else -> 96.dp
    }

    val isFocusActive = history != null && editor.focusMode && !editor.preview && !editor.browseMode
    val focusTargetRecord = remember(
        isFocusActive,
        editor.selected,
        editor.focusScope,
        editor.focusNodeToken,
        editor.targetItemKey,
        editor.layoutTick,
    ) {
        if (!isFocusActive) null
        else {
            val desiredPart = if (editor.focusScope == VisualFocusScope.CARD && (editor.selected.isCardChild || editor.selected.isSeriesCardChild)) {
                editor.selected.cardHostPart
            } else {
                editor.selected
            }
            editor.resolveSelectedNode(desiredPart = desiredPart)
        }
    }

    val targetCamera = remember(
        isFocusActive,
        hostSize,
        safeTopPx,
        safeBottomPx,
        topBarBottomPx,
        panelTopPx,
        focusTargetRecord,
        editor.selected,
        editor.focusScope,
        editor.focusUserZoom,
        editor.focusUserPan,
        editor.layoutTick,
    ) {
        if (!isFocusActive || focusTargetRecord == null) {
            FocusCameraTransform()
        } else {
            val isPureCover = (editor.selected == Part.COVER || editor.selected == Part.DETAIL_COVER || editor.selected == Part.SERIES_COVER) &&
                editor.focusScope == VisualFocusScope.ELEMENT
            val topBound = maxOf(safeTopPx + 66f * density, topBarBottomPx + 8f * density)
            val bottomBound = if (panelTopPx > 0f && hostSize.height > panelTopPx) {
                (hostSize.height - panelTopPx) + 12f * density
            } else {
                safeBottomPx + 176f * density
            }
            computeFocusCamera(
                viewportSize = hostSize,
                topInsetPx = topBound,
                bottomInsetPx = bottomBound,
                horizontalPadPx = 12f * density,
                targetCanvasRect = editor.localRectOf(focusTargetRecord.second.coords),
                fillFractionW = if (isPureCover) 0.92f else 0.90f,
                fillFractionH = if (isPureCover) 0.90f else 0.86f,
                userZoom = editor.focusUserZoom,
                userPan = editor.focusUserPan,
            )
        }
    }

    val cameraSpec = motionAnimationSpec<Float>(320, AniMeowContinuityEasing)
    val animatedScale by animateFloatAsState(targetCamera.scale, cameraSpec, label = "focus_scale")
    val animatedTx by animateFloatAsState(targetCamera.translationX, cameraSpec, label = "focus_tx")
    val animatedTy by animateFloatAsState(targetCamera.translationY, cameraSpec, label = "focus_ty")
    val backdropAlpha by animateFloatAsState(
        if (isFocusActive) 1f else 0f,
        motionAnimationSpec(240, AniMeowContinuityEasing),
        label = "focus_backdrop",
    )

    val liveCamera = FocusCameraTransform(
        scale = animatedScale,
        translationX = animatedTx,
        translationY = animatedTy,
        targetScreenRect = targetCamera.targetScreenRect,
    )

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { hostSize = it },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = animatedScale
                    scaleY = animatedScale
                    translationX = animatedTx
                    translationY = animatedTy
                },
        ) {
            CompositionLocalProvider(
                LocalVisual provides editor,
                LocalVisualExtraBottomPadding provides extraBottomPadding,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { editor.canvasCoords = it }
                        .then(if (history == null) Modifier else Modifier.clearAndSetSemantics {}),
                ) {
                    content(editor)
                }
            }
        }
        if (history != null) {
            // Auto-scroll minimal distance when selected target is covered by toolbar/panel/IME
            LaunchedEffect(
                editor.selected,
                editor.targetItemKey,
                editor.sheetMode,
                editor.activeTab,
                editor.top,
                panelTopPx,
                panelBottomPx,
                topBarBottomPx,
                imeBottomPx,
                editor.focusMode,
                editor.preview,
                editor.browseMode,
            ) {
                if (editor.isDraggingElement || editor.isScrubbing || editor.preview || editor.browseMode) {
                    return@LaunchedEffect
                }
                if (editor.selected == Part.PAGE) return@LaunchedEffect
                delay(60)
                if (editor.isDraggingElement || editor.isScrubbing) return@LaunchedEffect
                var targetNode = editor.resolveSelectedNode(editor.selected)?.second
                val needReveal = targetNode == null ||
                    !targetNode.coords.isAttached ||
                    editor.localRectOf(targetNode.coords).isEmpty ||
                    (editor.focusMode && editor.visibleFractionOf(targetNode.coords) < 0.85f)
                if (needReveal && editor.onScrollToPart?.invoke(editor.selected) == true) {
                    delay(90)
                    targetNode = editor.resolveSelectedNode(editor.selected)?.second
                    if (editor.focusMode) {
                        val desiredPart = if (editor.focusScope == VisualFocusScope.CARD && (editor.selected.isCardChild || editor.selected.isSeriesCardChild)) {
                            editor.selected.cardHostPart
                        } else {
                            editor.selected
                        }
                        editor.focusNodeToken = editor.resolveSelectedNode(desiredPart)?.first
                    }
                }
                if (editor.focusMode) return@LaunchedEffect
                val scrollState = editor.scroll ?: return@LaunchedEffect
                val resolvedNode = targetNode ?: return@LaunchedEffect
                if (!resolvedNode.coords.isAttached) return@LaunchedEffect
                val targetRect = editor.localRectOf(resolvedNode.coords)
                if (targetRect.isEmpty) return@LaunchedEffect
                val safe = computeSafeViewport(
                    viewportHeightPx = hostSize.height.toFloat(),
                    safeTopPx = safeTopPx,
                    safeBottomPx = safeBottomPx,
                    topBarBottomPx = topBarBottomPx,
                    panelTopPx = panelTopPx,
                    panelBottomPx = panelBottomPx,
                    panelAtTop = editor.top,
                    imeBottomPx = imeBottomPx,
                    marginPx = 12f * density,
                )
                val delta = computeMinScrollDeltaForVisibility(targetRect, safe)
                if (abs(delta) > 2f * density) {
                    scrollState.animateScrollBy(delta)
                }
            }
            if (backdropAlpha > 0.01f) {
                val highlightScreenRect = focusTargetRecord?.let {
                    liveCamera.canvasToScreen(editor.localRectOf(it.second.coords))
                }
                VisualFocusBackdropCanvas(
                    targetScreenRect = highlightScreenRect,
                    darkBackdrop = editor.focusDarkBackdrop,
                    backdropAlpha = backdropAlpha,
                )
            }
            if (editor.pending != null) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { editor.resolveDraft(true) },
                    title = { Text("继续上次编辑？") },
                    text = {
                        if (editor.hasExtendedRecovery) {
                            androidx.compose.foundation.layout.Column {
                                Text("旧草稿可能包含其他页面的默认值。只恢复收藏可保留当前底栏和其他页面。保存后才会应用。")
                                androidx.compose.material3.TextButton({ editor.resolveDraft(true, includeOtherPages = true) }) {
                                    Text("同时恢复其他页面和底栏")
                                }
                            }
                        } else Text("检测到未保存的界面样式。恢复后可以撤销，点击保存才会应用。")
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton({ editor.resolveDraft(true) }) { Text(if (editor.hasExtendedRecovery) "只恢复收藏" else "恢复草稿") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton({ editor.resolveDraft(false) }) { Text("丢弃草稿") }
                    },
                )
            }
            var confirmDiscard by remember { mutableStateOf(false) }
            fun closeAndRestore() {
                val snapshot = editor.initialScrollSnapshot
                val scrollState = editor.scroll
                editor.initialScrollSnapshot = null
                editor.close()
                if (snapshot != null && scrollState != null) {
                    scope.launch { snapshot.restore(scrollState) }
                }
            }
            fun requestClose() {
                if (editor.busy) return
                if (history.current != history.start) confirmDiscard = true else closeAndRestore()
            }
            fun performSave() {
                if (editor.busy) return
                editor.busy = true
                scope.launch {
                    try {
                        val latest = profiles.snapshotCurrent().visualDraft()
                        val merged = history.current.onto(latest).keepOtherLayouts(latest)
                        if (latest != merged) profiles.applyConfiguration(ConfigurationBundle(merged.appearance, merged.tracker))
                        closeAndRestore()
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Toast.makeText(context, "保存失败，草稿已保留", Toast.LENGTH_LONG).show()
                    } finally {
                        editor.busy = false
                    }
                }
            }
            if (confirmDiscard) {
                VisualDiscardChangesDialog(
                    onContinueEdit = { confirmDiscard = false },
                    onDiscard = {
                        confirmDiscard = false
                        closeAndRestore()
                    },
                )
            }
            BackHandler {
                if (!editor.busy) when {
                    editor.preview -> editor.preview = false
                    editor.focusMode -> editor.exitFocusMode()
                    editor.browseMode -> editor.browseMode = false
                    editor.isSheetOpen -> editor.sheetMode = VisualSheetMode.MINI
                    history.current != history.start -> confirmDiscard = true
                    else -> closeAndRestore()
                }
            }

            val lineColor = MaterialTheme.colorScheme.primary
            val warningColor = MaterialTheme.colorScheme.tertiary
            val visibleOverlaps = editor.visibleOverlaps
            val selectedRect = remember(
                editor.selected,
                editor.targetItemKey,
                editor.lastSelectedToken,
                editor.layoutTick,
                editor.preview,
                editor.browseMode,
                editor.focusMode,
                editor.focusNodeToken,
                liveCamera.scale,
                liveCamera.translationX,
                liveCamera.translationY,
            ) {
                if (editor.preview || editor.browseMode || editor.selected == Part.PAGE) null
                else {
                    val targetNode = editor.resolveSelectedNode(editor.selected)?.second
                    targetNode?.coords?.let(editor::localRectOf)
                        ?.takeIf { !it.isEmpty }
                        ?.let(liveCamera::canvasToScreen)
                }
            }

            if (!editor.browseMode) {
                val liveCameraState = rememberUpdatedState(liveCamera)
                val selectedRectState = rememberUpdatedState(selectedRect)
                Box(
                    Modifier
                        .matchParentSize()
                        .visualStageGestures(
                            editor = editor,
                            history = history,
                            liveCameraState = liveCameraState,
                            selectedScreenRectState = selectedRectState,
                            feedback = feedback,
                        ),
                )
            }

            val showResizeHandle = editor.focusMode &&
                editor.selected.isStylable &&
                (editor.activeIntentGroup == IntentGroup.SIZE || editor.dragMode == DragMode.SIZE)

            Canvas(Modifier.matchParentSize()) {
                val guides = editor.guides
                guides.x?.let { drawLine(lineColor, Offset(it, 0f), Offset(it, size.height), 1.dp.toPx()) }
                guides.y?.let { drawLine(lineColor, Offset(0f, it), Offset(size.width, it), 1.dp.toPx()) }

                if (!editor.preview && !editor.browseMode) {
                    val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                    visibleOverlaps.forEach { issue ->
                        val r = issue.highlightRect
                        if (!r.isEmpty) {
                            drawRect(
                                color = warningColor.copy(alpha = 0.14f),
                                topLeft = Offset(r.left, r.top),
                                size = Size(r.width, r.height),
                            )
                            drawRect(
                                color = warningColor,
                                topLeft = Offset(r.left, r.top),
                                size = Size(r.width, r.height),
                                style = Stroke(width = 1.5.dp.toPx(), pathEffect = dash),
                            )
                        }
                    }
                    selectedRect?.let { r ->
                        val radius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
                        drawRoundRect(
                            color = lineColor.copy(alpha = 0.08f),
                            topLeft = Offset(r.left, r.top),
                            size = Size(r.width, r.height),
                            cornerRadius = radius,
                        )
                        drawRoundRect(
                            color = lineColor,
                            topLeft = Offset(r.left, r.top),
                            size = Size(r.width, r.height),
                            cornerRadius = radius,
                            style = Stroke(width = 2.dp.toPx()),
                        )
                        if (showResizeHandle) {
                            val handleSize = 12.dp.toPx()
                            drawRoundRect(
                                color = lineColor,
                                topLeft = Offset(r.right - handleSize / 2f, r.bottom - handleSize / 2f),
                                size = Size(handleSize, handleSize),
                                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                            )
                        }
                    }
                }
            }

            if (!editor.preview && !editor.browseMode) {
                selectedRect?.let { rect ->
                    val minTagTop = (safeTopPx + 58f * density).roundToInt()
                    val placeBelow = rect.top - 28f * density < minTagTop
                    val tagY = if (placeBelow) {
                        (rect.bottom + 6f * density).roundToInt()
                    } else {
                        (rect.top - 26f * density).roundToInt()
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shape = RoundedCornerShape(999.dp),
                        shadowElevation = 3.dp,
                        modifier = Modifier.offset {
                            IntOffset(
                                rect.left.roundToInt().coerceAtLeast(8),
                                tagY.coerceAtLeast(8),
                            )
                        },
                    ) {
                        Text(
                            text = editor.selected.label,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                val liveBadge = editor.activeResizeLabel ?: editor.activeDragCoordLabel
                liveBadge?.let { (rect, label) ->
                    val minBadgeTop = (safeTopPx + 62f * density).roundToInt()
                    val placeBelow = rect.top - 36f * density < minBadgeTop
                    val badgeY = if (placeBelow) {
                        (rect.bottom + 8f * density).roundToInt()
                    } else {
                        (rect.top - 32f * density).roundToInt()
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shape = RoundedCornerShape(8.dp),
                        shadowElevation = 4.dp,
                        modifier = Modifier.offset {
                            IntOffset(
                                rect.left.roundToInt().coerceAtLeast(8),
                                badgeY.coerceAtLeast(8),
                            )
                        },
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            CompositionLocalProvider(
                LocalVisualPanelAlpha provides editor.panelOpacity.surfaceAlpha,
                LocalVisualCardAlpha provides editor.panelOpacity.cardAlpha,
                LocalVisualSliderHistory provides history,
                LocalVisualScrubbingKey provides editor.activeScrubKey,
                LocalVisualOnScrubChange provides { key, scrubbing ->
                    if (scrubbing) {
                        editor.activeScrubKey = key
                    } else if (editor.activeScrubKey == key) {
                        editor.activeScrubKey = null
                    }
                },
            ) {
                AnimatedVisibility(
                    visible = !editor.preview,
                    enter = motionFadeIn(),
                    exit = motionFadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .onGloballyPositioned { coords ->
                            topBarBottomPx = coords.boundsInRoot().bottom
                        }
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    // 仅在 Final 阶段占位参与命中拦截，阻止点击穿透到底层画布，但不拦截内部滑动/滑块
                                    awaitPointerEvent(PointerEventPass.Final)
                                }
                            }
                        },
                ) {
                    if (editor.focusMode && !editor.browseMode) {
                        VisualFocusTopBar(
                            editor = editor,
                            history = history,
                        )
                    } else {
                        VisualTopBar(
                            editor = editor,
                            history = history,
                            onSave = ::performSave,
                            onRequestClose = ::requestClose,
                        )
                    }
                }

                AnimatedVisibility(
                    visible = !editor.preview && !editor.browseMode,
                    enter = motionBarEnter(),
                    exit = motionBarExit(),
                    modifier = Modifier
                        .align(if (!editor.focusMode && editor.top) Alignment.TopCenter else Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = 8.dp)
                        .padding(top = if (!editor.focusMode && editor.top) 64.dp else 8.dp, bottom = 8.dp)
                        .onGloballyPositioned { coords ->
                            val r = coords.boundsInRoot()
                            panelTopPx = r.top
                            panelBottomPx = r.bottom
                        }
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    // 仅在 Final 阶段占位参与命中拦截，阻止点击穿透到底层画布，但不拦截内部滑动/滑块
                                    awaitPointerEvent(PointerEventPass.Final)
                                }
                            }
                        },
                ) {
                    if (editor.focusMode) {
                        VisualFocusBottomBar(editor = editor, history = history)
                    } else {
                        VisualPanel(editor, history)
                    }
                }
            }

            if (editor.preview) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = RoundedCornerShape(999.dp),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(bottom = 16.dp)
                        .clickable { editor.preview = false },
                ) {
                    Text(
                        text = "预览中 · 点击屏幕或此处返回编辑",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}
