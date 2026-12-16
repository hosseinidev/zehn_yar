package com.example

import com.example.core.ai.agent.PlanningOutcome
import com.example.core.ai.agent.TaskPlanningAgent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase41PlannerMinutePreservationTest {

    private val agent = TaskPlanningAgent()

    @Test
    fun `numeric clock minutes and 20-minute daily budget are preserved accurately in DraftReady`() {
        val outcome = agent.planOrClarify(
            userMessage = "۵ روز فرصت دارم، روزی ۲۰ دقیقه از ساعت ۸:۱۵ برای امتحان ریاضی بخونم",
            priorClarification = null
        )
        assertTrue("Expected DraftReady, got $outcome", outcome is PlanningOutcome.DraftReady)
        val plan = (outcome as PlanningOutcome.DraftReady).plan
        assertTrue(plan.steps.isNotEmpty())

        plan.steps.forEach { step ->
            assertEquals("hour24 must preserve 8", 8, step.hour24)
            assertEquals("minute must preserve 15 instead of truncating to 00", 15, step.minute)
            assertTrue("estimatedMinutes (${step.estimatedMinutes}) must stay 20", step.estimatedMinutes == 20)
            assertTrue(step.createReminder)
        }
    }

    @Test
    fun `colloquial Persian time and Persian word duration preserve 20_15 and 20 minutes`() {
        val outcome = agent.planOrClarify(
            userMessage = "سه روز فرصت دارم، روزی بیست دقیقه از ساعت هشت و ربع عصر برای پروژه کار کنم",
            priorClarification = null
        )
        assertTrue("Expected DraftReady with word-number horizon & duration, got $outcome", outcome is PlanningOutcome.DraftReady)
        val plan = (outcome as PlanningOutcome.DraftReady).plan
        assertTrue(plan.goalSummaryFa.contains("۳"))
        plan.steps.forEach { step ->
            assertEquals("۸ و ربع عصر must resolve to 20", 20, step.hour24)
            assertEquals("ربع must resolve to 15 minutes", 15, step.minute)
            assertEquals(20, step.estimatedMinutes)
        }
    }

    @Test
    fun `broad goal without days or daily budget still asks clarification before creating draft`() {
        val outcome = agent.planOrClarify(
            userMessage = "می‌خواهم برای امتحان آماده شوم",
            priorClarification = null
        )
        assertTrue(outcome is PlanningOutcome.AskClarification)
    }
}
