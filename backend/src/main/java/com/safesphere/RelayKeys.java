package com.safesphere;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.security.spec.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class RelayKeys {
    final KeyPair issuer, server;
    RelayKeys(@Value("${RELAY_KEY_DIR:}") String dir) throws Exception {
        Path home=dir.isBlank()?null:Path.of(dir);
        if(home!=null) {
            Files.createDirectories(home);
            Files.setPosixFilePermissions(home,PosixFilePermissions.fromString("rwx------"));
        } else Security.LOG.warn("Temporary relay keys. Configure RELAY_KEY_DIR before deployment.");
        issuer=load(home,"EC",256);
        server=load(home,"RSA",3072);
    }
    private static KeyPair load(Path dir,String type,int bits) throws Exception {
        Path file=dir==null?null:dir.resolve(type+".keys");
        if(file!=null && Files.exists(file)) {
            var factory=KeyFactory.getInstance(type);
            try(var in=new DataInputStream(Files.newInputStream(file))) {
                return new KeyPair(factory.generatePublic(new X509EncodedKeySpec(in.readNBytes(in.readUnsignedShort()))),
                    factory.generatePrivate(new PKCS8EncodedKeySpec(in.readNBytes(in.readUnsignedShort()))));
            }
        }
        var generator=KeyPairGenerator.getInstance(type);
        generator.initialize(bits);
        var keys=generator.generateKeyPair();
        if(file!=null) {
            try(var out=new DataOutputStream(Files.newOutputStream(file,StandardOpenOption.CREATE_NEW))) {
                for(Key key:new Key[]{keys.getPublic(),keys.getPrivate()}) {
                    byte[] bytes=key.getEncoded();
                    out.writeShort(bytes.length); out.write(bytes);
                }
            }
        }
        return keys;
    }
}
