package com.safesphere.app

import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ApplicationProvider
import android.os.ParcelFileDescriptor.AutoCloseInputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

class NetworkTest {
    private fun radio(enable: Boolean) {
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        fun shell(command: String) = AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
        if (enable) {
            shell("cmd connectivity airplane-mode disable")
            shell("svc wifi enable")
            shell("svc data enable")
        } else {
            shell("cmd connectivity airplane-mode enable")
            // Android can remember Wi-Fi enabled in airplane mode.
            shell("svc wifi disable")
            shell("svc data disable")
        }
    }
    @Test fun reconnectRestartsWorkManager() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("offline")=="true")
        check(Build.HARDWARE.startsWith("ranchu") || Build.HARDWARE.startsWith("goldfish"))
        val app=ApplicationProvider.getApplicationContext<Sphere>()
        check(!BuildConfig.DIRECT_SMS && !app.firebase && app.store.owner==null && BuildConfig.API_URL=="http://10.0.2.2:8080/")
        val id=UUID.randomUUID().toString()
        app.serial.withLock {
            val tokens=app.api.register(mapOf("name" to "Queue test","email" to "$id@example.org","password" to UUID.randomUUID().toString())).runCall()
            app.store.login(tokens)
        }
        try {
            radio(false)
            withTimeout(15000) { while (app.online()) delay(100) }
            app.newEvent(id)
            withTimeout(25000) { while (app.store.event(id)?.error==null) delay(100) }
            assertEquals("PENDING",Vault(app).event(id)?.state)
        } finally { radio(true) }
        withTimeout(60000) { while (app.store.event(id)?.state!="SUBMITTED") delay(500) }
        app.serial.withLock {
            assertEquals(1,app.api.history().runCall().size)
            app.resolve(id)
            app.api.logout().runCall()
            app.store.login(null)
        }
    }
}
