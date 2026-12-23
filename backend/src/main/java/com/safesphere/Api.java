package com.safesphere;

import jakarta.validation.Valid;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
class Api {
    final AccountService accounts;
    final SafetyService safety;
    Api(AccountService accounts,SafetyService safety) { this.accounts=accounts; this.safety=safety; }

    @GetMapping("/health") Map<String,String> health() { return Map.of("status","up"); }
    @PostMapping("/auth/register") Tokens register(@RequestBody @Valid Register body) { return accounts.register(body); }
    @PostMapping("/auth/login") Tokens login(@RequestBody @Valid Login body) { return accounts.login(body); }
    @PostMapping("/auth/reset") Code reset(@RequestBody @Valid Reset body) { return accounts.reset(body); }
    @PostMapping("/auth/refresh") Tokens refresh(@RequestBody @Valid Refresh body) { return accounts.rotate(body); }
    @PostMapping("/logout") void logout(@AuthenticationPrincipal Principal p) { accounts.logout(p); }
    @GetMapping("/me") Profile profile(@AuthenticationPrincipal Principal p) { return accounts.profile(p.owner()); }
    @PutMapping("/me") Profile rename(@AuthenticationPrincipal Principal p,@RequestBody @Valid Rename body) {
        return accounts.rename(p.owner(),body);
    }
    @PostMapping("/me/pair") Code pair(@AuthenticationPrincipal Principal p) { return accounts.pair(p.owner()); }
    @DeleteMapping("/devices/me") void disable(@AuthenticationPrincipal Principal p) { accounts.disable(p); }
    @PutMapping("/devices/me") void device(@AuthenticationPrincipal Principal p,@RequestBody @Valid Device r) {
        accounts.device(p,r.token());
    }
    @GetMapping("/contacts") List<Person> contacts(@AuthenticationPrincipal Principal p) {
        return accounts.ordered(p.owner()).stream().map(Contact::view).toList();
    }
    @PostMapping("/contacts") Person add(@AuthenticationPrincipal Principal p,@RequestBody @Valid ContactInput r) {
        return accounts.save(p.owner(),null,r);
    }
    @PutMapping("/contacts/{id}") Person edit(@AuthenticationPrincipal Principal p,@PathVariable long id,@RequestBody @Valid ContactInput r) {
        return accounts.save(p.owner(),id,r);
    }
    @DeleteMapping("/contacts/{id}") void delete(@AuthenticationPrincipal Principal p,@PathVariable long id) {
        accounts.remove(p.owner(),id);
    }
    @GetMapping("/rule") Rule rule(@AuthenticationPrincipal Principal p) { return accounts.rule(p.owner()); }
    @PutMapping("/rule") Rule configure(@AuthenticationPrincipal Principal p,@RequestBody @Valid Rule r) {
        return accounts.configure(p.owner(),r);
    }
    @PostMapping("/alerts") Detail submit(@AuthenticationPrincipal Principal p,@RequestBody @Valid CreateAlert r) {
        return safety.create(p.owner(),r);
    }
    @GetMapping("/alerts") List<Summary> history(@AuthenticationPrincipal Principal p) { return safety.list(p.owner()); }
    @GetMapping("/alerts/{id}") Detail detail(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        return safety.detail(p.owner(),id.toString());
    }
    @PostMapping("/alerts/{id}/resolve") Detail resolve(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        return safety.resolve(p.owner(),id.toString());
    }
    @PostMapping("/alerts/{id}/sms") Detail sms(@AuthenticationPrincipal Principal p,@PathVariable UUID id,@RequestBody @Valid Sms r) {
        return safety.sms(p.owner(),id.toString(),r);
    }
    @GetMapping("/inbox") List<Incoming> inbox(@AuthenticationPrincipal Principal p) { return safety.inbox(p.owner()); }
    @PostMapping("/inbox/{id}/ack") void ack(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        safety.acknowledge(p.owner(),id.toString(),null);
    }
    @PostMapping("/ack") void code(@RequestBody @Valid Code r) { safety.acknowledge(null,null,r.code()); }
    @PostMapping("/timers") TimerState arm(@AuthenticationPrincipal Principal p,@RequestBody @Valid TimerInput r) {
        return safety.arm(p.owner(),r);
    }
    @GetMapping("/timers") List<TimerState> timers(@AuthenticationPrincipal Principal p) { return safety.timers(p.owner()); }
    @GetMapping("/timers/{id}") TimerState timer(@AuthenticationPrincipal Principal p,@PathVariable UUID id) {
        return safety.timer(p.owner(),id.toString()).orElseThrow(Security::missing);
    }
    @PostMapping("/timers/{id}/close") TimerState close(@AuthenticationPrincipal Principal p,@PathVariable UUID id,@RequestBody @Valid CloseTimer r) {
        return safety.close(p.owner(),id.toString(),r);
    }
}
