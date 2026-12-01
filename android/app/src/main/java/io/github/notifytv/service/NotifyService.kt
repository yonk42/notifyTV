package io.github.notifytv.service

import android.content.Context
import androidx.lifecycle.LifecycleService

/** Foreground service keeping the server alive. */
class NotifyService : LifecycleService() {
    companion object {
        /** Idempotent; safe to call from the UI and from BootReceiver. */
        fun start(context: Context): Unit = TODO("backend agent")
    }
}
