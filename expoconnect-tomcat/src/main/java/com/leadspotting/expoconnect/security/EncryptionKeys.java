package com.leadspotting.expoconnect.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The server's encryption key (spec 17.1: encryption of stored data). One master key, from EXPO_ENCRYPTION_KEY
 * (32 random bytes in base64, or a passphrase of at least 16 characters); a separate key is derived from it for
 * database fields. Use the existing key for the database.
 */
public final class EncryptionKeys {

	private final SecretKey fields;

	public EncryptionKeys(String configured) {
		if (configured == null || configured.isBlank()) {
			throw new IllegalStateException("Set EXPO_ENCRYPTION_KEY to the database's existing encryption key");
		}
		fields = derive(parse(configured.trim()), "expoconnect/fields/v1");
	}

	/** For database fields (2FA secrets, webhook secrets, Google tokens, private notes, chat, emails). */
	public SecretKey fields() {
		return fields;
	}

	/** 32 bytes in base64, or a passphrase stretched with PBKDF2. */
	public static byte[] parse(String value) {
		try {
			byte[] raw = Base64.getDecoder().decode(value);
			if (raw.length == 32) {
				return raw;
			}
		} catch (IllegalArgumentException notBase64) {
			// a passphrase
		}
		if (value.length() < 16) {
			throw new IllegalStateException("EXPO_ENCRYPTION_KEY must be 32 random bytes in base64 or a passphrase of at least 16 characters");
		}
		try {
			SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
			return f.generateSecret(new PBEKeySpec(value.toCharArray(), "expoconnect-master-key".getBytes(StandardCharsets.UTF_8), 210_000, 256))
					.getEncoded();
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	/** A key for one purpose: HMAC-SHA256(master, purpose). */
	static SecretKey derive(byte[] master, String purpose) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(master, "HmacSHA256"));
			return new SecretKeySpec(mac.doFinal(purpose.getBytes(StandardCharsets.UTF_8)), "AES");
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}
}
