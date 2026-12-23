package com.safesphere.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.google.gson.Gson
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow

/** Atomic, encrypted snapshots. The user's ID is part of the authenticated data. */
class Vault(context: Context) {
    private val preferences = context.getSharedPreferences("safety-v1", Context.MODE_PRIVATE)
    private val db=EmergencyDatabase.open(context)
    val queue=db.queue()
    @android.annotation.SuppressLint("UseKtx") // Confirm that synchronous persistence succeeded.
    private fun deviceId(): String {
        return preferences.getString("installation",null) ?: java.util.UUID.randomUUID().toString().also {
            check(preferences.edit().putString("installation",it).commit())
        }
    }
    private val device: String by lazy { deviceId() }
    private val gson = Gson()
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey("safe-v1", null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("safe-v1", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun seal(name: String,value: Any): ByteArray {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key)
        cipher.updateAAD(name.toByteArray())
        return cipher.iv+cipher.doFinal(gson.toJson(value).toByteArray())
    }
    @android.annotation.SuppressLint("UseKtx") // Synchronous commit is checked for durable SOS writes.
    private fun write(name: String, value: Any?) {
        val editor = preferences.edit()
        if (value == null) editor.remove(name) else {
            editor.putString(name, Base64.encodeToString(seal(name,value), Base64.NO_WRAP))
        }
        check(editor.commit()) { "Cannot save to device storage" }
    }
    private fun <T> read(name: String, type: Class<T>): T? {
        val bytes = Base64.decode(preferences.getString(name,null) ?: return null, Base64.NO_WRAP)
        return unseal(name,bytes,type)
    }
    private fun <T> unseal(name: String,bytes: ByteArray,type: Class<T>): T {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,bytes,0,12))
        cipher.updateAAD(name.toByteArray())
        return gson.fromJson(String(cipher.doFinal(bytes,12,bytes.size-12)),type)
    }
    val session = MutableStateFlow(read("session",Tokens::class.java))
    val owner get() = session.value?.profile?.id
    private fun load(id: Long?): State {
        if(id==null) return State()
        val old=read("data-$id",State::class.java) ?: State()
        // Replaying migration after process death must never overwrite a newer Room entry.
        val existing=queue.load(id).map { unseal("event-$id-${it.id}",it.sealedEvent,Event::class.java) }
        val merged=old.copy(events=(existing+old.events).distinctBy { it.id }.sortedByDescending { it.time })
        if(old.events.isNotEmpty()) {
            persist(id,old.copy(events=existing),merged)
            write("data-$id",merged.copy(events=emptyList()))
        }
        return merged
    }
    fun record(id: String, channel: String, status: Stage) {
        val user=owner ?: return
        queue.append(ChannelRecord(user,id,channel,status.name))
    }
    private fun persist(user: Long,old: State,next: State) {
        val prior=old.events.associateBy { it.id }
        val edits=next.events.filter { prior[it.id]!=it }
        if(edits.isNotEmpty()) db.runInTransaction {
            for(e in edits) {
                val previous=prior[e.id]
                queue.save(EmergencyRow(user,e.id,device,e.kind,e.time,e.state,e.detail!=null,e.retries,
                    e.retryAt,seal("event-$user-${e.id}",e)))
                if(previous==null) {
                    queue.append(ChannelRecord(user,e.id,"Local",Stage.ACCEPTED.name))
                    queue.append(ChannelRecord(user,e.id,"Internet",Stage.PENDING.name))
                }
                for(t in e.texts) if(previous?.texts?.none { it.code==t.code && it.state==t.state }!=false)
                    queue.append(ChannelRecord(user,e.id,"SMS #${t.contactId}",smsStage(t.state).name))
            }
        }
        val metadata=next.copy(events=emptyList())
        if(old.copy(events=emptyList())!=metadata) write("data-$user",metadata)
    }
    val state = MutableStateFlow(load(owner))
    @Synchronized fun login(t: Tokens?) {
        val next = t?.copy(recovery = null)
        if (owner != next?.profile?.id) state.value = load(next?.profile?.id)
        write("session",next)
        session.value = next
    }
    @Synchronized fun change(fn: (State) -> State) {
        val id = owner ?: return
        val next = fn(state.value)
        if (next != state.value) {
            persist(id,state.value,next)
            state.value = next
        }
    }
    fun update(id: String, fn: (Event) -> Event) = change { s ->
        s.events.find { it.id == id }?.let { s.put(fn(it)) } ?: s
    }
    fun event(id: String) = state.value.events.firstOrNull { it.id == id }
    @Synchronized fun report(user: Long, id: String, code: String, status: String, reason: String?) {
        val s = if (user == owner) state.value else load(user)
        val event = s.events.find { it.id == id } ?: return
        val old = event.texts.find { it.code == code } ?: return
        val next = s.put(event.text(old.advance(status, reason)))
        persist(user,s,next)
        if (user == owner) state.value = next
    }
}
