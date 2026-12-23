package com.safesphere.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

class EvidenceTest {
    @Test fun simulatedGpsAndSmsResults() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("evidence")=="true")
        check(Build.HARDWARE.startsWith("ranchu") || Build.HARDWARE.startsWith("goldfish"))
        val app=ApplicationProvider.getApplicationContext<Sphere>()
        check(!app.firebase && !BuildConfig.DIRECT_SMS && app.store.owner==null && BuildConfig.API_URL=="http://10.0.2.2:8080/")
        val auto=InstrumentationRegistry.getInstrumentation().uiAutomation
        app.serial.withLock {
            val id=UUID.randomUUID().toString()
            val t=app.api.register(mapOf("name" to "Simulation","email" to "$id@example.org","password" to UUID.randomUUID().toString())).runCall()
            app.store.login(t)
            try {
                auto.grantRuntimePermission(app.packageName,Manifest.permission.ACCESS_COARSE_LOCATION)
                auto.grantRuntimePermission(app.packageName,Manifest.permission.ACCESS_FINE_LOCATION)
                androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use {
                    app.store.change { s -> s.copy(shareLocation=true) }
                    val point=app.position() ?: app.position()
                    assertNotNull("Inject a test position on this Google APIs emulator",point)
                    assertEquals(37.422,point!!.latitude,0.03)
                    val c=app.api.add(ContactInput("Test","+12025550101",1,null,false)).runCall()
                    val text=TextAttempt(c.id,state="ACCEPTED")
                    val event=Event(id=id,point=point,texts=listOf(text),targets=listOf(c))
                    app.store.change { s -> s.put(event) }
                    // No SmsManager invocation. Explicit test broadcasts supply synthetic result codes.
                    suspend fun report(kind:String,result:Int,expect:String) {
                        val intent=Intent(app,SmsReport::class.java).apply {
                            data=Uri.parse("safesphere://report/${t.profile.id}/$id/${text.hash()}/$kind")
                            putExtra("attemptCode",text.code)
                        }
                        app.sendOrderedBroadcast(intent,null,null,null,result,null,null)
                        withTimeout(5000) { while(app.store.event(id)!!.texts.first().state!=expect) delay(100) }
                    }
                    report("sent",Activity.RESULT_OK,"SENT")
                    report("delivery",Activity.RESULT_OK,"REPORT_UNKNOWN")
                    report("sent",SmsManager.RESULT_ERROR_NO_SERVICE,"FAILED")
                    app.route(id)
                    val detail=app.api.alert(id).runCall()
                    assertEquals("SUBMITTED",detail.alert.state)
                    assertEquals("FAILED",detail.attempts.last().status)
                    assertEquals(point.latitude,detail.location!!.latitude,0.00001)
                    app.api.smsAck(Code(text.code)).runCall()
                    assertEquals("ACKNOWLEDGED",app.api.alert(id).runCall().alert.state)
                    app.resolve(id)
                }
            } finally {
                app.api.logout().runCall()
                app.store.login(null)
            }
        }
    }
}
