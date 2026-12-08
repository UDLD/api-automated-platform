package com.apiflow;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class Secrets {

  private final byte[] key;

  public Secrets(
    @Value("${platform.secret-key}") String value
  ) throws Exception {
    if (value.length() < 32) throw new IllegalStateException(
      "SECRET_KEY 至少 32 字符"
    );
    key = MessageDigest.getInstance("SHA-256").digest(
      value.getBytes(StandardCharsets.UTF_8)
    );
  }

  public String encrypt(String s) {
    try {
      byte[] iv = new byte[12];
      new SecureRandom().nextBytes(iv);
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(
        Cipher.ENCRYPT_MODE,
        new SecretKeySpec(key, "AES"),
        new GCMParameterSpec(128, iv)
      );
      return (
        Base64.getEncoder().encodeToString(iv) +
        "." +
        Base64.getEncoder().encodeToString(
          c.doFinal(s.getBytes(StandardCharsets.UTF_8))
        )
      );
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  public String decrypt(String s) {
    try {
      String[] p = s.split("\\.");
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(
        Cipher.DECRYPT_MODE,
        new SecretKeySpec(key, "AES"),
        new GCMParameterSpec(128, Base64.getDecoder().decode(p[0]))
      );
      return new String(
        c.doFinal(Base64.getDecoder().decode(p[1])),
        StandardCharsets.UTF_8
      );
    } catch (Exception e) {
      throw new IllegalStateException("密钥无法解密");
    }
  }
}
