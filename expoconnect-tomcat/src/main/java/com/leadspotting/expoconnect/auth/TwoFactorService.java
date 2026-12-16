package com.leadspotting.expoconnect.auth;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.service.HttpStatus;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;


import com.leadspotting.expoconnect.model.UserAccount;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.QrCodes;

/**
 * Two-factor sign-in (spec 17.1 "2FA for admins") with any authenticator app (Google Authenticator, Microsoft
 * Authenticator, 1Password…): time-based one-time codes, RFC 6238, computed here — no outside service. Ten
 * one-time recovery codes are shown once when it is switched on.
 */
public final class TwoFactorService {

	private TwoFactorService() {
	}


	private static final String ISSUER = "ExpoConnect";
	private static final int RECOVERY_CODES = 10;
	private static final SecureRandom RANDOM = new SecureRandom();

	/** Last time step used per account, so a code can't be used twice. */
	private static final Map<Long, Long> lastStep = new ConcurrentHashMap<>();

	public record Setup(String secret, String uri, String qrSvg) {
	}

	/** A new secret (not active until confirmed with a code from the app). */
	public static Setup setup(SignedInUser user) {
		UserAccount a = account(user);
		if (a.isTotpEnabled()) {
			throw new ApiException(HttpStatus.CONFLICT, "twoFactorAlreadyOn");
		}
		byte[] key = new byte[20];
		RANDOM.nextBytes(key);
		String secret = base32(key);
		a.setTotpSecret(secret);
		Daos.accounts.update(a);
		String label = URLEncoder.encode(ISSUER + ":" + a.getEmail(), StandardCharsets.UTF_8).replace("+", "%20");
		String uri = "otpauth://totp/" + label + "?secret=" + secret + "&issuer=" + ISSUER + "&algorithm=SHA1&digits=6&period=30";
		return new Setup(secret, uri, QrCodes.svg(uri));
	}

