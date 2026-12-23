package com.safesphere;

import com.safesphere.wire.RelayPacket;
import java.util.*;
import java.security.interfaces.ECPublicKey;
import jakarta.validation.*;
import jakarta.validation.constraints.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static com.safesphere.Security.*;

record Enrollment(@NotNull @Size(min=60,max=160) byte[] publicKey) {}
record Credentials(byte[] certificate,byte[] issuer,byte[] server,long expires) {}
record Forward(@NotNull @Size(min=100,max=RelayPacket.MAX) byte[] packet) {}
record RelayReceipt(String id,long acceptedAt,Long ackAt,int hops) {}

@RestController
@Transactional
@RequestMapping("/api/v1/relay")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name="bearer")
class RelayController {
    private final JdbcTemplate db;
    private final AccountService accounts;
    private final SafetyService safety;
    private final Validator validator;
    private final ObjectMapper json;
    private final RelayKeys keys;
    RelayController(JdbcTemplate db,AccountService accounts,SafetyService safety,Validator validator,ObjectMapper json,RelayKeys keys) {
        this.db=db; this.accounts=accounts; this.safety=safety; this.validator=validator; this.json=json; this.keys=keys;
    }
    @PostMapping("/devices")
    Credentials enroll(@AuthenticationPrincipal Principal p,@RequestBody @Valid Enrollment request) {
        accounts.lock(p.owner());
        var id=UUID.randomUUID();
        long expires=now()+30L*86400000;
        byte[] cert;
        try {
            var key=(ECPublicKey)RelayPacket.key("EC",request.publicKey());
            if(key.getParams().getCurve().getField().getFieldSize()!=256) throw new IllegalArgumentException();
            cert=RelayPacket.issue(id,key,expires,keys.issuer.getPrivate());
        } catch(Exception e) { throw bad("Invalid device key"); }
        db.update("DELETE FROM relay_devices WHERE session_id=?",p.session());
        db.update("INSERT INTO relay_devices VALUES (?,?,?)",id.toString(),p.session(),expires);
        audit("relay_enrollment",p.owner());
        return new Credentials(cert,keys.issuer.getPublic().getEncoded(),keys.server.getPublic().getEncoded(),expires);
    }
    @DeleteMapping("/devices/me")
    void disable(@AuthenticationPrincipal Principal p) {
        db.update("DELETE FROM relay_devices WHERE session_id=?",p.session());
    }
    @PostMapping("/messages")
    RelayReceipt forward(@AuthenticationPrincipal Principal gateway,@RequestBody @Valid Forward request) {
        RelayPacket.Verified env;
        CreateAlert alert;
        try {
            env=RelayPacket.check(request.packet(),keys.issuer.getPublic(),now());
            alert=json.readValue(env.open(keys.server.getPrivate()),CreateAlert.class);
            if(!validator.validate(alert).isEmpty() || !env.id.equals(alert.id()) || alert.occurredAt()!=env.issued)
                throw new IllegalArgumentException();
        } catch(Exception invalid) { throw bad("Invalid or expired packet"); }
        Long owner=db.query("""
            SELECT s.owner_id FROM relay_devices d JOIN sessions s ON s.id=d.session_id
            WHERE d.id=? AND d.expires>? AND s.refresh_until>?""",(r,i)->r.getLong(1),env.device.toString(),now(),now())
            .stream().findFirst().orElseThrow(Security::missing);
        accounts.lock(owner);
        var id=env.id.toString();
        if(db.queryForObject("SELECT COUNT(*) FROM relay_messages WHERE id=?",Integer.class,id)==0) {
            if(db.queryForObject("SELECT COUNT(*) FROM relay_messages WHERE owner_id=? AND accepted_at>?",Integer.class,owner,now()-60000)>=12)
                throw bad("Too many packets");
            safety.create(owner,alert);
            db.update("INSERT INTO relay_messages VALUES(?,?,?,?,?,?,NULL)",id,owner,gateway.owner(),RelayPacket.HOPS,env.expires,now());
            audit("relay_accepted",owner);
        }
        return receipt(gateway,env.id);
    }
    @GetMapping("/messages/{id}")
    RelayReceipt receipt(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        return db.query("SELECT * FROM relay_messages WHERE id=? AND (owner_id=? OR gateway_id=?)",
            (r,i)->new RelayReceipt(r.getString("id"),r.getLong("accepted_at"),r.getObject("ack_at",Long.class),r.getInt("hops")),
            id.toString(),p.owner(),p.owner()).stream().findFirst().orElseThrow(Security::missing);
    }
    @PostMapping("/messages/{id}/ack")
    RelayReceipt acknowledge(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        if(db.update("UPDATE relay_messages SET ack_at=COALESCE(ack_at,?) WHERE id=? AND gateway_id=?",now(),id.toString(),p.owner())==0)
            throw missing();
        return receipt(p,id);
    }
}
