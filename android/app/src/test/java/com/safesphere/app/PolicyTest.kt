package com.safesphere.app

import org.junit.Assert.*
import org.junit.Test
import okhttp3.mockwebserver.*
import java.util.UUID

class PolicyTest {
    private val primary=ContactResponse(1,"First","+12025550101",1,false)
    private val secondary=ContactResponse(2,"Second","+12025550102",2,true)
    private val e=Event(time=5000,targets=listOf(primary,secondary),interval=30)
    @Test fun permissionGates() {
        assertFalse(Policy.location(true,false,false))
        assertFalse(Policy.location(false,true,true))
        assertTrue(Policy.location(true,false,true))
        assertTrue(Policy.location(true,true,false))
        assertNotNull(Policy.sms(true,false,true,true))
        assertNotNull(Policy.sms(true,true,false,true))
        assertNotNull(Policy.sms(true,true,true,false))
        assertNotNull(Policy.sms(false,true,true,true))
        assertNull(Policy.sms(true,true,true,true))
        assertFalse(Policy.valid("123"))
        assertTrue(Policy.valid(primary.phone))
    }
    @Test fun queuedAndEscalatedWithoutDuplicates() {
        val saved=State().put(e).put(e)
        assertEquals(1,saved.events.size)
        assertEquals("PENDING",e.state)
        assertEquals(listOf(primary),e.eligible(6000,false))
        val sent=e.text(TextAttempt(1,state="ACCEPTED"))
        assertTrue(sent.eligible(6000,false).isEmpty())
        assertEquals(listOf(secondary),sent.eligible(35000,false))
        assertTrue(sent.copy(stopped=true).eligible(50000,false).isEmpty())
        assertTrue(sent.copy(closing=true).eligible(50000,false).isEmpty())
    }
    @Test fun providerAcceptanceAndAcknowledgementAreDistinct() {
        val detail=Detail(Summary(e.id,"SOS","SUBMITTED",5000),null,null,
            listOf(Attempt(1,"First","FCM","PROVIDER_ACCEPTED",5000)),emptyList())
        val submitted=e.copy(detail=detail)
        assertEquals("SUBMITTED",submitted.state)
        assertTrue(submitted.eligible(50000,true).isEmpty())
        assertEquals(listOf(primary),submitted.copy(detail=detail.copy(attempts=listOf(detail.attempts[0].copy(status="FAILED")))).eligible(6000,true))
        assertTrue(submitted.copy(detail=detail.copy(alert=detail.alert.copy(state="ACKNOWLEDGED"))).eligible(50000,false).isEmpty())
    }
    @Test fun smsReportsAreMonotonicAndConcise() {
        val request=TextAttempt(1)
        assertEquals(64,request.hash().length)
        assertTrue(e.copy(point=Point(-89.12345,-179.67890,5000)).message(request.code).length<=160)
        val sent=request.advance("ATTEMPTED").advance("ACCEPTED").advance("SENT")
        assertEquals("SENT",sent.advance("ACCEPTED").state)
        assertEquals("DELIVERED",sent.advance("DELIVERED").advance("FAILED").state)
        assertEquals("PENDING",e.text(sent).state)
        assertTrue(e.text(sent.advance("FAILED")).eligible(6000,false).isEmpty())
    }
    @Test fun retrofitRefreshesOnceAndReplaysRequest() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setBody("""{"profile":{"id":1,"email":"t@example.org","name":"Test"},"access":"next","refresh":"rotate"}"""))
            server.enqueue(MockResponse().setBody("[]"))
            var session=Tokens(Profile(1,"t@example.org","Test"),UUID.randomUUID().toString(),"test")
            val api=apiFor(server.url("/").toString(),{session},{session=it})
            assertTrue(api.contacts().runCall().isEmpty())
            assertEquals("/api/v1/contacts",server.takeRequest().path)
            assertEquals("/api/v1/auth/refresh",server.takeRequest().path)
            assertEquals("Bearer next",server.takeRequest().getHeader("Authorization"))
        }
    }
    @Test fun staleCallbackDoesNotReopenASuccessfulRetry() {
        val old=TextAttempt(1,state="FAILED",time=5000)
        val sent=TextAttempt(1,state="SENT",time=67000)
        val single=e.copy(targets=listOf(primary))
        val before=single.text(old).text(sent)
        // Vault.report receives this broadcast after the retry. advance ignores it.
        val after=before.text(old.advance("SENT"))
        assertEquals(before,after)
        assertTrue(after.eligible(140000,false).isEmpty())
    }
    @Test fun previousDeliveryBlocksMoreTextsEvenWithOutOfOrderHistory() {
        val sent=TextAttempt(1,state="DELIVERED",time=6000)
        val failure=TextAttempt(1,state="FAILED",time=75000)
        val saved=e.copy(texts=listOf(sent,failure))
        assertEquals(listOf(secondary),saved.eligible(160000,false))
        val newer=saved.text(TextAttempt(1,state="CREATED"))
        assertEquals(listOf(secondary),newer.eligible(160000,false))
    }
    @Test fun retriesRespectMostRecentFailureTimeAndThreeAttemptLimit() {
        val single=e.copy(targets=listOf(primary))
        val first=TextAttempt(1,state="FAILED",time=6000)
        val second=TextAttempt(1,state="FAILED",time=70000)
        val reversed=single.copy(texts=listOf(second,first))
        assertTrue(reversed.eligible(129999,false).isEmpty())
        assertEquals(listOf(primary),reversed.eligible(130000,false))
        val third=TextAttempt(1,state="FAILED",time=130001)
        assertTrue(reversed.text(third).eligible(200000,false).isEmpty())
    }
}
