package com.safesphere.app

import android.os.Build
import android.os.ParcelFileDescriptor.AutoCloseInputStream
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.util.UUID

/** Two separate emulator processes. The ciphertext must actually cross GATT. */
class RadioDrill {
    @Test fun transfer() = runBlocking {
        val role=InstrumentationRegistry.getArguments().getString("role")
        assumeTrue(role!=null)
        val app=ApplicationProvider.getApplicationContext<Sphere>()
        check(Build.HARDWARE in listOf("ranchu","goldfish") && !BuildConfig.DIRECT_SMS &&
            !app.firebase && BuildConfig.API_URL=="http://10.0.2.2:8080/")
        val auto=InstrumentationRegistry.getInstrumentation().uiAutomation
        fun shell(cmd: String)=AutoCloseInputStream(auto.executeShellCommand(cmd)).use { it.readBytes() }
        fun network(enable: Boolean) {
            val action=if(enable) "enable" else "disable"
            shell("svc data $action")
            shell("svc wifi $action")
        }
        suspend fun waitFor(seconds: Int,what: String,block: ()->Boolean) {
            val ok=withTimeoutOrNull(1000L*seconds) { while(!block()) delay(250); true }
            check(ok==true) { "$what timed out. Radio ${app.relay.status()}" }
        }
        val store=app.store
        check(store.owner==null)
        app.relay.permissions.forEach { auto.grantRuntimePermission(app.packageName,it) }
        val id=UUID.randomUUID().toString()
        store.login(app.api.register(mapOf("name" to "QA","email" to "$id@example.org","password" to UUID.randomUUID().toString())).runCall())
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                app.serial.withLock { app.relay.enable() }
                waitFor(15,"Advertising") { app.relay.status()=="Listening" }
                if(role=="gateway") {
                    waitFor(90,"Incoming GATT") { app.relay.receipt!=null }
                    val received=checkNotNull(app.relay.receipt)
                    waitFor(20,"Gateway upload") { store.queue.packet(store.owner!!,received)?.state=="ACKNOWLEDGED" }
                    check(app.api.receipt(received).runCall().ackAt!=null)
                    check(app.api.history().runCall().isEmpty())
                    delay(3000)
                } else {
                    network(false)
                    waitFor(12,"No network") { !app.online() }
                    app.newEvent(id)
                    app.pump()
                    waitFor(50,"Peer storage") {
                        store.event(id)!!.log.any { entry -> entry.entry.startsWith("Bluetooth peer reports") }
                    }
                    check(!app.online() && store.event(id)!!.detail==null)
                    app.serial.withLock {
                        delay(3500)
                        network(true)
                        waitFor(15,"Reconnect") { app.online() }
                        delay(2200)
                        val receipt=app.api.receipt(id).runCall()
                        check(receipt.hops==1 && receipt.ackAt!=null)
                        check(app.api.history().runCall().single().id==id)
                        app.resolve(id)
                    }
                }
            } finally {
                if(role=="origin") network(true)
                app.serial.withLock { runCatching { app.api.logout().runCall() }; store.login(null) }
            }
        }
        Unit
    }
}
