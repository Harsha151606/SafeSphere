package com.safesphere;

import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

record Register(@NotBlank @Email @Size(max=160) String email, @NotBlank @Size(max=70) String name,
                @NotBlank @Size(min=10,max=72) String password) {}
record Login(@NotBlank @Email @Size(max=160) String email,@NotBlank @Size(max=72) String password) {}
record Reset(@NotBlank @Email @Size(max=160) String email,@NotBlank @Size(max=100) String code,
             @NotBlank @Size(min=10,max=72) String password) {}
record Refresh(@NotBlank @Size(max=100) String refresh) {}
record Profile(long id,String email,String name) {}
record Rename(@NotBlank @Size(max=70) String name) {}
record Code(@NotBlank @Size(max=100) String code) {}
record Tokens(Profile profile,String access,String refresh,String recovery) {}
record Principal(long owner,long session) {}
record Device(@NotBlank @Size(min=20,max=2048) String token) {}
record Person(long id,String name,String phone,int priority,boolean paired) {}
record ContactInput(@NotBlank @Size(max=70) String name, @NotNull @Pattern(regexp="\\+[1-9][0-9]{7,14}") String phone,
                    @Min(1) @Max(99) int priority,@Size(max=100) String pairCode,boolean unpair) {}
record Rule(@Min(30) @Max(3600) int seconds) {}
record Point(@NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
             @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude,@Positive long capturedAt, @PositiveOrZero Double accuracy) {
    Point(double lat,double lon,long time) { this(lat,lon,time,null); }
}
record CreateAlert(@NotNull UUID id, @NotNull @Pattern(regexp="SOS|TIMER") String kind,
                   @Positive long occurredAt, @Valid Point location) {}
record TimerInput(@NotNull UUID id,@Positive long dueAt, @Min(0) @Max(900) int graceSeconds) {
    TimerInput(UUID id,long dueAt) { this(id,dueAt,0); }
}
record TimerState(String id,long dueAt,String state,int graceSeconds) {}
record CloseTimer(@NotNull @Pattern(regexp="SAFE|CANCELLED") String state) {}
record Sms(@Positive long contactId, @NotNull @Pattern(regexp="[a-f0-9]{64}") String codeHash,
           @NotNull @Pattern(regexp="ATTEMPTED|ACCEPTED|SENT|DELIVERED|FAILED|REPORT_UNKNOWN|COMPOSER_OPENED") String status) {}
record Attempt(long contactId,String name,String channel,String status,long updatedAt) {}
record Entry(String entry,long createdAt) {}
record Summary(String id,String kind,String state,long occurredAt) {}
record Detail(Summary alert,Point location,Long nextAt,List<Attempt> attempts,List<Entry> history,List<Receipt> acknowledgements) {}
record Incoming(Summary alert,String sender,Point location) {}
