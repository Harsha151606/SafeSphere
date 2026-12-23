package com.safesphere;

import jakarta.persistence.*;
import java.util.*;
import org.springframework.data.jpa.repository.*;

@Entity @Table(name="users")
class Member {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    String email, name, passwordHash, recoveryHash, pairHash;
    Long pairUntil;
    long createdAt;
    Profile profile() { return new Profile(id,email,name); }
}
@Entity @Table(name="sessions")
class Session {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    long ownerId, accessUntil, refreshUntil;
    String accessHash, refreshHash;
}
@Entity @Table(name="trusted_contacts")
class Contact {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    long ownerId, updatedAt;
    Long recipientId, removedAt;
    String name,phone;
    int priority;
    Person view() { return new Person(id,name,phone,priority,recipientId!=null); }
}
interface Members extends JpaRepository<Member,Long> {
    Optional<Member> findByEmail(String email);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select m from Member m where m.id=?1")
    Optional<Member> lock(long id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Member> findByPairHash(String hash);
}
interface Sessions extends JpaRepository<Session,Long> {
    Optional<Session> findByAccessHashAndAccessUntilGreaterThan(String hash,long now);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Session> findByRefreshHashAndRefreshUntilGreaterThan(String hash,long now);
    void deleteByOwnerId(long owner);
}
interface Contacts extends JpaRepository<Contact,Long> {
    List<Contact> findByOwnerIdAndRemovedAtIsNullOrderByPriorityAscIdAsc(long owner);
    Optional<Contact> findByIdAndOwnerIdAndRemovedAtIsNull(long id,long owner);
}
