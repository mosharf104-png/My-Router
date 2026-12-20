package com.example.router

import android.app.Application
import androidx.lifecycle.AndroidViewModel

/**
 * Holds the single persistent RouterManager and HuaweiSessionEngine across configuration
 * changes (e.g., screen rotation) so the authenticated WebView session is never destroyed
 * by Activity recreation. Cleaned up only when the ViewModel is permanently cleared.
 */
class RouterAppViewModel(application: Application) : AndroidViewModel(application) {
    val routerManager: RouterManager = RouterManager(application.applicationContext)
    val sessionEngine: HuaweiSessionEngine = HuaweiSessionEngine(application.applicationContext, routerManager)

    override fun onCleared() {
        sessionEngine.dispose()
        routerManager.dispose()
        super.onCleared()
    }
}
