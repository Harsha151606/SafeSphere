package com.safesphere;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.safesphere.Security.*;

@Service @Transactional
class AccountService {
    final Members members;
    final Sessions sessions;
    final Contacts contacts;
    final JdbcTemplate sql;
    private final BCryptPasswordEncoder encoder;
    private final String dummy;
    private final AccessTokens tokens;
    AccountService(Members m,Sessions s,Contacts c,JdbcTemplate db,BCryptPasswordEncoder e,AccessTokens tokens) {
        this.tokens=tokens;
        members=m; sessions=s; contacts=c; sql=db; encoder=e; dummy=e.encode(secret());
    }
    String password(String p) {
        if(p.getBytes(StandardCharsets.UTF_8).length>72) throw bad("Use at most 72 UTF-8 bytes for your password");
        return encoder.encode(p);
    }
    Member lock(long id) { return members.lock(id).orElseThrow(Security::missing); }
    Tokens register(Register r) {
        Member m=new Member();
        m.email=r.email().toLowerCase(Locale.ROOT); m.name=r.name().trim();
        m.passwordHash=password(r.password()); m.createdAt=now();
        String recovery=secret(); m.recoveryHash=digest(recovery);
        members.saveAndFlush(m);
        sql.update("INSERT INTO escalation_rules VALUES (?,120,?)",m.id,now());
        audit("register",m.id);
        return issue(m,new Session(),recovery);
    }
    Tokens login(Login r) {
        var found=members.findByEmail(r.email().toLowerCase(Locale.ROOT));
        if(!encoder.matches(r.password(),found.map(m->m.passwordHash).orElse(dummy)) || found.isEmpty()) throw denied();
        Member m=found.get(); audit("login",m.id);
        return issue(m,new Session(),null);
    }
    Tokens issue(Member m,Session s,String recovery) {
        String access=tokens.sign(m.id),refresh=secret();
        s.ownerId=m.id; s.accessHash=digest(access); s.refreshHash=digest(refresh);
        s.accessUntil=now()+900000; s.refreshUntil=now()+2592000000L;
        sessions.save(s);
        return new Tokens(m.profile(),access,refresh,recovery);
    }
    Tokens rotate(Refresh r) {
        var s=sessions.findByRefreshHashAndRefreshUntilGreaterThan(digest(r.refresh()),now()).orElseThrow(Security::denied);
        return issue(members.findById(s.ownerId).orElseThrow(Security::denied),s,null);
    }
    Code reset(Reset r) {
        Member m=members.findByEmail(r.email().toLowerCase(Locale.ROOT)).orElseThrow(Security::denied);
        // A conditional write consumes the recovery key once even under concurrent requests.
        String next=secret();
        if(sql.update("UPDATE users SET password_hash=?,recovery_hash=?,pair_hash=NULL WHERE id=? AND recovery_hash=?",
                password(r.password()),digest(next),m.id,digest(r.code()))!=1) throw denied();
        sessions.deleteByOwnerId(m.id); audit("reset",m.id); return new Code(next);
    }
    void logout(Principal p) { sessions.deleteById(p.session()); audit("logout",p.owner()); }
    Profile profile(long id) { return members.findById(id).orElseThrow(Security::missing).profile(); }
    Profile rename(long id,Rename r) { var m=lock(id); m.name=r.name().trim(); return m.profile(); }
    Code pair(long id) {
        var m=lock(id); String code=secret().substring(0,16);
        m.pairHash=digest(code); m.pairUntil=now()+600000;
        return new Code(code);
    }
    List<Contact> ordered(long id) { return contacts.findByOwnerIdAndRemovedAtIsNullOrderByPriorityAscIdAsc(id); }
    Contact one(long user,long id) {
        return contacts.findByIdAndOwnerIdAndRemovedAtIsNull(id,user).orElseThrow(Security::missing);
    }
    Person save(long user,Long id,ContactInput r) {
        lock(user);
        var existing=ordered(user);
        if(id==null && existing.size()>=20) throw bad("Limit of 20 contacts reached");
        if(existing.stream().anyMatch(c->!c.id.equals(id) && c.phone.equals(r.phone()))) throw conflict("Number already saved");
        var c=id==null ? new Contact() : one(user,id);
        if(r.unpair() || !Objects.equals(c.phone,r.phone())) c.recipientId=null;
        if(r.pairCode()!=null && !r.pairCode().isBlank()) {
            var m=members.findByPairHash(digest(r.pairCode())).orElseThrow(()->bad("Invalid link code"));
            if(m.id==user || m.pairUntil<now()) throw bad("Invalid or expired link code");
            c.recipientId=m.id; m.pairHash=null;
        }
        c.ownerId=user; c.name=r.name().trim(); c.phone=r.phone(); c.priority=r.priority(); c.updatedAt=now();
        audit("save_contact",user); return contacts.save(c).view();
    }
    Person verify(long owner,long id,Code code) {
        lock(owner);
        var c=one(owner,id);
        return save(owner,id,new ContactInput(c.name,c.phone,c.priority,code.code(),false));
    }
    void remove(long user,long id) {
        lock(user); Contact c=one(user,id);
        c.removedAt=now(); c.phone=""; c.name="Removed contact"; c.recipientId=null; audit("remove_contact",user);
    }
    void disable(Principal p) { sql.update("DELETE FROM user_devices WHERE session_id=?",p.session()); }
    void device(Principal p,String token) {
        if(sql.update("UPDATE user_devices SET updated_at=? WHERE session_id=? AND token_hash=?",now(),p.session(),digest(token))==1) return;
        sql.update("DELETE FROM user_devices WHERE session_id=? OR token_hash=?",p.session(),digest(token));
        sql.update("INSERT INTO user_devices(session_id,token_hash,token,updated_at) VALUES (?,?,?,?)",
                   p.session(),digest(token),token,now());
    }
    Rule rule(long owner) { return new Rule(sql.queryForObject("SELECT interval_seconds FROM escalation_rules WHERE owner_id=?",Integer.class,owner)); }
    Rule configure(long owner,Rule r) {
        sql.update("UPDATE escalation_rules SET interval_seconds=?,updated_at=? WHERE owner_id=?",r.seconds(),now(),owner);
        return r;
    }
}
