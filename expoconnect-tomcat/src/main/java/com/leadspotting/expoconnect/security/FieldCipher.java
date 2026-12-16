package com.leadspotting.expoconnect.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * AES-256-GCM for single text values: {@code enc:v1:} + base64(12-byte random nonce, ciphertext, 16-byte tag).
 * Tampering is detected. Text without the prefix is returned as it is (values saved before encryption was added),
 * and is encrypted the next time it is saved (and once at startup by {@link EncryptExistingData}).
 */
public final class FieldCipher {

	public static final String PREFIX = "enc:v1:";
	private static final SecureRandom RANDOM = new SecureRandom();

	private FieldCipher() {
	}

	public static boolean isEncrypted(String stored) {
		return stored != null && stored.startsWith(PREFIX);
	}

	public static String encrypt(SecretKey key, String plain) {
		if (plain == null) {
			return null;
		}
		try {
			byte[] nonce = new byte[12];
			RANDOM.nextBytes(nonce);
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
			byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
			return PREFIX + Base64.getEncoder().encodeToString(ByteBuffer.allocate(12 + ct.length).put(nonce).put(ct).array());
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("Encryption failed", e);
		}
	}

	public static String decrypt(SecretKey key, String stored) {
		if (!isEncrypted(stored)) {
			return stored;
		}
		try {
			byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
			Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
			c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, all, 0, 12));
			return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
		} catch (GeneralSecurityException | IllegalArgumentException e) {
			throw new IllegalStateException("A stored value can't be decrypted: wrong EXPO_ENCRYPTION_KEY, or the value was changed", e);
		}
	}
}
