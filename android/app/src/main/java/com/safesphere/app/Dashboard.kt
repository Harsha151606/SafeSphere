package com.safesphere.app

import android.Manifest
import android.app.Application
import android.content.*
import android.net.Uri
import android.os.*
import android.view.WindowManager
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock

@dagger.hilt.android.lifecycle.HiltViewModel
class Dashboard @javax.inject.Inject constructor(application: Application, private val activation: Activation) : AndroidViewModel(application) {
    val app=application as Sphere
    val store=app.store
    val api=app.api
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")
    var code by mutableStateOf("")
    var codeLabel by mutableStateOf("")
    var detail by mutableStateOf<Detail?>(null)
    var point by mutableStateOf<Point?>(null)
    var online by mutableStateOf(app.online())
    var battery by mutableIntStateOf(app.battery())
    var now by mutableLongStateOf(System.currentTimeMillis())
    var signIn by mutableStateOf(false)
    private fun reveal(title: String, value: String) { codeLabel=title; code=value }
    fun task(done: String = "", block: suspend () -> Unit) {
        if (busy) { message="Please wait for the previous change"; return }
        busy=true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { app.serial.withLock { block() } }
                if (done.isNotEmpty()) message=done
            } catch (x: Exception) {
                message=problem(x)
                if (x is ApiError && x.status==401 && store.owner!=null) signIn=true
            } finally { busy=false }
        }
    }
    fun refresh() {
        if (store.owner==null || busy) return
        app.schedule()
        if (app.online()) task { app.refresh() }
    }
    fun gps() {
        viewModelScope.launch {
            point=app.position()
            if (point==null) message="No location fix. Check permission and location services."
        }
    }
    fun auth(mode: String,email: String,password: String,name: String,reset: String) = task {
        val form=mapOf("email" to email.trim(),"password" to password)
        if (mode=="Reset") {
            val recovery=api.reset(form+("code" to reset.trim())).runCall()
            reveal("Password changed. Save your new recovery key before signing in.",recovery.code)
        } else {
            val t=if (mode=="Register") api.register(form+("name" to name.trim())).runCall() else api.login(form).runCall()
            if (store.owner!=null && store.owner!=t.profile.id) error("Sign back into the same account")
            store.login(t)
            signIn=false
            t.recovery?.let { reveal("Save this recovery key privately. It is shown once and is required for password reset.",it) }
            app.schedule()
            app.refresh()
        }
    }
    fun logout()=task {
        require(store.state.value.timer==null && store.state.value.events.none { it.active || it.closing }) {
            "Close your active timer and SOS alerts before signing out"
        }
        try { api.logout().runCall() } catch (x: ApiError) { if(x.status!=401) throw x }
        if (app.firebase) com.google.firebase.messaging.FirebaseMessaging.getInstance().isAutoInitEnabled=false
        store.change { it.copy(push=false,autoSms=false,shareLocation=false,relay=null) }
        app.relay.stop()
        store.login(null)
        detail=null; point=null; signIn=false
    }
    fun preference(change: (State)->State) {
        app.scope.launch { store.change(change) }
    }
    fun sharing(allow: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                store.change { s -> s.copy(shareLocation=allow,
                    events=if(allow) s.events else s.events.map { it.copy(point=null) }) }
            }
            if(allow) gps() else point=null
        }
    }
    fun sos(open: (String)->Unit) {
        if (!activation.begin()) return
        app.scope.launch {
            try {
                val id=app.newEvent()
                withContext(Dispatchers.Main) { open(id) }
                app.pump()
            } catch(x: Exception) { message=problem(x) }
            finally { activation.end() }
        }
    }
    suspend fun monitor() {
        while(true) {
            delay(30000)
            val user=store.owner ?: continue
            if(!store.state.value.shareLocation || !app.online() ||
                store.state.value.events.none { it.active && it.detail!=null }) continue
            val fix=app.position() ?: continue
            withContext(Dispatchers.IO) {
                app.serial.withLock {
                    if(store.owner!=user || !store.state.value.shareLocation) return@withLock
                    point=fix
                    store.state.value.events.filter { it.active && it.detail!=null }.forEach { alert ->
                        try {
                            val result=api.locate(alert.id,fix).runCall()
                            store.update(alert.id) { it.copy(detail=result,point=fix) }
                        } catch (x: ApiError) {
                            if(x.status==409) app.schedule()
                        } catch (_: java.io.IOException) { app.schedule(true) }
                    }
                }
            }
        }
    }
    fun inspect(id: String) {
        if (!app.online()) return
        task {
            val d=api.alert(id).runCall()
            detail=d
            store.update(id) { it.copy(detail=d,error=null) }
        }
    }
    fun compose(context: Context,event: Event,c: ContactResponse) {
        val text=TextAttempt(c.id)
        val intent=Intent(Intent.ACTION_SENDTO,Uri.fromParts("smsto",c.phone,null))
            .putExtra("sms_body",(if(store.state.value.shareLocation) event else event.copy(point=null)).message(text.code))
        try {
            context.startActivity(intent)
            app.scope.launch {
                store.update(event.id) { it.text(text.advance("COMPOSER_OPENED")) }
                app.schedule()
            }
        } catch (_: ActivityNotFoundException) { message="No SMS app installed" }
    }
    fun pair()=task { reveal("Share this single-use code with someone who wants to add you. Expires in ten minutes.",api.pair().runCall().code) }
    fun acknowledge(code: String)=task("Acknowledgement recorded") { api.smsAck(Code(code.trim())).runCall() }
}


class Activation @javax.inject.Inject constructor() {
    private val running=java.util.concurrent.atomic.AtomicBoolean()
    private var last=-5000L
    @Synchronized fun begin(now: Long=android.os.SystemClock.elapsedRealtime()): Boolean {
        if (now-last<3000 || !running.compareAndSet(false,true)) return false
        last=now
        return true
    }
    fun end() { running.set(false) }
}
