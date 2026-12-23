package com.safesphere.app

import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import java.security.KeyStore
import javax.crypto.Cipher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.Test
import com.google.gson.Gson

class MigrationTest {
    @Test fun legacyEncryptedQueueAndOfflineClose() = runBlocking {
        val app=ApplicationProvider.getApplicationContext<Sphere>()
        check(!BuildConfig.DIRECT_SMS && !app.firebase && app.store.owner==null && BuildConfig.API_URL=="http://10.0.2.2:8080/")
        app.serial.withLock {
            val id=UUID.randomUUID().toString()
            val auth=app.api.register(mapOf("name" to "QA","email" to "$id@example.org","password" to UUID.randomUUID().toString())).runCall()
            app.store.login(auth)
            app.store.login(null)
            val key=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey("safe-v1",null)
            val name="data-${auth.profile.id}"
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE,key)
            cipher.updateAAD(name.toByteArray())
            val data=Gson().toJson(State(events=listOf(Event(id)))).toByteArray()
            val payload=Base64.encodeToString(cipher.iv+cipher.doFinal(data),Base64.NO_WRAP)
            check(app.getSharedPreferences("safety-v1",0).edit().putString(name,payload).commit())
            val store=app.store
            store.login(auth)
            check(store.event(id)?.state=="PENDING")
            check(store.queue.load(auth.profile.id).single().id==id)
            check(Vault(app).state.value.events.single().id==id)
            app.resolve(id)
            check(app.api.history().runCall().single().state=="RESOLVED")
            check(app.api.alert(id).runCall().attempts.isEmpty())
            app.api.logout().runCall()
            store.login(null)
        }
    }
}
