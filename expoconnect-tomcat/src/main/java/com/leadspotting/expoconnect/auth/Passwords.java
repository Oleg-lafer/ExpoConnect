package com.leadspotting.expoconnect.auth;

import org.mindrot.jbcrypt.BCrypt;

/**
 * Password hashes: BCrypt (cost 10), stored as "{bcrypt}$2a$10$…" (the format the earlier version of ExpoConnect
 * used too, so its accounts keep working).
 */
public final class Passwords {

	private static final String PREFIX = "{bcrypt}";

	private Passwords() {
	}

	public static String hash(String password) {
		return PREFIX + BCrypt.hashpw(password, BCrypt.gensalt(10));
	}

	public static boolean matches(String password, String stored) {
		if (password == null || stored == null) {
			return false;
		}
		String hash = stored.startsWith(PREFIX) ? stored.substring(PREFIX.length()) : stored;
		try {
			return BCrypt.checkpw(password, hash);
		} catch (IllegalArgumentException notBcrypt) {
			return false;
		}
	}
}
