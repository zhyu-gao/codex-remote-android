package com.codex.remote

import android.app.Application
import com.codex.remote.net.AuthRepo
import com.codex.remote.net.RemoteBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class AppContainer(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val auth = AuthRepo(app)
    val bridge = RemoteBridge(auth, appScope, app)
}

class App : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
