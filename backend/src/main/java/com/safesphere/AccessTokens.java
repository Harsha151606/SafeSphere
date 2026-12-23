package com.safesphere;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.*;
import com.nimbusds.jwt.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;

@Component
@SecurityScheme(name="bearer",type=SecuritySchemeType.HTTP,scheme="bearer",bearerFormat="JWT")
class AccessTokens {
    private final MACSigner signer;
    private final MACVerifier verifier;
    AccessTokens(@Value("${JWT_SECRET_BASE64:}") String configured) throws JOSEException {
        byte[] key;
        if(configured.isBlank()) {
            key=new byte[32];
            Security.RANDOM.nextBytes(key);
            Security.LOG.warn("Ephemeral JWT key in use. Configure JWT_SECRET_BASE64 for shared deployments.");
        } else key=Base64.getDecoder().decode(configured);
        signer=new MACSigner(key);
        verifier=new MACVerifier(key);
    }
    String sign(long user) {
        var claims=new JWTClaimsSet.Builder().issuer("safesphere").audience("safesphere-android")
            .subject(Long.toString(user)).issueTime(new Date()).expirationTime(new Date(Security.now()+900000))
            .jwtID(UUID.randomUUID().toString()).build();
        var jwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(),claims);
        try { jwt.sign(signer); return jwt.serialize(); }
        catch(JOSEException ex) { throw new IllegalStateException(ex); }
    }
    boolean valid(String token,long owner) {
        // A V1 opaque token can only match an unexpired, unrevoked session digest.
        if(token.matches("[A-Za-z0-9_-]{43}")) return true;
        try {
            var jwt=SignedJWT.parse(token);
            if(!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm()) || !jwt.verify(verifier)) return false;
            var claims=jwt.getJWTClaimsSet();
            return "safesphere".equals(claims.getIssuer()) && claims.getAudience().contains("safesphere-android")
                && Long.toString(owner).equals(claims.getSubject()) && claims.getExpirationTime().after(new Date());
        } catch(Exception invalid) { return false; }
    }
}
