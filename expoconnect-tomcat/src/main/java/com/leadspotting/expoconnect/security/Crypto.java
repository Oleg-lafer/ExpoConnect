package com.leadspotting.expoconnect.security;

/**
 * Encrypts and decrypts single database values with the server key (AES-256-GCM, see {@link FieldCipher}).
 * The DAOs call it for the fields stored encrypted (2FA secrets, webhook secrets, notes, chat, emails, Google tokens).
 */
public final class Crypto {

	private static volatile EncryptionKeys keys;

	private Crypto() {
	}

	/** Sets the key at startup. */
	public static void init(EncryptionKeys k) {
		keys = k;
	}

	public static EncryptionKeys keys() {
		EncryptionKeys k = keys;
		if (k == null) {
			throw new IllegalStateException("The ExpoConnect encryption key has not been configured");
		}
		return k;
	}

	public static String encrypt(String plain) {
		return plain == null ? null : FieldCipher.encrypt(keys().fields(), plain);
	}

	/** Text saved before encryption (no "enc:v1:" prefix) is returned as it is. */
	public static String decrypt(String stored) {
		return stored == null ? null : FieldCipher.decrypt(keys().fields(), stored);
	}
}
