package com.animeow.app.ui.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.animeow.app.ui.components.StableModalBottomSheet
import java.io.File
import kotlinx.coroutines.CancellationException

@Composable
internal fun ReaderIllustrationsSheet(
    model: BookReaderViewModel,
    onOpenImage: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val images = remember { mutableStateListOf<Pair<String, String>>() }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(model, attempt) {
        loading = true
        failed = false
        images.clear()
        val seen = mutableSetOf<String>()
        try {
            model.collectIllustrations { chapter, blocks ->
                blocks.forEach { image ->
                    if (seen.add(image.cacheFilePath)) {
                        images.add(image.cacheFilePath to (image.altText ?: chapter))
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }

    StableModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.72f).navigationBarsPadding(),
        ) {
            Text(
                "全书插图",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                style = MaterialTheme.typography.titleLarge,
            )
            if (loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp))
            }
            if (failed) {
                Text("有插图没能载入。", modifier = Modifier.padding(horizontal = 20.dp))
                TextButton(onClick = { attempt++ }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("重试") }
            } else if (!loading && images.isEmpty()) {
                Text("这本书没有插图。", modifier = Modifier.padding(20.dp))
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 104.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(images, key = { it.first }) { (path, label) ->
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        Column(Modifier.clickable(onClickLabel = "放大插图") { onOpenImage(path, label) }) {
                            AsyncImage(
                                File(path),
                                contentDescription = label,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxWidth().height(124.dp),
                            )
                            Text(
                                label,
                                modifier = Modifier.padding(8.dp),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}
