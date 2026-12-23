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
    final String password=UUID.randomUUID().toString();
    String uuid() { return UUID.randomUUID().toString(); }
    String token(JsonNode n) { return n.path("access").asText(); }
    JsonNode call(String method,String path,String token,Object body,int expected) throws Exception {
        var request=request(HttpMethod.valueOf(method),path).contentType(MediaType.APPLICATION_JSON);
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
}
