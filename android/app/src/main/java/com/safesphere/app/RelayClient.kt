package com.safesphere.app

import android.Manifest
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.google.gson.Gson
import com.safesphere.wire.RelayPacket
import java.security.*
import java.security.spec.ECGenParameterSpec
import java.util.*
import kotlinx.coroutines.*

class RelayClient(private val app: Sphere) : ChannelSender {
    private val store get()=app.store
    private val queue get()=store.queue
    private val encoder=Base64.getEncoder()
    private val decoder=Base64.getDecoder()
    private val radio=BleRadio(app,::receive)
    @Volatile var foreground=false
    @Volatile var receipt: String?=null
    val permissions get()=if(Build.VERSION.SDK_INT>=31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_ADVERTISE,Manifest.permission.BLUETOOTH_SCAN)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    fun status(): String {
        val enrollment=store.state.value.relay ?: return "Off"
        return when {
        enrollment.expires<=System.currentTimeMillis() -> "Enrollment expired"
        !permissions.all(app::granted) -> "Permission needed"
        !foreground -> "Paused in background"
        else -> radio.status
        }
    }
    private fun device(): KeyPair {
        val name="relay-"+checkNotNull(store.owner)
        val keys=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if(keys.containsAlias(name)) return KeyPair(keys.getCertificate(name).publicKey,keys.getKey(name,null) as PrivateKey)
        val spec=KeyGenParameterSpec.Builder(name,KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256).build()
        return KeyPairGenerator.getInstance("EC","AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
    }
    fun enable() {
        check(permissions.all(app::granted)) { "Allow nearby devices to use Bluetooth" }
        val keys=app.api.enroll(mapOf("publicKey" to encoder.encodeToString(device().public.encoded))).runCall()
        store.change { it.copy(relay=keys) }
        start()
        app.schedule()
    }
    fun disable() {
        stop()
        store.change { it.copy(relay=null) }
        app.api.revokeRelay().runCall()
    }
    fun start() {
        if(foreground && store.state.value.relay!=null && permissions.all(app::granted)) radio.listen()
    }
    fun stop() { radio.close() }
    private fun receive(packet: ByteArray): UUID {
        val keys=checkNotNull(store.state.value.relay)
        val now=System.currentTimeMillis()
        val checked=RelayPacket.check(packet,RelayPacket.key("EC",decoder.decode(keys.issuer)),now)
        val who=checkNotNull(store.owner)
        queue.expire(now)
        val id=checked.id.toString()
        if(queue.packet(who,id)==null) {
            require(queue.pending(who,now).size<32)
            queue.receive(RelayRow(who,id,checked.expires,packet,"QUEUED"))
        }
        receipt=id
        app.schedule(true)
        app.scope.launch { if(app.pump()) app.schedule() }
        return checked.id
    }
    // A gateway keeps ciphertext only. A signed contact acknowledgement is never inferred.
    fun flush(): Boolean {
        val user=store.owner ?: return false
        val now=System.currentTimeMillis()
        queue.expire(now)
        if(store.state.value.relay==null) return false
        val rows=queue.pending(user,now)
        if(!app.online()) return rows.isNotEmpty()
        var retry=false
        for(row in rows) {
            try {
                if(row.state=="QUEUED") {
                    val accepted=app.api.forward(mapOf("packet" to encoder.encodeToString(row.packet))).runCall()
                    check(accepted.id==row.id)
                    queue.mark(user,row.id,"ACCEPTED")
                }
                val result=app.api.relayAck(row.id).runCall()
                if(result.ackAt!=null) queue.mark(user,row.id,"ACKNOWLEDGED") else retry=true
            } catch(x: ApiError) {
                if(x.status in listOf(400,403,404,409)) queue.mark(user,row.id,"REJECTED")
                else retry=true
            } catch(_: Exception) { retry=true }
        }
        return retry
    }
    override fun send(event: Event,reached: Boolean): Stage {
        val keys=store.state.value.relay ?: return Stage.UNAVAILABLE
        val now=System.currentTimeMillis()
        if(!foreground || reached || keys.expires<=now || !permissions.all(app::granted) ||
            event.time+RelayPacket.TTL<=now || event.time>now+60000) return Stage.UNAVAILABLE
        if(radio.busy) return Stage.RETRYING
        val body=CreateAlert(event.id,event.kind,event.time,event.point.takeIf { store.state.value.shareLocation })
        val packet=RelayPacket.encode(UUID.fromString(event.id),event.time,Gson().toJson(body).toByteArray(),
            decoder.decode(keys.certificate),device().private,RelayPacket.key("RSA",decoder.decode(keys.server)))
        val user=store.owner
        val started=radio.transmit(event.id,packet) { ok ->
            app.scope.launch {
                if(user!=store.owner) return@launch
                store.record(event.id,"Bluetooth",if(ok) Stage.ACCEPTED else Stage.FAILED)
                store.update(event.id) {
                    it.note(if(ok) "Bluetooth peer reports storage · server unconfirmed" else "Bluetooth transfer not confirmed")
                }
            }
        }
        return if(started) Stage.ATTEMPTING else Stage.UNAVAILABLE
    }
}
