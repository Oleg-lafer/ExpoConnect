package com.leadspotting.expoconnect.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.db.Db;

/**
 * Sign-ins (table login_session). Signing in makes a random token: the browser keeps it and sends it with every
 * call ("Token"); the database keeps only its SHA-256, so a copy of the database can't be used to sign in.
 * A sign-in ends after 8 hours without use, or when the person signs out.
 */
public final class Sessions {

	public static final Duration TTL = Duration.ofHours(8);
	/** A password sign-in waiting for its two-step code is valid this long. */
	public static final Duration PENDING_2FA_TTL = Duration.ofMinutes(10);
	private static final SecureRandom RANDOM = new SecureRandom();

	private Sessions() {
	}

	/** One sign-in. pending2fa: the password was right, the code from the authenticator app is still missing. */
	public record Session(Long id, SignedInUser user, boolean pending2fa, String inviteCode, Boolean inviteNews, Long calendarLinkFor,
			Instant createdAt, Instant lastSeenAt) {
	}

	/** Starts a sign-in; returns the token for the browser. */
	public static String create(SignedInUser user, boolean pending2fa) {
		String token = newToken();
		Instant now = App.now();
		Db.insert("insert into expo_AUTH_session (token_hash, account_id, participant_id, email, method, super_admin, pending_2fa, created_at,"
				+ " last_seen_at, expires_at) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", hash(token), user.accountId(), user.participantId(), user.email(),
				user.method(), user.superAdmin(), pending2fa, now, now, now.plus(pending2fa ? PENDING_2FA_TTL : TTL));
		return token;
	}

	/** The sign-in for this token, if it is still valid; using it extends it by another 8 hours. */
	public static Optional<Session> find(String token) {
		if (token == null || token.isBlank() || token.length() > 200) {
			return Optional.empty();
		}
		Instant now = App.now();
		Optional<Session> s = Db.first("select * from expo_AUTH_session where token_hash = ? and expires_at > ?", r -> new Session(r.lng("id"),
				new SignedInUser(r.lng("account_id"), r.lng("participant_id"), r.str("email"), r.str("method"), r.flag("super_admin")),
				r.flag("pending_2fa"), r.str("invite_code"), r.bool("invite_news"), r.lng("calendar_link_for"), r.instant("created_at"),
				r.instant("last_seen_at")), hash(token.trim()), now);
		s.filter(x -> !x.pending2fa() && x.lastSeenAt().isBefore(now.minusSeconds(60)))
				.ifPresent(x -> Db.update("update expo_AUTH_session set last_seen_at = ?, expires_at = ? where id = ?", now, now.plus(TTL), x.id()));
		return s;
	}

	/** The person now works in another event (or just joined one). */
	public static void setParticipant(String token, Long participantId) {
		Db.update("update expo_AUTH_session set participant_id = ? where token_hash = ?", participantId, hash(token));
	}

	/** Remembers an invite being claimed through Google sign-in (the token goes with the browser to Google and back). */
	public static void setInvite(String token, String code, boolean news) {
		Db.update("update expo_AUTH_session set invite_code = ?, invite_news = ? where token_hash = ?", code, news, hash(token));
	}

	public static void setCalendarLinkFor(String token, Long participantId) {
		Db.update("update expo_AUTH_session set calendar_link_for = ? where token_hash = ?", participantId, hash(token));
	}

	public static void delete(String token) {
		if (token != null && !token.isBlank()) {
			Db.update("delete from expo_AUTH_session where token_hash = ?", hash(token.trim()));
		}
	}

	/** Signs the account out everywhere (password changed, account deleted). */
	public static void deleteForAccount(Long accountId) {
		Db.update("delete from expo_AUTH_session where account_id = ?", accountId);
	}

	/** Deletes expired sign-ins (a background job, every 10 minutes). */
	public static int cleanup() {
		return Db.update("delete from expo_AUTH_session where expires_at <= ?", App.now());
	}

	static String newToken() {
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	public static String hash(String s) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
