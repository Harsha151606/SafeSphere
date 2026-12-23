package com.safesphere.wire;

import java.io.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

/** A single signed BLE hop. Only the server can open the body. All lengths are bounded. */
public final class RelayPacket {
    public static final int MAX=3072, HOPS=1;
    public static final long TTL=900_000L;
    private static final int MAGIC=0x53530101;
    private static final SecureRandom RNG=new SecureRandom();
    private RelayPacket() {}
    public static final class Verified {
        public final UUID id,device;
        public final long issued,expires;
        private final byte[] envelope;
        private Verified(UUID id,UUID device,long issued,byte[] envelope) {
            this.id=id; this.device=device; this.issued=issued; expires=issued+TTL; this.envelope=envelope;
        }
        public byte[] open(PrivateKey server) throws GeneralSecurityException,IOException {
            var in=input(envelope);
            byte[] secret=oaep(server,Cipher.DECRYPT_MODE).doFinal(field(in,512));
            byte[] nonce=field(in,12);
            if(nonce.length!=12 || secret.length!=32) throw new GeneralSecurityException();
            Cipher aes=Cipher.getInstance("AES/GCM/NoPadding");
            aes.init(Cipher.DECRYPT_MODE,new SecretKeySpec(secret,"AES"),new GCMParameterSpec(128,nonce));
            aes.updateAAD(header(id,issued));
            return aes.doFinal(field(in,2048));
        }
    }
    private static Cipher oaep(Key key,int mode) throws GeneralSecurityException {
        Cipher c=Cipher.getInstance("RSA/ECB/OAEPPadding");
        c.init(mode,key,new OAEPParameterSpec("SHA-256","MGF1",MGF1ParameterSpec.SHA256,PSource.PSpecified.DEFAULT));
        return c;
    }
    private static DataInputStream input(byte[] data) { return new DataInputStream(new ByteArrayInputStream(data)); }
    private static byte[] field(DataInputStream in,int limit) throws IOException {
        int n=in.readUnsignedShort();
        if(n<1 || n>limit || n>in.available()) throw new IOException();
        byte[] out=new byte[n]; in.readFully(out); return out;
    }
    private static byte[] pack(byte[]... fields) throws IOException {
        var bytes=new ByteArrayOutputStream();
        var out=new DataOutputStream(bytes);
        for(byte[] field:fields) { out.writeShort(field.length); out.write(field); }
        if(bytes.size()>MAX) throw new IOException();
        return bytes.toByteArray();
    }
    private static byte[] header(UUID id,long issued) throws IOException {
        var bytes=new ByteArrayOutputStream();
        var out=new DataOutputStream(bytes);
        out.writeInt(MAGIC); out.writeLong(id.getMostSignificantBits()); out.writeLong(id.getLeastSignificantBits());
        out.writeLong(issued); out.writeByte(HOPS);
        return bytes.toByteArray();
    }
    private static byte[] sign(byte[] body,PrivateKey key) throws GeneralSecurityException,IOException {
        Signature sig=Signature.getInstance("SHA256withECDSA");
        sig.initSign(key); sig.update(body);
        return pack(body,sig.sign());
    }
    private static void verify(byte[] data,byte[] signature,PublicKey key) throws GeneralSecurityException {
        Signature sig=Signature.getInstance("SHA256withECDSA");
        sig.initVerify(key); sig.update(data);
        if(!sig.verify(signature)) throw new GeneralSecurityException();
    }
    public static PublicKey key(String algorithm,byte[] encoded) throws GeneralSecurityException {
        return KeyFactory.getInstance(algorithm).generatePublic(new X509EncodedKeySpec(encoded));
    }
    public static byte[] issue(UUID device,PublicKey signing,long expires,PrivateKey issuer)
            throws GeneralSecurityException,IOException {
        return sign(pack(header(device,expires),signing.getEncoded()),issuer);
    }
    public static byte[] encode(UUID id,long issued,byte[] clear,byte[] cert,PrivateKey device,PublicKey server)
            throws GeneralSecurityException,IOException {
        byte[] secret=new byte[32],nonce=new byte[12];
        RNG.nextBytes(secret); RNG.nextBytes(nonce);
        Cipher aes=Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(secret,"AES"),new GCMParameterSpec(128,nonce));
        byte[] head=header(id,issued);
        aes.updateAAD(head);
        byte[] envelope=pack(oaep(server,Cipher.ENCRYPT_MODE).doFinal(secret),nonce,aes.doFinal(clear));
        return sign(pack(head,cert,envelope),device);
    }
    private static UUID readId(DataInputStream in) throws IOException {
        if(in.readInt()!=MAGIC) throw new IOException();
        return new UUID(in.readLong(),in.readLong());
    }
    public static Verified check(byte[] packet,PublicKey issuer,long now) throws GeneralSecurityException,IOException {
        if(packet.length>MAX) throw new IOException();
        var all=input(packet);
        byte[] body=field(all,MAX), signature=field(all,96);
        var payload=input(body);
        var head=input(field(payload,29));
        UUID id=readId(head);
        long issued=head.readLong();
        if(issued<=now-TTL || issued>now+60000 || head.readByte()!=HOPS) throw new GeneralSecurityException();
        var certificate=input(field(payload,512));
        byte[] identity=field(certificate,384);
        verify(identity,field(certificate,96),issuer);
        var proof=input(identity);
        var info=input(field(proof,29));
        UUID device=readId(info);
        if(info.readLong()<=now || info.readByte()!=HOPS) throw new GeneralSecurityException();
        verify(body,signature,key("EC",field(proof,192)));
        byte[] envelope=field(payload,MAX);
        if(all.available()+payload.available()+certificate.available()+proof.available()!=0) throw new IOException();
        return new Verified(id,device,issued,envelope);
    }
}
