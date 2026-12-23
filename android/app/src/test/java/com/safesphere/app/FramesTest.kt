package com.safesphere.app

import org.junit.Test
import org.junit.Assert.*

class FramesTest {
    @Test fun roundTripAllMtus() {
        for(mtu in listOf(23,185,512)) {
            val receiver=Frames()
            val packet=ByteArray(3072) { it.toByte() }
            var seen: ByteArray?=null
            var pos=0
            while(pos<packet.size) {
                val chunk=Frames.chunk(packet,pos,mtu)
                seen=receiver.add(chunk)
                pos+=chunk.size-4
            }
            assertArrayEquals(packet,seen)
        }
    }
    @Test(expected=IllegalArgumentException::class)
    fun missingFrame() { Frames().add(Frames.chunk(ByteArray(200),4,23)) }
    @Test(expected=IllegalArgumentException::class)
    fun oversized() { Frames().add(Frames.chunk(ByteArray(3073),0,23)) }
}
