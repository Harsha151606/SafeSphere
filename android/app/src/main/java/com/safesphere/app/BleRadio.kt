@file:Suppress("DEPRECATION")
package com.safesphere.app

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.os.ParcelUuid
import com.safesphere.wire.RelayPacket
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*

/** Every write carries a total length and byte offset, including at the default 23-byte MTU. */
class Frames {
    private var bytes=ByteArray(0)
    private var cursor=0
    @Synchronized fun add(frame: ByteArray): ByteArray? {
        require(frame.size in 5..512)
        val data=ByteBuffer.wrap(frame)
        val total=data.short.toInt()
        val offset=data.short.toInt()
        require(total in 1..RelayPacket.MAX && offset>=0 && offset+data.remaining()<=total)
        if(offset==0) { bytes=ByteArray(total); cursor=0 }
        require(cursor==offset && bytes.size==total)
        data.get(bytes,offset,data.remaining())
        cursor+=frame.size-4
        return if(cursor==total) bytes else null
    }
    companion object {
        fun chunk(packet: ByteArray,offset: Int,mtu: Int): ByteArray {
            val size=minOf(mtu-7,508,packet.size-offset)
            return ByteBuffer.allocate(size+4).putShort(packet.size.toShort()).putShort(offset.toShort())
                .put(packet,offset,size).array()
        }
    }
}

