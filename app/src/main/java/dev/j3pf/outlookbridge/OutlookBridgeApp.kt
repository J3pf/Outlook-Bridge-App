package dev.j3pf.outlookbridge

import android.app.Application
import dev.j3pf.outlookbridge.di.AppContainer

class OutlookBridgeApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
