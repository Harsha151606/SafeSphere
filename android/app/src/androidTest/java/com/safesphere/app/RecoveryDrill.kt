package com.safesphere.app

import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.util.UUID

/** Each phase runs in a separate process on disposable emulator 5554. */
class RecoveryDrill {
    @Test fun phase() = runBlocking {
        val phase=InstrumentationRegistry.getArguments().getString("phase")
        assumeTrue(phase!=null)
        val app=ApplicationProvider.getApplicationContext<Sphere>()
        val store=app.store
        check(Build.HARDWARE in listOf("ranchu","goldfish") && BuildConfig.DEBUG &&
            !app.firebase && BuildConfig.API_URL=="http://10.0.2.2:8080/")
        val prefs=app.getSharedPreferences("drill",0)
        val id=prefs.getString("id","")!!
        when(phase) {
            "prepare","sms" -> {
                check(store.owner==null)
                val uuid=UUID.randomUUID().toString()
                val form=mapOf("name" to "QA","email" to "$uuid@example.org","password" to UUID.randomUUID().toString())
                app.api.register(form).runCall()
                store.login(app.api.login(form).runCall())
                check(prefs.edit().putString("id",uuid).commit())
                if(phase=="sms") {
                    check(BuildConfig.DIRECT_SMS)
                    val contact=app.api.add(ContactInput("Emulator","+15555215556",1,null,false)).runCall()
                    store.change { it.copy(people=listOf(contact),autoSms=true) }
                    check(SmsAlertSender.blocked(app,true)==null)
                    app.newEvent(uuid)
                    withTimeout(35000) {
                        while(store.event(uuid)?.texts?.firstOrNull()?.state !in listOf("SENT","DELIVERED","REPORT_UNKNOWN")) delay(200)
                    }
                    check(store.event(uuid)!!.texts.size==1)
                    val end=withTimeoutOrNull(7000) {
                        while(store.event(uuid)!!.texts.single().state=="SENT") delay(200)
                        store.event(uuid)!!.texts.single().state
                    } ?: "SENT"
                    InstrumentationRegistry.getInstrumentation().sendStatus(2,android.os.Bundle().apply { putString("stream","SMS status $end") })
                    app.serial.withLock { app.resolve(uuid); app.api.logout().runCall(); store.login(null) }
                }
            }
            "save" -> {
                check(!app.online() && id.isNotEmpty())
                app.newEvent(id)
                withTimeout(12000) { while(store.event(id)!!.retries==0) delay(100) }
                check(store.queue.load(store.owner!!).single().state=="PENDING")
            }
            "restore" -> {
                check(!app.online() && store.event(id)?.state=="PENDING")
                check(store.event(id)!!.retries>0)
            }
            "verify" -> {
                withTimeout(55000) { while(store.event(id)?.state!="SUBMITTED") delay(200) }
                app.serial.withLock {
                    check(app.api.history().runCall().single().id==id)
                    check(store.queue.load(store.owner!!).single().serverAccepted)
                    app.resolve(id)
                    app.api.logout().runCall()
                    store.login(null)
                }
            }
            else -> error("Unknown phase")
        }
        Unit
    }
}