@SuppressLint("MissingPermission")
class BleRadio(private val app: Sphere,private val save: (ByteArray)->UUID) {
    private val serviceId=UUID.fromString("3bce6701-4f89-4c3e-bf16-562ce0799d64")
    private val dataId=UUID.fromString("3bce6702-4f89-4c3e-bf16-562ce0799d64")
    private val ackId=UUID.fromString("3bce6703-4f89-4c3e-bf16-562ce0799d64")
    private val manager get()=app.getSystemService(BluetoothManager::class.java)
    private val adapter get()=manager?.adapter
    @Volatile private var server: BluetoothGattServer?=null
    @Volatile private var client: Transfer?=null
    val busy get()=client!=null
    @Volatile var status="Idle"
    private val frames=ConcurrentHashMap<BluetoothDevice,Frames>()
    private val acks=ConcurrentHashMap<BluetoothDevice,ByteArray>()
    private val advertiser=object: AdvertiseCallback() {
        override fun onStartSuccess(settings: AdvertiseSettings) { status="Listening" }
        override fun onStartFailure(errorCode: Int) { status="Advertising failed ($errorCode)" }
    }
    private val inbound=object: BluetoothGattServerCallback() {
        override fun onServiceAdded(result: Int,service: BluetoothGattService) {
            if(result!=0 || server==null) { status="Service unavailable"; return }
            runCatching {
                val settings=AdvertiseSettings.Builder().setConnectable(true)
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED).build()
                val data=AdvertiseData.Builder().addServiceUuid(ParcelUuid(serviceId)).build()
                checkNotNull(adapter?.bluetoothLeAdvertiser).startAdvertising(settings,data,advertiser)
            }.onFailure { status="Advertising unavailable" }
        }
        override fun onConnectionStateChange(device: BluetoothDevice,result: Int,state: Int) {
            if(state==BluetoothProfile.STATE_DISCONNECTED) { frames.remove(device); acks.remove(device) }
        }
        override fun onCharacteristicWriteRequest(device: BluetoothDevice,request: Int,c: BluetoothGattCharacteristic,
            prepared: Boolean,respond: Boolean,offset: Int,value: ByteArray) {
            val target=server ?: return
            app.scope.launch {
                val code=runCatching {
                    require(target===server && respond && !prepared && offset==0 && c.uuid==dataId)
                    require(frames.containsKey(device) || frames.size<8)
                    val packet=frames.computeIfAbsent(device) { Frames() }.add(value)
                    if(packet!=null) {
                        val id=save(packet)
                        acks[device]=ByteBuffer.allocate(16).putLong(id.mostSignificantBits).putLong(id.leastSignificantBits).array()
                        frames.remove(device)
                    }
                    BluetoothGatt.GATT_SUCCESS
                }.getOrElse { frames.remove(device); BluetoothGatt.GATT_FAILURE }
                if(respond) runCatching { target.sendResponse(device,request,code,offset,null) }
            }
        }
        override fun onCharacteristicReadRequest(device: BluetoothDevice,request: Int,offset: Int,c: BluetoothGattCharacteristic) {
            val ack=acks[device]?.takeIf { c.uuid==ackId && offset==0 }
            runCatching { server?.sendResponse(device,request,if(ack==null) BluetoothGatt.GATT_FAILURE else 0,0,ack) }
        }
    }
    @Synchronized fun listen() {
        if(server!=null) return
        runCatching {
            check(adapter?.isEnabled==true)
            status="Starting Bluetooth"
            val service=BluetoothGattService(serviceId,BluetoothGattService.SERVICE_TYPE_PRIMARY)
            service.addCharacteristic(BluetoothGattCharacteristic(dataId,BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_WRITE))
            service.addCharacteristic(BluetoothGattCharacteristic(ackId,BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ))
            server=checkNotNull(manager?.openGattServer(app,inbound))
            check(server!!.addService(service))
        }.onFailure { status="Bluetooth or GATT unavailable" }
    }
    @Synchronized fun close() {
        client?.finish(false)
        runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiser) }
        runCatching { server?.close() }
        server=null; frames.clear(); acks.clear(); status="Idle"
    }
    @Synchronized fun transmit(id: String,packet: ByteArray,done: (Boolean)->Unit): Boolean {
        if(client!=null) return false
        val scanner=runCatching { adapter?.bluetoothLeScanner }.getOrNull() ?: return false
        val attempt=Transfer(id,packet,scanner,done)
        client=attempt
        attempt.start()
        return true
    }
    private inner class Transfer(val id: String,val packet: ByteArray,val scanner: BluetoothLeScanner,
        val done: (Boolean)->Unit): BluetoothGattCallback() {
        private val ended=AtomicBoolean()
        private val found=AtomicBoolean()
        private var mtu=23
        private var offset=0
        private var deadline: Job?=null
        @Volatile private var link: BluetoothGatt?=null
        private val scan=object: ScanCallback() {
            override fun onScanFailed(error: Int) { finish(false) }
            override fun onScanResult(type: Int,result: ScanResult) {
                if(ended.get() || !found.compareAndSet(false,true)) return
                guarded {
                    scanner.stopScan(this)
                    link=checkNotNull(result.device.connectGatt(app,false,this@Transfer,BluetoothDevice.TRANSPORT_LE))
                }
            }
        }
        fun start() {
            deadline=app.scope.launch { delay(24000); finish(false) }
            guarded {
                val filter=ScanFilter.Builder().setServiceUuid(ParcelUuid(serviceId)).build()
                val settings=ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
                scanner.startScan(listOf(filter),settings,scan)
            }
        }
        private fun guarded(block: ()->Unit) {
            if(!ended.get()) runCatching(block).onFailure { finish(false) }
        }
        fun finish(success: Boolean) {
            if(!ended.compareAndSet(false,true)) return
            deadline?.cancel()
            runCatching { scanner.stopScan(scan) }
            runCatching { link?.disconnect() }
            runCatching { link?.close() }
            if(client===this) client=null
            done(success)
        }
        override fun onConnectionStateChange(gatt: BluetoothGatt,result: Int,state: Int)=guarded {
            check(result==0 && state==BluetoothProfile.STATE_CONNECTED)
            if(!gatt.requestMtu(185)) check(gatt.discoverServices())
        }
        override fun onMtuChanged(gatt: BluetoothGatt,size: Int,result: Int)=guarded {
            if(result==0) mtu=size.coerceIn(23,512)
            check(gatt.discoverServices())
        }
        override fun onServicesDiscovered(gatt: BluetoothGatt,result: Int)=guarded { check(result==0); write(gatt) }
        private fun write(gatt: BluetoothGatt) {
            val service=checkNotNull(gatt.getService(serviceId))
            if(offset==packet.size) { check(gatt.readCharacteristic(service.getCharacteristic(ackId))); return }
            val part=Frames.chunk(packet,offset,mtu)
            offset+=part.size-4
            val target=service.getCharacteristic(dataId)
            target.writeType=BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            target.value=part
            check(gatt.writeCharacteristic(target))
        }
        override fun onCharacteristicWrite(gatt: BluetoothGatt,c: BluetoothGattCharacteristic,result: Int)=guarded {
            check(result==0 && c.uuid==dataId)
            write(gatt)
        }
        @Suppress("OVERRIDE_DEPRECATION") // Compatibility callback for API 26-32.
        override fun onCharacteristicRead(gatt: BluetoothGatt,c: BluetoothGattCharacteristic,result: Int)=guarded {
            check(result==0 && c.uuid==ackId && c.value.size==16)
            val input=ByteBuffer.wrap(c.value)
            finish(UUID(input.long,input.long).toString()==id)
        }
    }
}
