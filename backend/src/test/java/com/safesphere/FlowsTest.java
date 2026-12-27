package com.safesphere;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import java.util.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class FlowsTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired Dispatch dispatch;
    @MockitoBean PushGateway push;
    private static final java.util.concurrent.atomic.AtomicInteger CLIENT = new java.util.concurrent.atomic.AtomicInteger();
    final String clientAddress="127.0.0."+CLIENT.incrementAndGet();
    final String password=UUID.randomUUID().toString();
    String uuid() { return UUID.randomUUID().toString(); }
    String token(JsonNode n) { return n.path("access").asText(); }
    JsonNode call(String method,String path,String token,Object body,int expected) throws Exception {
        var request=request(HttpMethod.valueOf(method),path).contentType(MediaType.APPLICATION_JSON)
            .with(q -> { q.setRemoteAddr(clientAddress); return q; });
        if(token!=null) request.header("Authorization","Bearer "+token);
        if(body!=null) request.content(json.writeValueAsBytes(body));
        var res=mvc.perform(request).andReturn().getResponse();
        assertThat(res.getStatus()).as(method+" "+path).isEqualTo(expected);
        return json.readTree(res.getContentAsByteArray());
    }
    JsonNode post(String path,String token,Object body) throws Exception { return call("POST",path,token,body,200); }
    JsonNode get(String path,String token) throws Exception { return call("GET",path,token,null,200); }
    JsonNode register() throws Exception {
        return post("/auth/register",null,new Register(uuid()+"@example.org","Test user",password));
    }
    long contact(String t,String number,int priority,String pair) throws Exception {
        return post("/contacts",t,new ContactInput("Test",number,priority,pair,false)).get("id").asLong();
    }
    @Autowired SafetyService safety;

    @Test void cancellationBeforeDelayedUpload() throws Exception {
        var owner=token(register());
        contact(owner,"+12025550101",1,null);
        var id=UUID.randomUUID();
        long time=Security.now();
        call("PATCH","/api/v1/emergencies/"+id+"/status",owner,new ChangeState("RESOLVED","SOS",time),200);
        var late=post("/api/v1/emergencies",owner,new CreateAlert(id,"SOS",time,new Point(1,2,time)));
        assertThat(late.at("/alert/state").asText()).isEqualTo("RESOLVED");
        assertThat(late.path("location").isNull()).isTrue();
        assertThat(late.path("attempts").size()).isZero();
    }
    @Test void authenticatedRelayAndReplay() throws Exception {
        var gen=java.security.KeyPairGenerator.getInstance("EC");
        gen.initialize(256);
        var key=gen.generateKeyPair();
        String origin=token(register()),gateway=token(register()),stranger=token(register());
        String path="/api/v1/relay/messages";
        var cert=json.treeToValue(post("/api/v1/relay/devices",origin,new Enrollment(key.getPublic().getEncoded())),Credentials.class);
        var server=com.safesphere.wire.RelayPacket.key("RSA",cert.server());
        var uuid=UUID.randomUUID();
        long now=Security.now();
        var body=json.writeValueAsBytes(new CreateAlert(uuid,"SOS",now,new Point(1,2,now)));
        var packet=com.safesphere.wire.RelayPacket.encode(uuid,now,body,cert.certificate(),key.getPrivate(),server);
        var expired=com.safesphere.wire.RelayPacket.encode(uuid,now-910000,body,cert.certificate(),key.getPrivate(),server);
        call("POST",path,gateway,new Forward(expired),400);
        var corrupt=packet.clone();
        corrupt[corrupt.length-1]^=1;
        call("POST",path,gateway,new Forward(corrupt),400);
        call("POST",path,gateway,new Forward(com.safesphere.wire.RelayPacket.encode(uuid,now,body,cert.certificate(),
            gen.generateKeyPair().getPrivate(),server)),400);
        var result=post(path,gateway,new Forward(packet));
        assertThat(result.path("hops").asInt()).isOne();
        assertThat(post(path,gateway,new Forward(packet))).isEqualTo(result);
        assertThat(get("/alerts",origin).size()).isOne();
        assertThat(get("/alerts",gateway).size()).isZero();
        call("GET","/alerts/"+uuid,gateway,null,404);
        call("GET",path+"/"+uuid,stranger,null,404);
        post(path+"/"+uuid+"/ack",gateway,null);
        assertThat(get(path+"/"+uuid,origin).path("ackAt").asLong()).isPositive();
        assertThat(get("/alerts/"+uuid,origin).at("/alert/state").asText()).isEqualTo("SUBMITTED");
        call("DELETE","/api/v1/relay/devices/me",origin,null,200);
        call("POST",path,gateway,new Forward(packet),404);
    }

    @Test void versionedApi() throws Exception {
        var a=post("/api/v1/auth/register",null,new Register(uuid()+"@example.org","Owner",password));
        String t=token(a),b=token(register());
        assertThat(t.split("\\.")).hasSize(3);
        var paths=get("/v3/api-docs",null).path("paths");
        assertThat(paths.path("/api/v1/emergencies").path("post").path("security").get(0).has("bearer")).isTrue();
        assertThat(paths.path("/api/v1/auth/login").path("post").has("security")).isFalse();
        String c="/api/v1/contacts/"+contact(t,"+12025550101",1,null);
        assertThat(get(c,t).path("paired").asBoolean()).isFalse();
        var pair=post("/api/v1/users/me/pair",b,null);
        assertThat(post(c+"/verify",t,pair).path("paired").asBoolean()).isTrue();
        var id=UUID.randomUUID();
        String e="/api/v1/emergencies/"+id;
        long time=System.currentTimeMillis();
        post("/api/v1/emergencies",t,new CreateAlert(id,"SOS",time,new Point(1,2,time)));
        Point p=new Point(2.,3.,time+100,4.);
        call("POST",e+"/locations",b,p,404);
        post(e+"/locations",t,p);
        post(e+"/locations",t,p);
        assertThat(get(e,t).at("/location/accuracy").asDouble()).isEqualTo(4);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM location_history WHERE alert_id=?",Integer.class,id.toString())).isEqualTo(1);
        get(e+"/deliveries",t);
        post(e+"/acknowledgements",b,null);
        assertThat(get(e+"/acknowledgements",t).size()).isOne();
        call("PATCH",e+"/status",t,Map.of("state","RESOLVED"),200);
        call("POST",e+"/locations",t,p,409);
        post("/api/v1/auth/logout",t,null);
        call("GET","/api/v1/users/me",t,null,401);
    }

    @Test void graceAndConcurrentExpiry() throws Exception {
        var a=register();
        String t=token(a),path="/api/v1/safety-timers";
        long owner=a.at("/profile/id").asLong();
        for(String action:List.of("check-in","cancel","expire")) {
            var id=uuid();
            post(path,t,new TimerInput(UUID.fromString(id),System.currentTimeMillis()+5000,90));
            db.update("UPDATE safety_timers SET due_at=? WHERE id=?",System.currentTimeMillis()-1000,id);
            safety.expire(owner,id);
            assertThat(get(path+"/"+id,t).path("state").asText()).isEqualTo("ARMED");
            if(!action.equals("expire")) post(path+"/"+id+"/"+action,t,null);
            db.update("UPDATE safety_timers SET due_at=1 WHERE id=?",id);
            var jobs=java.util.stream.IntStream.range(0,5).mapToObj(i->
                java.util.concurrent.CompletableFuture.runAsync(()->safety.expire(owner,id))).toList();
            jobs.forEach(java.util.concurrent.CompletableFuture::join);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM emergency_alerts WHERE id=?",Integer.class,id))
                .isEqualTo(action.equals("expire")?1:0);
        }
    }
    @Test void authenticationRotationRevocationRecovery() throws Exception {
        JsonNode user=register(); String email=user.at("/profile/email").asText();
        call("GET","/contacts",null,null,401);
        call("POST","/auth/login",null,new Login(email,"incorrect"),401);
        JsonNode login=post("/auth/login",null,new Login(email,password));
        var rotation=new Refresh(login.get("refresh").asText());
        JsonNode rotated=post("/auth/refresh",null,rotation);
        call("POST","/auth/refresh",null,rotation,401);
        call("GET","/me",token(login),null,401);
        assertThat(get("/me",token(rotated)).path("email").asText()).isEqualTo(email);
        post("/logout",token(rotated),null); call("GET","/me",token(rotated),null,401);
        Reset reset=new Reset(email,user.get("recovery").asText(),uuid());
        post("/auth/reset",null,reset); call("POST","/auth/reset",null,reset,401);
        call("GET","/me",token(user),null,401);
        post("/auth/login",null,new Login(email,reset.password()));
    }
    @Test void contactsAndOwnership() throws Exception {
        String a=token(register()), b=token(register());
        var valid=new ContactInput("Name","+12025550101",1,null,false);
        call("POST","/contacts",a,new ContactInput("Name","123",1,null,false),400);
        var c=post("/contacts",a,valid);
        call("POST","/contacts",a,valid,409);
        String path="/contacts/"+c.path("id");
        call("PUT",path,b,valid,404); call("DELETE",path,b,null,404);
        assertThat(get("/contacts",b).size()).isZero();
        call("PUT",path,a,new ContactInput("Edited","+12025550103",2,null,false),200);
        assertThat(get("/contacts",a).at("/0/name").asText()).isEqualTo("Edited");
        call("DELETE",path,a,null,200);
        assertThat(get("/contacts",a).size()).isZero();
    }
    @Test void durableIdempotentSosEscalationAndSmsEvidence() throws Exception {
        String a=token(register()), b=token(register());
        long second=contact(a,"+12025550101",2,null),first=contact(a,"+12025550102",1,null);
        call("PUT","/rule",a,new Rule(30),200);
        String id=uuid(),path="/alerts/"+id;
        var r=new CreateAlert(UUID.fromString(id),"SOS",Security.now(),new Point(12.5,45.0,Security.now()));
        assertThat(post("/alerts",a,r).at("/alert/state").asText()).isEqualTo("SUBMITTED");
        assertThat(post("/alerts",a,r).at("/attempts/0/contactId").asLong()).isEqualTo(first);
        call("GET",path,b,null,404); call("POST",path+"/resolve",b,null,404);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM emergency_locations WHERE alert_id=?",Integer.class,id)).isEqualTo(1);
        assertThat(get("/alerts",a).size()).isEqualTo(1);
        assertThat(get(path,a).at("/location/latitude").asDouble()).isEqualTo(12.5);
        String code=uuid();
        for(String status:List.of("ATTEMPTED","ACCEPTED","SENT","DELIVERED","ACCEPTED"))
            post(path+"/sms",a,new Sms(first,Security.digest(code),status));
        assertThat(get(path,a).at("/attempts/1/status").asText()).isEqualTo("DELIVERED");
        assertThat(get(path,a).at("/alert/state").asText()).isEqualTo("SUBMITTED");
        db.update("UPDATE emergency_alerts SET next_at=1 WHERE id=?",id); dispatch.tick();
        assertThat(get(path,a).at("/attempts/2/contactId").asLong()).isEqualTo(second);
        call("POST","/ack",null,new Code(uuid()),404);
        post("/ack",null,new Code(code));
        assertThat(get(path,a).at("/alert/state").asText()).isEqualTo("ACKNOWLEDGED");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM alert_acknowledgements WHERE alert_id=?",Integer.class,id)).isOne();
        assertThat(post(path+"/resolve",a,null).at("/alert/state").asText()).isEqualTo("RESOLVED");
    }
    @Test void pairInboxPushAndHaltEscalation() throws Exception {
        when(push.enabled()).thenReturn(true);
        when(push.submit(anyString())).thenReturn(false,true);
        String a=token(register()),b=token(register()),c=token(register());
        String link=post("/me/pair",b,null).get("code").asText();
        contact(a,"+12025550102",1,link); contact(a,"+12025550103",2,null);
        call("PUT","/devices/me",b,new Device(uuid()),200);
        String id=uuid();
        post("/alerts",a,new CreateAlert(UUID.fromString(id),"SOS",Security.now(),null));
        dispatch.send();
        assertThat(get("/alerts/"+id,a).at("/attempts/1/status").asText()).isEqualTo("RETRYING");
        db.update("UPDATE notification_attempts SET retry_at=0 WHERE status='RETRYING'"); dispatch.send();
        assertThat(get("/alerts/"+id,a).at("/attempts/1/status").asText()).isEqualTo("PROVIDER_ACCEPTED");
        assertThat(get("/inbox",b).size()).isOne();
        assertThat(get("/inbox",c).size()).isZero();
        call("POST","/inbox/"+id+"/ack",c,null,404);
        post("/inbox/"+id+"/ack",b,null); dispatch.tick();
        assertThat(get("/alerts/"+id,a).at("/nextAt").isNull()).isTrue();
        assertThat(get("/inbox",b).size()).isZero();
        verify(push,times(2)).submit(anyString());
    }
    @Test void timerCancellationAndExpiry() throws Exception {
        String a=token(register());
        for(String action:List.of("SAFE","CANCELLED","EXPIRED")) {
            String id=uuid();
            TimerInput t=new TimerInput(UUID.fromString(id),Security.now()+60000);
            post("/timers",a,t); post("/timers",a,t);
            if(!action.equals("EXPIRED")) post("/timers/"+id+"/close",a,new CloseTimer(action));
            db.update("UPDATE safety_timers SET due_at=1 WHERE id=?",id);
            dispatch.tick(); dispatch.tick();
            assertThat(get("/timers/"+id,a).path("state").asText()).isEqualTo(action);
        }
        assertThat(get("/alerts",a).size()).isOne();
        assertThat(get("/alerts",a).at("/0/kind").asText()).isEqualTo("TIMER");
    }
    @Test void concurrentRetryCreatesOneRow() throws Exception {
        var a=token(register());
        contact(a,"+12025550104",1,null);
        var alert=new CreateAlert(UUID.randomUUID(),"SOS",Security.now(),null);
        var pool=java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            var calls=new ArrayList<java.util.concurrent.Future<JsonNode>>();
            for(int i=0;i<4;i++) calls.add(pool.submit(()->post("/alerts",a,alert)));
            for(var result:calls) assertThat(result.get().path("attempts").size()).isOne();
            assertThat(get("/alerts",a).size()).isOne();
        } finally { pool.shutdownNow(); }
    }
    @Test void optOutDoesNotSendQueuedPush() throws Exception {
        when(push.enabled()).thenReturn(true);
        String a=token(register()), b=token(register());
        contact(a,"+12025550102",1,post("/me/pair",b,null).path("code").asText());
        call("PUT","/devices/me",b,new Device(uuid()),200);
        String id=uuid();
        post("/alerts",a,new CreateAlert(UUID.fromString(id),"SOS",Security.now(),null));
        call("DELETE","/devices/me",b,null,200);
        dispatch.send();
        assertThat(get("/alerts/"+id,a).at("/attempts/1/status").asText()).isEqualTo("FAILED");
        verify(push,never()).submit(anyString());
    }
    @Test void rateLimitsNewSos() throws Exception {
        String a=token(register());
        for(int i=0;i<13;i++) call("POST","/alerts",a,new CreateAlert(UUID.randomUUID(),"SOS",Security.now(),null),i<12?200:429);
    }

    @Test void unsupportedMethodIsClientError() throws Exception {
        String token=token(register());
        call("PUT","/api/v1/emergencies",token,java.util.Map.of(),405);
    }
    @Test void unknownRouteIsNotServerFailure() throws Exception {
        String token=token(register());
        call("GET","/api/v1/missing-qa-route",token,null,404);
    }
    @Test void unsupportedMediaIsClientError() throws Exception {
        String token=token(register());
        var result=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/emergencies").header("Authorization","Bearer "+token)
            .contentType("text/plain").content("test")).andReturn().getResponse();
        assertThat(result.getStatus()).isEqualTo(415);
    }
    @Test void futureAlertTimestampIsRejected() throws Exception {
        String token=token(register());
        call("POST","/api/v1/emergencies",token,new CreateAlert(java.util.UUID.randomUUID(),"SOS",Security.now()+86400000L,null),400);
    }

    @Test void timerRetryRequiresOriginalDeadline() throws Exception {
        checkTimerRetry(60_000,0);
    }
    @Test void timerRetryRequiresOriginalGracePeriod() throws Exception {
        checkTimerRetry(0,30);
    }
    private void checkTimerRetry(long shift,int extraGrace) throws Exception {
        String t=token(register());
        TimerInput first=new TimerInput(UUID.randomUUID(),Security.now()+300000,60);
        JsonNode armed=post("/timers",t,first);
        assertThat(post("/api/v1/safety-timers",t,first)).isEqualTo(armed);
        var changed=new TimerInput(first.id(),first.dueAt()+shift,first.graceSeconds()+extraGrace);
        call("POST","/api/v1/safety-timers",t,changed,409);
        assertThat(get("/timers/"+first.id(),t)).isEqualTo(armed);
        assertThat(get("/timers",t).size()).isOne();
        post("/timers/"+first.id()+"/close",t,new CloseTimer("SAFE"));
        assertThat(post("/timers",t,first).path("state").asText()).isEqualTo("SAFE");
        assertThat(get("/timers",t).isEmpty()).isTrue();
    }
}
