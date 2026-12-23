package com.example.router

import android.app.Application
import androidx.lifecycle.AndroidViewModel

import com.example.analytics.AdAnalyticsRepository

/**
 * Holds the single persistent RouterManager, HuaweiSessionEngine, and AdAnalyticsRepository
 * across configuration changes (e.g., screen rotation) so sessions survive Activity recreation.
 */
class RouterAppViewModel(application: Application) : AndroidViewModel(application) {
    val routerManager: RouterManager = RouterManager(application.applicationContext)
    val sessionEngine: HuaweiSessionEngine = HuaweiSessionEngine(application.applicationContext, routerManager)
    val adAnalyticsRepository: AdAnalyticsRepository = AdAnalyticsRepository(application.applicationContext)

    override fun onCleared() {
        sessionEngine.dispose()
        routerManager.dispose()
        super.onCleared()
    }
}