	/** Confirms the app works and switches 2FA on; returns the recovery codes (shown once). */
	public static List<String> enable(SignedInUser user, String code) {
		UserAccount a = account(user);
		if (a.getTotpSecret() == null) {
			throw ApiException.badRequest("validation");
		}
		if (!checkTotp(a, code)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "twoFactorWrongCode");
		}
		a.setTotpEnabled(true);
		List<String> codes = new ArrayList<>();
		List<String> hashes = new ArrayList<>();
		for (int i = 0; i < RECOVERY_CODES; i++) {
			byte[] r = new byte[5];
			RANDOM.nextBytes(r);
			String c = base32(r).toLowerCase();
			c = c.substring(0, 4) + "-" + c.substring(4, 8);
			codes.add(c);
			hashes.add(sha256(c));
		}
		a.setRecoveryCodes(String.join(";", hashes));
		Daos.accounts.update(a);
		AuditService.log(user, null, "security.2faOn", "account", a.getId(), a.getEmail(), null);
		return codes;
	}
	public static void disable(SignedInUser user, String code) {
		UserAccount a = account(user);
		if (!a.isTotpEnabled()) {
			return;
		}
		if (!verify(a, code)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "twoFactorWrongCode");
		}
		a.setTotpEnabled(false);
		a.setTotpSecret(null);
		a.setRecoveryCodes(null);
		Daos.accounts.update(a);
		AuditService.log(user, null, "security.2faOff", "account", a.getId(), a.getEmail(), null);
	}

	/** Second step of signing in: an app code or a recovery code (which is then used up). Throttled like passwords. */
	public static void verifySignIn(Long accountId, String code) {
		UserAccount a = Daos.accounts.get(accountId).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "notLoggedIn"));
		String key = "2fa:" + a.getEmail();
		LoginThrottle.check(key);
		if (!verify(a, code)) {
			LoginThrottle.failed(key);
			throw new ApiException(HttpStatus.UNAUTHORIZED, "twoFactorWrongCode");
		}
		LoginThrottle.succeeded(key);
	}

	public static boolean isEnabled(Long accountId) {
		return accountId != null && Daos.accounts.get(accountId).map(UserAccount::isTotpEnabled).orElse(false);
	}

	public static int recoveryCodesLeft(UserAccount a) {
		return a.getRecoveryCodes() == null || a.getRecoveryCodes().isBlank() ? 0 : a.getRecoveryCodes().split(";").length;
	}

	private static boolean verify(UserAccount a, String code) {
		if (code == null) {
			return false;
		}
		String c = code.trim().toLowerCase();
		if (c.matches("[a-z2-7]{4}-[a-z2-7]{4}") && a.getRecoveryCodes() != null) {
			String h = sha256(c);
			List<String> left = new ArrayList<>(List.of(a.getRecoveryCodes().split(";")));
			if (left.remove(h)) {
				a.setRecoveryCodes(String.join(";", left));
				Daos.accounts.update(a);
				return true;
			}
			return false;
		}
		return checkTotp(a, c);
	}

	private static boolean checkTotp(UserAccount a, String code) {
		if (code == null || !code.trim().matches("\\d{6}") || a.getTotpSecret() == null) {
			return false;
		}
		long step = App.clock().millis() / 30_000;
		byte[] key = base32Decode(a.getTotpSecret());
		for (long s = step - 1; s <= step + 1; s++) {
			if (totp(key, s).equals(code.trim())) {
				Long used = lastStep.get(a.getId());
				if (used != null && used >= s) {
					return false; // this code was used already
				}
				lastStep.put(a.getId(), s);
				return true;
			}
		}
		return false;
	}

	/** RFC 6238 / 4226: HMAC-SHA1 of the time step, dynamic truncation, 6 digits. */
	static String totp(byte[] key, long step) {
		try {
			Mac mac = Mac.getInstance("HmacSHA1");
			mac.init(new SecretKeySpec(key, "HmacSHA1"));
			byte[] h = mac.doFinal(java.nio.ByteBuffer.allocate(8).putLong(step).array());
			int o = h[h.length - 1] & 0xf;
			int bin = ((h[o] & 0x7f) << 24) | ((h[o + 1] & 0xff) << 16) | ((h[o + 2] & 0xff) << 8) | (h[o + 3] & 0xff);
			return String.format("%06d", bin % 1_000_000);
		} catch (java.security.GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	/** For tests: the code an authenticator app would show now. */
	static String currentCode(String secret) {
		return totp(base32Decode(secret), App.clock().millis() / 30_000);
	}

	private static UserAccount account(SignedInUser user) {
		if (user.accountId() == null) {
			throw new ApiException(HttpStatus.FORBIDDEN, "accountRequired");
		}
		return Daos.accounts.get(user.accountId()).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "notLoggedIn"));
	}

	private static final String B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

	static String base32(byte[] data) {
		StringBuilder sb = new StringBuilder();
		int buffer = 0, bits = 0;
		for (byte b : data) {
			buffer = (buffer << 8) | (b & 0xff);
			bits += 8;
			while (bits >= 5) {
				sb.append(B32.charAt((buffer >> (bits - 5)) & 31));
				bits -= 5;
			}
		}
		if (bits > 0) {
			sb.append(B32.charAt((buffer << (5 - bits)) & 31));
		}
		return sb.toString();
	}

	static byte[] base32Decode(String s) {
		java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
		int buffer = 0, bits = 0;
		for (char ch : s.toUpperCase().toCharArray()) {
			int v = B32.indexOf(ch);
			if (v < 0) {
				continue;
			}
			buffer = (buffer << 5) | v;
			bits += 5;
			if (bits >= 8) {
				out.write((buffer >> (bits - 8)) & 0xff);
				bits -= 8;
			}
		}
		return out.toByteArray();
	}

	private static String sha256(String s) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
