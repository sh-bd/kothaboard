package io.github.sh_bd.kothaboard

import android.app.Application
import io.github.sh_bd.kothaboard.core.CrashLog

class KothaboardApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog(this).install()
    }
}
