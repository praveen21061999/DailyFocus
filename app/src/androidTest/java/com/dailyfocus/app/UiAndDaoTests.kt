package com.dailyfocus.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dailyfocus.app.data.db.*
import com.dailyfocus.app.data.settings.Appearance
import com.dailyfocus.app.data.settings.ThemeMode
import com.dailyfocus.app.ui.components.DonutChart
import com.dailyfocus.app.ui.components.DonutSlice
import com.dailyfocus.app.ui.components.StatusChip
import com.dailyfocus.app.ui.components.Stepper
import com.dailyfocus.app.ui.theme.DailyFocusTheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ComponentUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun statusIsShownAsTextNotOnlyColor() {
        compose.setContent { DailyFocusTheme(Appearance()) { StatusChip(TaskStatus.COMPLETED) } }
        compose.onNodeWithText("Done ✓").assertIsDisplayed()
    }

    @Test fun darkThemeRendersChart() {
        compose.setContent {
            DailyFocusTheme(Appearance(themeMode = ThemeMode.DARK)) {
                DonutChart(listOf(DonutSlice("P", "Productive", 60_000, Color.Green), DonutSlice("I", "Idle", 30_000, Color.Red)), "67%", "productive")
            }
        }
        compose.onNodeWithText("67%").assertIsDisplayed()
    }

    @Test fun stepperIsAccessible() {
        compose.setContent {
            DailyFocusTheme(Appearance()) {
                var v by remember { mutableIntStateOf(25) }
                Stepper("Focus", v, { v = it }, step = 5, suffix = " min")
            }
        }
        compose.onNodeWithContentDescription("Increase Focus").performClick()
        compose.onNodeWithText("30 min").assertIsDisplayed()
    }
}

@RunWith(AndroidJUnit4::class)
class DaoTest {
    @Test fun recurringOccurrenceUniqueness() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
        db.classifications().upsertAll(DefaultClassifications.all(0))
        val t = TaskEntity(name = "Read", date = "2026-01-01", classificationId = SystemClassIds.PERSONAL, sourceKey = "rule:x")
        assertEquals(true, db.tasks().insertIgnore(t) != -1L)
        assertEquals(-1L, db.tasks().insertIgnore(t.copy(id = newId())))
        assertEquals(1, db.tasks().getByDate("2026-01-01").size)
        db.close()
    }
}
