package com.example.core.ai.agent

import com.example.core.ai.AiProviderRouter
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences

/**
 * Handles conversational continuity, empathy, ADHD-friendly encouragement, and natural Persian framing
 * without creating phantom tasks on pure chat turns.
 */
class ConversationAgent(
    private val aiRouter: AiProviderRouter
) {
    suspend fun respond(
        userMessage: String,
        prefs: UserPreferences
    ): AgentTurnOutcome {
        val lower = userMessage.trim().lowercase()
        val offlineGreetingReply = when {
            "خسته" in lower || "کلافه" in lower || "استرس" in lower ->
                "کاملاً درکت می‌کنم؛ وقتی ذهن شلوغه، حتی شروع یک کار کوچک هم سخت به نظر می‌رسه. الان لازم نیست به همه کارها فکر کنی—هر وقت آماده بودی فقط یک کار کوچیک رو بگو تا برات منظمش کنم."
            "ممنون" in lower || "مرسی" in lower || "دستت درد" in lower ->
                "خواهش می‌کنم! همیشه کنارتم تا ذهنت آرام‌تر و کارهایت منظم‌تر پیش بروند."
            "چطوری" in lower || "کمک" in lower || "کی هستی" in lower ->
                "من ذهن‌یار هستم؛ می‌توانی کارها و قرارهایت را محاوره‌ای بنویسی، اهداف بزرگ را با هم به قدم‌های کوچک بشکنیم، یا برنامه امروزت را متناسب با سطح انرژیت بچینم."
            else ->
                "سلام! خوشحالم اینجایی. هر کاری در ذهنت هست—از یک یادآوری ساده تا برنامه‌ریزی یک هدف بزرگ—بهم بگو تا با هم مرتبش کنیم."
        }

        // For pure offline or when user sends a short pure greeting, keep zero phantom tools
        if (prefs.activeProvider == AiProviderId.OFFLINE_NLP) {
            return AgentTurnOutcome(
                state = AgentExecutionState.SUCCEEDED,
                intent = UserIntentType.PURE_CONVERSATION,
                replyFa = offlineGreetingReply,
                providerName = "دستیار گفتگوی ذهن‌یار",
                isOfflineFallback = true
            )
        }

        val routed = runCatching { aiRouter.sendTurn(userMessage, prefs) }.getOrNull()
        val reply = routed?.result?.structured?.assistantReplyFa?.takeIf { it.isNotBlank() }
            ?: offlineGreetingReply
        val providerLabel = routed?.let { "${it.result.providerId.displayNameFa} (${it.result.modelId})" }
            ?: "دستیار گفتگوی ذهن‌یار"
        return AgentTurnOutcome(
            state = AgentExecutionState.SUCCEEDED,
            intent = UserIntentType.PURE_CONVERSATION,
            replyFa = reply,
            providerName = providerLabel,
            isOfflineFallback = routed?.result?.providerId == AiProviderId.OFFLINE_NLP
        )
    }
}
