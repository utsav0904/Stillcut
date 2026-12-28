package dev.stillcut

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import java.io.File

class ReviewUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun rangeFiltersViewerAndBack() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val sample = File(runner.targetContext.cacheDir, "review-test.mp4")
        runner.context.assets.open("focus.mp4").use { input -> sample.outputStream().use { input.copyTo(it) } }
        val studio = ui.runOnIdle { ViewModelProvider(ui.activity)[Studio::class.java] }
        try {
            ui.runOnIdle { studio.open(Uri.fromFile(sample)) }
            ui.waitUntil(15000) { studio.screen == Screen.PLAYER }
            ui.onNodeWithText("Choose time range").performClick()
            ui.onNodeWithText("Extract frames").performScrollTo().performClick()
            ui.waitUntil(30000) { studio.screen == Screen.GRID }
            ui.onNodeWithText("Saved  0").performClick().assertIsSelected()
            ui.onNodeWithText("View all frames").performClick()
            ui.onNodeWithText("00:00.000").performClick()
            ui.waitUntil(5000) { studio.screen == Screen.VIEWER }
            ui.onNodeWithContentDescription("Favorite").performClick()
            ui.onNodeWithContentDescription("Close viewer").performClick()
            ui.onNodeWithText("Favorites  1").performScrollTo().performClick().assertIsSelected()
        } finally { sample.delete() }
    }
}
