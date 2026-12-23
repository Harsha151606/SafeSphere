package com.safesphere.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Only on a disposable emulator against a local test database with Firebase disabled. */
@RunWith(AndroidJUnit4::class)
class LiveTest {
    @Test fun roundTripAndQueue() = runBlocking {
        val app=ApplicationProvider.getApplicationContext<Sphere>()
        check(!BuildConfig.DIRECT_SMS && !app.firebase && BuildConfig.API_URL=="http://10.0.2.2:8080/")
        val api=app.api
        val vault=app.store
        val id=UUID.randomUUID().toString()
        app.serial.withLock {
            check(vault.owner==null) { "Use an empty emulator" }
            val t=api.register(mapOf("name" to "Simulated","email" to "$id@example.org","password" to UUID.randomUUID().toString())).runCall()
            vault.login(t)
            assertEquals(t.profile,api.me().runCall())
            assertNull(app.position())
            assertNotNull(SmsAlertSender.blocked(app,true))
            val c=api.add(ContactInput("Simulation","+12025550100",1,null,false)).runCall()
            val contact=api.edit(c.id,ContactInput("Synthetic",c.phone,2,null,false)).runCall()
            assertEquals("Synthetic",contact.name)
            api.changeRule(Rule(45)).runCall()
            app.refresh()
            assertEquals(45,vault.state.value.interval)
            app.arm(2,60)
            assertEquals(60,api.timers().runCall().single().graceSeconds)
            assertEquals("ON SERVER",vault.state.value.timer?.sync)
            app.cancel("SAFE")
            assertNull(vault.state.value.timer)
            app.newEvent(id)
            val restored=Vault(app)
            val row=restored.queue.load(t.profile.id).single()
            assertFalse(String(row.sealedEvent).contains(c.phone))
            assertEquals(id,row.id)
            assertFalse(row.serverAccepted)
            assertEquals("PENDING",restored.event(id)?.state)
            assertEquals(1,restored.state.value.people.size)
            assertNull(restored.session.value?.recovery)
            assertFalse(app.getSharedPreferences("safety-v1",0).all.values.toString().contains(t.access))
        }
        app.pump()
        app.serial.withLock {
            val event=vault.event(id)!!
            assertEquals("SUBMITTED",event.state)
            assertTrue(vault.queue.load(vault.owner!!).single().serverAccepted)
            assertEquals("UNPAIRED",event.detail!!.attempts.single().status)
            assertTrue(event.texts.isEmpty())
            app.route(id)
            assertEquals(1,api.history().runCall().size)
            app.resolve(id)
            assertEquals("RESOLVED",api.alert(id).runCall().alert.state)
            api.delete(event.targets.first().id).runCall()
            assertTrue(api.contacts().runCall().isEmpty())
            api.logout().runCall()
            vault.login(null)
        }
    }
}
