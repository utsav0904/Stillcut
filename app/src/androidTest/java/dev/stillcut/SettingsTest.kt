package dev.stillcut

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class SettingsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun upgradesAndRoundTripsSettings() {
        val file = context.getSharedPreferences("settings-test", Context.MODE_PRIVATE)
        try {
            file.edit().clear().putBoolean("dynamic", false).apply()
            assertEquals(Preferences(dynamic = false), file.preferences())
            assertTrue(file.preferences().zoomEnabled)
            val prefs = Preferences(ThemeChoice.AMOLED, false, Accent.ORANGE, false, Motion.REDUCED,
                Mode.SECOND, 4, 10, false, ExportOptions(PhotoFormat.PNG, 95, Resolution.HD, "Test", "Frame"),
                AiOptions(false, Sensitivity.STRICT, false, false, false, true), false, zoomEnabled = false, lightweight = true, budgetMb = 256,
                resume = true, background = true, doubleFavorite = true)
            prefs.write(file)
            assertEquals(prefs, file.preferences())
            file.edit().putString("theme", "removed").putString("folder", "../file").putInt("interval", 0).apply()
            assertEquals(ThemeChoice.SYSTEM, file.preferences().theme)
            assertEquals("Stillcut", file.preferences().output.folder)
            assertEquals(1, file.preferences().interval)
        } finally { file.edit().clear().apply() }
    }

    @Test fun encodersProducePhotosInTheSelectedFormat() {
        val image = Bitmap.createBitmap(1440, 1440, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(android.graphics.Color.GREEN)
            for (format in PhotoFormat.entries) {
                val stream = ByteArrayOutputStream()
                image.writePhoto(ExportOptions(format, resolution = Resolution.HD), stream)
                val bytes = stream.toByteArray()
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                assertEquals(format.mime, bounds.outMimeType)
                assertEquals(720, bounds.outWidth)
                assertEquals(720, bounds.outHeight)
                assertFalse(image.isRecycled)
            }
        } finally { image.recycle() }
    }

    @Test fun aboutNoticesAreAvailableOffline() {
        for (file in listOf("LICENSE", "Material-Symbols-Apache.txt", "Manrope-OFL.txt")) {
            assertTrue(context.assets.open("notices/$file").use { it.readBytes().size > 1000 })
        }
    }
}
