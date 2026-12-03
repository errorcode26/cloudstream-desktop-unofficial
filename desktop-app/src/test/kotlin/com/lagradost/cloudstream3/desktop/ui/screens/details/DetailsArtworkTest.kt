package com.lagradost.cloudstream3.desktop.ui.screens.details

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.SuccessResult
import kotlinx.coroutines.CompletableDeferred
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ImageInfo
import org.junit.jupiter.api.Test
import java.io.IOException

@OptIn(ExperimentalTestApi::class)
class DetailsArtworkTest {
    @Test
    fun `title stays visible during decode and a failed upgrade keeps the last good artwork`() {
        Bitmap().use { bitmap ->
            bitmap.allocPixels(ImageInfo.makeN32Premul(32, 16))
            val decode = CompletableDeferred<Unit>()
            val failed = CompletableDeferred<Unit>()
            val requested = mutableStateOf("first")
            val loader = ImageLoader.Builder(PlatformContext.INSTANCE).components {
                add(object : Interceptor {
                    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                        if (chain.request.data == "broken") {
                            failed.complete(Unit)
                            return ErrorResult(null, chain.request, IOException("Fixture failed"))
                        }
                        decode.await()
                        return SuccessResult(bitmap.asImage(), chain.request, DataSource.MEMORY)
                    }
                })
            }.build()
            try {
                runComposeUiTest {
                    setContent {
                        val artwork = rememberDetailsArtwork(
                            owner = Unit,
                            candidates = listOf(ArtworkCandidate(requested.value)),
                            width = 32,
                            height = 16,
                            imageLoader = loader,
                        )
                        DetailsTitleArtwork("Title image", artwork, Modifier.size(120.dp)) {
                            Text("Title text")
                        }
                        Text(artwork?.candidate?.url ?: "No decoded artwork")
                    }
                    onNodeWithText("Title text").assertExists()
                    onNodeWithText("No decoded artwork").assertExists()
                    decode.complete(Unit)
                    waitUntil(timeoutMillis = 5_000) {
                        onAllNodesWithContentDescription("Title image").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithText("first").assertExists()
                    runOnIdle { requested.value = "broken" }
                    waitUntil(timeoutMillis = 5_000) { failed.isCompleted }
                    waitForIdle()
                    onNodeWithText("first").assertExists()
                    onNodeWithText("Title text").assertDoesNotExist()
                }
            } finally {
                loader.shutdown()
            }
        }
    }

    @Test
    fun `screenshots arriving with rotation disabled stay out of the backdrop`() = runComposeUiTest {
        val enabled = mutableStateOf(false)
        val screenshots = mutableStateOf(emptyList<String>())
        mainClock.autoAdvance = false
        setContent {
            Text(rememberDetailsScreenshot(Unit, enabled.value, screenshots.value) ?: "Backdrop")
        }
        screenshots.value = listOf("Screenshot one", "Screenshot two")
        mainClock.advanceTimeBy(20_000)
        onNodeWithText("Backdrop").assertExists()
        enabled.value = true
        mainClock.advanceTimeBy(1_000)
        onNodeWithText("Backdrop").assertExists()
        mainClock.advanceTimeBy(10_000)
        onNodeWithText("Screenshot one").assertExists()
        mainClock.advanceTimeBy(10_000)
        onNodeWithText("Screenshot two").assertExists()
        enabled.value = false
        mainClock.advanceTimeBy(50)
        onNodeWithText("Backdrop").assertExists()
    }
}
