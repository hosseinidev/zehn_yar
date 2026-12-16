package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.FirebaseAiProvider
import com.example.core.data.db.AppDatabase
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4GeminiFallbackTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `FirebaseAiProvider builds loop-free bidirectional failover chains`() {
        // Primary = gemini-4-hydrogen, failover ON -> [hydrogen, flash-lite]
        assertEquals(
            listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite"),
            FirebaseAiProvider.buildFirebaseModelChain("gemini-4-hydrogen", autoFailoverEnabled = true, requireAudio = true)
        )

        // Primary = gemini-3.5-flash-lite, failover ON -> [flash-lite, hydrogen] (bidirectional!)
        assertEquals(
            listOf("gemini-3.5-flash-lite", "gemini-4-hydrogen"),
            FirebaseAiProvider.buildFirebaseModelChain("gemini-3.5-flash-lite", autoFailoverEnabled = true, requireAudio = true)
        )

        // Auto-failover OFF -> strict single-model execution, zero fallback
        assertEquals(
            listOf("gemini-4-hydrogen"),
            FirebaseAiProvider.buildFirebaseModelChain("gemini-4-hydrogen", autoFailoverEnabled = false, requireAudio = true)
        )
        assertEquals(
            listOf("gemini-3.5-flash-lite"),
            FirebaseAiProvider.buildFirebaseModelChain("gemini-3.5-flash-lite", autoFailoverEnabled = false, requireAudio = false)
        )

        // Distinct non-duplicated chain for other models
        val otherChain = FirebaseAiProvider.buildFirebaseModelChain("gemini-3.8-flash", autoFailoverEnabled = true, requireAudio = true)
        assertEquals(listOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-4-hydrogen"), otherChain)
        assertEquals(otherChain.distinct().size, otherChain.size)
    }

    @Test
    fun `AiProviderRouter stops strictly when autoFailoverEnabled is false and routes offline when disconnected`() = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val router = AiProviderRouter(context, ZehnYarRepository(db, UserPreferencesRepository(context, "fb_u1"), ownerId = "fb_u1"))

            // Simulate online network with missing key on GEMINI_DIRECT + autoFailoverEnabled = false -> throws instead of falling back
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork
            if (network != null) {
                val netCaps = ShadowNetworkCapabilities.newInstance()
                Shadows.shadowOf(netCaps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                Shadows.shadowOf(cm).setNetworkCapabilities(network, netCaps)
            }

            val strictDirectNoKey = UserPreferences(
                activeProvider = AiProviderId.GEMINI_DIRECT,
                geminiDirectEnabled = true,
                geminiDirectApiKey = "",
                firebaseGeminiEnabled = true,
                autoFailoverEnabled = false
            )
            var thrown: Throwable? = null
            try {
                router.sendTurn("سلام", strictDirectNoKey)
            } catch (t: Throwable) {
                thrown = t
            }
            assertNotNull("Expected failure when active provider is incomplete and autoFailover=false", thrown)

            // When network is disconnected, router cleanly uses offline Persian NLP engine
            Shadows.shadowOf(cm).setDefaultNetworkActive(false)
            Shadows.shadowOf(cm).setActiveNetworkInfo(null)
            if (network != null) {
                val offlineCaps = ShadowNetworkCapabilities.newInstance()
                Shadows.shadowOf(cm).setNetworkCapabilities(network, offlineCaps)
            }
            val offlineRouted = router.sendTurn(
                "فردا ساعت ۸ به علی زنگ بزن",
                UserPreferences(activeProvider = AiProviderId.FIREBASE_GEMINI, autoFailoverEnabled = false)
            )
            assertEquals(AiProviderId.OFFLINE_NLP, offlineRouted.result.providerId)
            assertEquals("persian-offline-parser-v2", offlineRouted.result.actualResponderModelId)
            assertTrue(offlineRouted.result.structured.toolCalls.isNotEmpty())
        } finally {
            db.close()
        }
    }
}
