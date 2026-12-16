package com.leadspotting.expoconnect.auth;

import java.time.Instant;

/** Test access to the TOTP code generator (the same code an authenticator app shows). */
public final class TotpAccess {

	private TotpAccess() {
	}

	public static String code(String base32Secret, Instant at) {
		return TwoFactorService.totp(TwoFactorService.base32Decode(base32Secret), at.getEpochSecond() / 30);
	}
}
