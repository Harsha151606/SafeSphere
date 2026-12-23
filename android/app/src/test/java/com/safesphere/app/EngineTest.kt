package com.safesphere.app

import org.junit.Assert.*
import org.junit.Test

class EngineTest {
    @Test fun concurrentActivation() {
        val guard=Activation()
        assertTrue(guard.begin(1))
        assertFalse(guard.begin(6000))
        guard.end()
        assertFalse(guard.begin(1100))
        assertTrue(guard.begin(4000))
    }
    @Test fun exponentialRetryAndGrace() {
        assertEquals(15000L,Backoff.millis(1))
        assertEquals(30000L,Backoff.millis(2))
        assertEquals(1800000L,Backoff.millis(60))
        assertEquals(46000L,LocalTimer("id",1000,"ON SERVER",graceSeconds=45).deadline)
    }
    @Test fun submissionIsNotDelivery() {
        assertEquals(Stage.ACCEPTED,smsStage("SENT"))
        assertEquals(Stage.UNKNOWN,smsStage("REPORT_UNKNOWN"))
        assertEquals(Stage.DELIVERED,smsStage("DELIVERED"))
    }
}
