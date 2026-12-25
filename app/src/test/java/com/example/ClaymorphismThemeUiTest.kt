package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.UserPreferences
import com.example.ui.MainUiState
import com.example.ui.screens.TodayScreen
import com.example.ui.theme.ClayAmbientBackground
import com.example.ui.theme.ClayBottomDock
import com.example.ui.theme.ClayCard
import com.example.ui.theme.ClayCoral
import com.example.ui.theme.ClayDarkCanvas
import com.example.ui.theme.ClayDarkSurface
import com.example.ui.theme.ClayDockItem
import com.example.ui.theme.ClayDotBadge
import com.example.ui.theme.ClayHeroCard
import com.example.ui.theme.ClayInsetWell
import com.example.ui.theme.ClayLightCanvas
import com.example.ui.theme.ClayMint
import com.example.ui.theme.ClayPeach
import com.example.ui.theme.ClayPill
import com.example.ui.theme.ClayViolet
import com.example.ui.theme.ZehnYarTheme
import com.example.ui.theme.readableClayAccent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ClaymorphismThemeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `clay palette tokens match approved light and dark clay values`() {
        assertEquals(Color(0xFFF1EDFA), ClayLightCanvas)
        assertEquals(Color(0xFF7A68E2), ClayViolet)
        assertEquals(Color(0xFF3EC4B0), ClayMint)
        assertEquals(Color(0xFFF4A45E), ClayPeach)
        assertEquals(Color(0xFFE86B78), ClayCoral)
        assertEquals(Color(0xFF171524), ClayDarkCanvas)
        assertEquals(Color(0xFF242138), ClayDarkSurface)
    }

    @Test
    fun `dark clay surfaces expose bright readable local content color`() {
        var bgLum = 0f
        var cardLum = 0f
        var heroLum = 0f
        var wellLum = 0f
        var unselectedPillLum = 0f
        var selectedPillLum = 0f
        var accentLum = 0f

        composeRule.setContent {
            ZehnYarTheme(darkTheme = true, isRtl = true) {
                ClayAmbientBackground {
                    bgLum = LocalContentColor.current.luminance()
                    accentLum = readableClayAccent(ClayViolet).luminance()
                    ClayCard {
                        cardLum = LocalContentColor.current.luminance()
                        ClayInsetWell {
                            wellLum = LocalContentColor.current.luminance()
                        }
                        ClayPill(selected = false) {
                            unselectedPillLum = LocalContentColor.current.luminance()
                            Text("عادی")
                        }
                        ClayPill(selected = true, color = ClayViolet) {
                            selectedPillLum = LocalContentColor.current.luminance()
                            Text("فعال")
                        }
                    }
                    ClayHeroCard {
                        heroLum = LocalContentColor.current.luminance()
                        ClayDotBadge(color = ClayMint, size = 18.dp)
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue("Dark ClayAmbientBackground LocalContentColor luminance=$bgLum", bgLum > 0.70f)
        assertTrue("Dark ClayCard LocalContentColor luminance=$cardLum", cardLum > 0.70f)
        assertTrue("Dark ClayHeroCard LocalContentColor luminance=$heroLum", heroLum > 0.70f)
        assertTrue("Dark ClayInsetWell LocalContentColor luminance=$wellLum", wellLum > 0.70f)
        assertTrue("Dark unselected ClayPill LocalContentColor luminance=$unselectedPillLum", unselectedPillLum > 0.70f)
        assertTrue("Dark selected ClayPill LocalContentColor luminance=$selectedPillLum", selectedPillLum > 0.70f)
        assertTrue("Readable dark Clay accent luminance=$accentLum", accentLum > 0.30f)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp")
    fun `clay bottom dock and today screen render cleanly in light and dark rtl at 320dp 1_4 fontScale`() {
        val sampleState = MainUiState(
            prefs = UserPreferences(
                timeZoneId = "Asia/Tehran",
                currentEnergyLevel = EnergyLevel.MEDIUM
            ),
            tasks = listOf(
                TaskEntity(
                    id = 1L,
                    title = "مرور گزارش هفتگی و تنظیم برنامه فردا",
                    priority = TaskPriority.HIGH.name,
                    listType = TaskListType.PRIMARY_FOCUS.name
                )
            )
        )
        var darkMode by mutableStateOf(false)

        composeRule.setContent {
            ZehnYarTheme(darkTheme = darkMode, isRtl = true, fontScale = 1.4f) {
                ClayDockAndTodayPreview(sampleState = sampleState)
            }
        }

        // Verify Light Clay RTL at 320dp & 1.4f fontScale
        assertCompactDockAndTodayVisible("light")

        // Verify Dark Clay RTL at 320dp & 1.4f fontScale
        composeRule.runOnIdle { darkMode = true }
        assertCompactDockAndTodayVisible("dark")
    }

    @Composable
    private fun ClayDockAndTodayPreview(sampleState: MainUiState) {
        ClayAmbientBackground {
            Box(modifier = Modifier.fillMaxSize()) {
                TodayScreen(
                    uiState = sampleState,
                    onOpenAssistant = {},
                    onOpenInsights = {},
                    onOpenSettings = {},
                    onOpenQuickAddTask = {},
                    onSelectEnergy = {},
                    onRegeneratePlan = {},
                    onTogglePlanSlot = {},
                    onToggleTaskDone = {},
                    onPostponeOverdue = {},
                    onLogFocusMinutes = { _, _ -> },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 84.dp)
                )
                ClayBottomDock(
                    items = listOf(
                        ClayDockItem("امروز", Icons.Rounded.Today, true, "nav_tab_today") {},
                        ClayDockItem("کارها", Icons.Rounded.Checklist, false, "nav_tab_lists") {},
                        ClayDockItem("دستیار", Icons.Rounded.AutoAwesome, false, "nav_tab_assistant") {},
                        ClayDockItem("یادداشت", Icons.Rounded.EditNote, false, "nav_tab_notes") {}
                    ),
                    onFabClick = {},
                    fabContentDescription = "افزودن سریع",
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
        }
    }

    private fun assertCompactDockAndTodayVisible(modeLabel: String) {
        composeRule.waitForIdle()
        val dockBottom = composeRule.onNodeWithTag("nav_tab_today").getUnclippedBoundsInRoot().bottom
        val headerBottom = composeRule.onNodeWithTag("energy_chip_MEDIUM").getUnclippedBoundsInRoot().bottom
        assertTrue(
            "[$modeLabel] ClayBottomDock should sit below header/energy chips (dockBottom=$dockBottom, headerBottom=$headerBottom)",
            dockBottom > headerBottom
        )
        listOf("nav_tab_today", "nav_tab_lists", "nav_tab_assistant", "nav_tab_notes", "main_fab_quick_add")
            .forEach { tag ->
                composeRule.onNodeWithTag(tag).assertIsDisplayed()
            }
        listOf("امروز", "کارها", "دستیار", "یادداشت").forEach { label ->
            composeRule.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
        }
        composeRule.onNodeWithTag("energy_chip_MEDIUM").assertIsDisplayed()
    }
}
