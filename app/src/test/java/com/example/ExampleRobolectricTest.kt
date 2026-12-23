package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.analytics.AdAnalyticsRepository
import com.example.analytics.GoogleAuthHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `repository and auth helper stay safe without initialized firebase`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    // Robolectric does not initialize FirebaseInitProvider by default or with missing config
    val repo = AdAnalyticsRepository(context)
    // Calling startup flows must never throw IllegalStateException
    val banner = repo.observeActiveBanner().first()
    if (!repo.isAvailable) {
      assertNull(banner)
    }
    val presence = repo.recordPresence("HUAWEI", "DN8245V-56", "2.13")
    assertTrue(presence.isSuccess)
    // Check helper never crashes
    GoogleAuthHelper.isFirebaseAvailable(context)
  }
}
