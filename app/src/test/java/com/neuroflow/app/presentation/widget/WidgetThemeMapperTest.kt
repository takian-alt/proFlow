package com.neuroflow.app.presentation.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.widget.RemoteViews
import com.neuroflow.app.R
import com.neuroflow.app.domain.model.AppColorScheme
import com.neuroflow.app.worker.FocusWidgetUpdateWorker
import com.neuroflow.app.worker.WidgetThemeSpec
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class WidgetThemeMapperTest {

    private fun resolveResDir(): File {
        val moduleRelative = File("src/main/res")
        val rootRelative = File("app/src/main/res")
        return if (moduleRelative.exists()) moduleRelative else rootRelative
    }

    private fun parseHexColor(hex: String): Int {
        val clean = hex.removePrefix("#")
        val value = clean.toLong(16)
        return when (clean.length) {
            6 -> (0xFF000000L or value).toInt()
            8 -> value.toInt()
            else -> error("Unsupported hex color: $hex")
        }
    }

    private fun parseSolidColorFromDrawable(resDir: File, drawableName: String): Int {
        val file = File(resDir, "drawable/$drawableName.xml")
        assertTrue("Expected drawable ${file.path} to exist", file.exists())
        val content = file.readText()
        val match = Regex("""<solid\s+android:color="(#[0-9A-Fa-f]{6,8})"""").find(content)
        assertNotNull("Missing <solid android:color=...> in ${file.name}", match)
        return parseHexColor(match!!.groupValues[1])
    }

    private fun relativeLuminance(argb: Int): Double {
        fun channel(component: Int): Double {
            val srgb = (component and 0xFF) / 255.0
            return if (srgb <= 0.04045) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
        }
        val r = channel(argb ushr 16)
        val g = channel(argb ushr 8)
        val b = channel(argb)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
        val l1 = relativeLuminance(fgArgb)
        val l2 = relativeLuminance(bgArgb)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    @Test
    fun widgetThemeSpecMapsDistinctDrawableResourcesPerScheme() {
        val specs = AppColorScheme.entries.associateWith { WidgetThemeSpec.forScheme(it) }

        assertEquals(3, specs.size)
        assertEquals(3, specs.values.map { it.backgroundDrawable }.toSet().size)
        assertEquals(3, specs.values.map { it.buttonDrawable }.toSet().size)
        assertEquals(3, specs.values.map { it.pillDrawable }.toSet().size)

        val nordic = specs.getValue(AppColorScheme.NORDIC_INK)
        assertEquals(R.drawable.widget_background_nordic, nordic.backgroundDrawable)
        assertEquals(R.drawable.widget_button_bg_nordic, nordic.buttonDrawable)
        assertEquals(R.drawable.widget_pill_bg_nordic, nordic.pillDrawable)

        val eucalyptus = specs.getValue(AppColorScheme.EUCALYPTUS_STONE)
        assertEquals(R.drawable.widget_background_eucalyptus, eucalyptus.backgroundDrawable)
        assertEquals(R.drawable.widget_button_bg_eucalyptus, eucalyptus.buttonDrawable)
        assertEquals(R.drawable.widget_pill_bg_eucalyptus, eucalyptus.pillDrawable)

        val classic = specs.getValue(AppColorScheme.CLASSIC)
        assertEquals(R.drawable.widget_background_classic, classic.backgroundDrawable)
        assertEquals(R.drawable.widget_button_bg_classic, classic.buttonDrawable)
        assertEquals(R.drawable.widget_pill_bg_classic, classic.pillDrawable)
    }

    @Test
    fun allWidgetButtonPillAndScoreTextColorsMeetWcagAaContrastAgainstDrawableFills() {
        val resDir = resolveResDir()
        val suffixes = mapOf(
            AppColorScheme.NORDIC_INK to "nordic",
            AppColorScheme.EUCALYPTUS_STONE to "eucalyptus",
            AppColorScheme.CLASSIC to "classic",
        )

        for (scheme in AppColorScheme.entries) {
            val suffix = suffixes.getValue(scheme)
            val theme = WidgetThemeSpec.forScheme(scheme)

            val bgFill = parseSolidColorFromDrawable(resDir, "widget_background_$suffix")
            val btnFill = parseSolidColorFromDrawable(resDir, "widget_button_bg_$suffix")
            val pillFill = parseSolidColorFromDrawable(resDir, "widget_pill_bg_$suffix")

            val buttonRatio = contrastRatio(theme.buttonTextColor, btnFill)
            assertTrue(
                "$scheme button text contrast $buttonRatio < 4.5",
                buttonRatio >= 4.5,
            )

            val energyRatio = contrastRatio(theme.energyTextColor, pillFill)
            assertTrue(
                "$scheme energy pill text contrast $energyRatio < 4.5",
                energyRatio >= 4.5,
            )

            val doneRatio = contrastRatio(theme.doneTextColor, pillFill)
            assertTrue(
                "$scheme done pill text contrast $doneRatio < 4.5",
                doneRatio >= 4.5,
            )

            val scoreRatio = contrastRatio(theme.scoreTextColor, bgFill)
            assertTrue(
                "$scheme score text contrast $scoreRatio < 4.5",
                scoreRatio >= 4.5,
            )

            val secondaryRatio = contrastRatio(theme.secondaryTextColor, bgFill)
            assertTrue(
                "$scheme secondary text contrast $secondaryRatio < 4.5",
                secondaryRatio >= 4.5,
            )
        }
    }

    @Test
    fun widgetXmlAuditRemovesLegacyHexesAndSeparatesPillsFromPrimaryButtons() {
        val resDir = resolveResDir()
        val forbiddenHexes = listOf(
            "#1E1E2E",
            "#7C4DFF",
            "#6C5CE7",
            "#00E5FF",
            "#A5A5C7",
            "#B0B0C8",
            "#00B894",
        )

        val auditedXmlFiles = listOf(
            File(resDir, "layout/widget_focus.xml"),
            File(resDir, "layout/widget_next_action.xml"),
            File(resDir, "layout/widget_quick_capture.xml"),
            File(resDir, "drawable/widget_background.xml"),
            File(resDir, "drawable/widget_button_bg.xml"),
            File(resDir, "drawable/widget_pill_bg.xml"),
            File(resDir, "drawable/widget_background_nordic.xml"),
            File(resDir, "drawable/widget_background_eucalyptus.xml"),
            File(resDir, "drawable/widget_background_classic.xml"),
            File(resDir, "drawable/widget_button_bg_nordic.xml"),
            File(resDir, "drawable/widget_button_bg_eucalyptus.xml"),
            File(resDir, "drawable/widget_button_bg_classic.xml"),
            File(resDir, "drawable/widget_pill_bg_nordic.xml"),
            File(resDir, "drawable/widget_pill_bg_eucalyptus.xml"),
            File(resDir, "drawable/widget_pill_bg_classic.xml"),
        )

        for (file in auditedXmlFiles) {
            assertTrue("Missing widget XML file: ${file.path}", file.exists())
            val content = file.readText()
            for (hex in forbiddenHexes) {
                assertFalse(
                    "${file.name} must not contain legacy color $hex",
                    content.contains(hex, ignoreCase = true),
                )
            }
        }

        // Verify pill drawables specify 10dp radius and 1dp stroke
        for (pillName in listOf("widget_pill_bg", "widget_pill_bg_nordic", "widget_pill_bg_eucalyptus", "widget_pill_bg_classic")) {
            val pillContent = File(resDir, "drawable/$pillName.xml").readText()
            assertTrue("$pillName must specify 10dp corners", pillContent.contains("""android:radius="10dp""""))
            assertTrue("$pillName must specify 1dp stroke", pillContent.contains("""android:width="1dp""""))
        }

        // Verify widget_next_action.xml separates pill backgrounds from primary CTA
        val nextActionXml = File(resDir, "layout/widget_next_action.xml").readText()
        assertTrue(
            "widget_next_action.xml must define widget_complete_label id",
            nextActionXml.contains("""android:id="@+id/widget_complete_label""""),
        )
        val energyPillBlock = nextActionXml.substringAfter("widget_energy_pill").substringBefore("/>")
        assertTrue(
            "widget_energy_pill must use @drawable/widget_pill_bg",
            energyPillBlock.contains("@drawable/widget_pill_bg"),
        )
        assertFalse(
            "widget_energy_pill must not use @drawable/widget_button_bg",
            energyPillBlock.contains("@drawable/widget_button_bg"),
        )

        val completeBtnBlock = nextActionXml.substringAfter("widget_complete_button").substringBefore("widget_complete_label")
        assertTrue(
            "widget_complete_button must use @drawable/widget_pill_bg",
            completeBtnBlock.contains("@drawable/widget_pill_bg"),
        )
        assertFalse(
            "widget_complete_button must not use @drawable/widget_button_bg",
            completeBtnBlock.contains("@drawable/widget_button_bg"),
        )

        val startBtnBlock = nextActionXml.substringAfter("widget_next_start_button").substringBefore("widget_complete_button")
        assertTrue(
            "widget_next_start_button must keep @drawable/widget_button_bg",
            startBtnBlock.contains("@drawable/widget_button_bg"),
        )

        // Launcher background must remain untouched
        val launcherBg = File(resDir, "values/ic_launcher_background.xml").readText()
        assertTrue("ic_launcher_background.xml must remain untouched", launcherBg.contains("#5C5FA8"))
    }

    @Test
    fun widgetThemeSpecApplyHelpersTargetExpectedRemoteViewsIds() {
        for (scheme in AppColorScheme.entries) {
            val theme = WidgetThemeSpec.forScheme(scheme)
            val focusViews = mockk<RemoteViews>(relaxed = true)
            val nextActionViews = mockk<RemoteViews>(relaxed = true)
            val quickCaptureViews = mockk<RemoteViews>(relaxed = true)

            WidgetThemeSpec.applyToFocusWidget(focusViews, theme)
            verify {
                focusViews.setInt(R.id.widget_focus_container, "setBackgroundResource", theme.backgroundDrawable)
                focusViews.setTextColor(R.id.widget_task_score, theme.scoreTextColor)
                focusViews.setInt(R.id.widget_start_button, "setBackgroundResource", theme.buttonDrawable)
                focusViews.setTextColor(R.id.widget_start_button, theme.buttonTextColor)
            }

            WidgetThemeSpec.applyToNextActionWidget(nextActionViews, theme)
            verify {
                nextActionViews.setInt(R.id.widget_next_action_container, "setBackgroundResource", theme.backgroundDrawable)
                nextActionViews.setInt(R.id.widget_energy_pill, "setBackgroundResource", theme.pillDrawable)
                nextActionViews.setTextColor(R.id.widget_energy_pill, theme.energyTextColor)
                nextActionViews.setTextColor(R.id.widget_next_task_meta, theme.secondaryTextColor)
                nextActionViews.setInt(R.id.widget_next_start_button, "setBackgroundResource", theme.buttonDrawable)
                nextActionViews.setInt(R.id.widget_complete_button, "setBackgroundResource", theme.pillDrawable)
                nextActionViews.setTextColor(R.id.widget_complete_label, theme.doneTextColor)
            }

            WidgetThemeSpec.applyToQuickCaptureWidget(quickCaptureViews, theme)
            verify {
                quickCaptureViews.setInt(R.id.widget_quick_capture_button, "setBackgroundResource", theme.backgroundDrawable)
            }
        }
    }

    @Test
    fun quickCaptureWidgetProviderOnUpdateTriggersImmediateWorkerUpdate() {
        mockkStatic(PendingIntent::class)
        mockkObject(FocusWidgetUpdateWorker.Companion)
        try {
            every { PendingIntent.getActivity(any(), any(), any(), any()) } returns mockk(relaxed = true)
            every { FocusWidgetUpdateWorker.enqueueImmediateUpdate(any()) } just Runs

            val context = mockk<Context>(relaxed = true)
            every { context.packageName } returns "com.neuroflow.app"
            val appWidgetManager = mockk<AppWidgetManager>(relaxed = true)

            QuickCaptureWidgetProvider().onUpdate(context, appWidgetManager, intArrayOf(11))

            verify(exactly = 1) { appWidgetManager.updateAppWidget(11, any()) }
            verify(exactly = 1) { FocusWidgetUpdateWorker.enqueueImmediateUpdate(context) }
        } finally {
            unmockkObject(FocusWidgetUpdateWorker.Companion)
            unmockkStatic(PendingIntent::class)
        }
    }
}
