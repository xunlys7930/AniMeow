package com.animeow.app.ui.visual

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.compositionLocalOf

internal val LocalVisualItemKey = compositionLocalOf<String?> { null }

internal data class VisualOpenRequest(
    val targetPage: VisualPage? = null,
    val targetItemKey: String? = null,
    val initialPart: Part? = null,
    val initialGroupId: String? = null,
    val openFocusDirectly: Boolean = false,
    val onExitRestore: (() -> Unit)? = null,
)

internal sealed interface VisualScrollSnapshot {
    suspend fun restore(state: ScrollableState)

    data class LazyGrid(val index: Int, val offset: Int) : VisualScrollSnapshot {
        override suspend fun restore(state: ScrollableState) {
            if (state is LazyGridState) {
                state.scrollToItem(index, offset)
            }
        }
    }

    data class LazyList(val index: Int, val offset: Int) : VisualScrollSnapshot {
        override suspend fun restore(state: ScrollableState) {
            if (state is LazyListState) {
                state.scrollToItem(index, offset)
            }
        }
    }

    data class ColumnScroll(val value: Int) : VisualScrollSnapshot {
        override suspend fun restore(state: ScrollableState) {
            if (state is ScrollState) {
                state.scrollTo(value)
            }
        }
    }

    companion object {
        fun capture(state: ScrollableState?): VisualScrollSnapshot? = when (state) {
            is LazyGridState -> LazyGrid(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
            is LazyListState -> LazyList(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
            is ScrollState -> ColumnScroll(state.value)
            else -> null
        }
    }
}
