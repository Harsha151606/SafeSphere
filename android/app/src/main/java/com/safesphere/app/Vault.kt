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
    private val gson = Gson()
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey("safe-v1", null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("safe-v1", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    @android.annotation.SuppressLint("UseKtx") // Synchronous commit is checked for durable SOS writes.
    private fun write(name: String, value: Any?) {
        val editor = preferences.edit()
        if (value == null) editor.remove(name) else {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(name.toByteArray())
            editor.putString(name, Base64.encodeToString(cipher.iv + cipher.doFinal(gson.toJson(value).toByteArray()), Base64.NO_WRAP))
        }
        check(editor.commit()) { "Cannot save to device storage" }
    }
    private fun <T> read(name: String, type: Class<T>): T? {
        val bytes = Base64.decode(preferences.getString(name,null) ?: return null, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,bytes,0,12))
        cipher.updateAAD(name.toByteArray())
        return gson.fromJson(String(cipher.doFinal(bytes,12,bytes.size-12)),type)
    }
    val session = MutableStateFlow(read("session",Tokens::class.java))
    val owner get() = session.value?.profile?.id
    private fun load(id: Long?) = id?.let { read("data-$it", State::class.java) } ?: State()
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
            write("data-$id",next)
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
        write("data-$user", next)
        if (user == owner) state.value = next
    }
}
