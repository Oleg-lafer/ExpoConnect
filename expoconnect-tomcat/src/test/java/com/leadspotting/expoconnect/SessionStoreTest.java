package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.ApiClient.Answer;
import com.leadspotting.expoconnect.auth.Sessions;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.Participant;

/**
 * Sign-ins are kept in the database (table login_session, was Spring Session): the browser keeps only a random token
 * and the database only its SHA-256, so a restarted server or a second server reads the same sign-in.
 */
class SessionStoreTest {

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	private static Participant person(String name) {
		return Db.tx(() -> {
			Long eventId = Daos.events.findBySlug("global-b2b-expo-2026").orElseThrow().getId();
			return Daos.participants.byEvent(eventId).stream().filter(p -> p.getFullName().equals(name)).findFirst().orElseThrow();
		});
	}

	private static String demoSignIn(Participant p) {
		Answer a = new ApiClient().post("DemoSignIn", "participantId", p.getId());
		assertThat(a.ok()).isTrue();
		assertThat(a.raw().headers().allValues("Set-Cookie")).as("no cookie: the token is the sign-in").isEmpty();
		return a.result().path("token").asString();
	}

	private static long stored(String token) {
		return Db.number("select count(*) from expo_AUTH_session where token_hash = ?", Sessions.hash(token));
	}

	/** Was signIn_isKeptInTheDatabase_andWorksWithOnlyTheCookie: there is no cookie any more, the token is all the browser keeps. */
	@Test
	void signIn_isKeptInTheDatabase_andWorksWithOnlyTheToken() {
		Participant tom = person("Tom Becker");
		String token = demoSignIn(tom);
		assertThat(stored(token)).isEqualTo(1);
		assertThat(Db.number("select count(*) from expo_AUTH_session where token_hash = ? or invite_code = ?", token, token))
				.as("the token itself is never stored, only its SHA-256").isZero();
		assertThat(Sessions.hash(token)).hasSize(64).isNotEqualTo(token);
		Instant[] times = Db.first("select last_seen_at, expires_at from expo_AUTH_session where token_hash = ?",
				r -> new Instant[] { r.instant("last_seen_at"), r.instant("expires_at") }, Sessions.hash(token)).orElseThrow();
		assertThat(Duration.between(times[0], times[1])).as("signed out after 8 hours without activity").isEqualTo(Duration.ofHours(8));

		// the next request has nothing but the token: the sign-in is read from the database
		assertThat(new ApiClient().token(token).ok("GetMe").path("participant").path("fullName").asString()).isEqualTo("Tom Becker");

		// a server that has never seen this sign-in (a restart, or a second server) reads the same sign-in: nothing is kept in memory
		Sessions.Session s = Db.tx(() -> Sessions.find(token)).orElseThrow();
		assertThat(s.user().participantId()).isEqualTo(tom.getId());

		// signing out deletes it; the old token no longer signs anyone in
		assertThat(new ApiClient().token(token).post("SignOut").ok()).isTrue();
		assertThat(stored(token)).isZero();
		assertThat(new ApiClient().token(token).post("GetMe").status()).isEqualTo(401);
	}

	/**
	 * Was: a Spring Session whose stored bytes can't be deserialized any more. The equivalents now: a sign-in row that
	 * points at a profile that no longer exists, an expired sign-in, and a garbage token: each is just signed out (401),
	 * never a server error.
	 */
	@Test
	void aStoredSessionThatCantBeReadAnyMore_isJustSignedOut() {
		Participant yael = person("Yael Cohen");
		String token = demoSignIn(yael);
		int changed = Db.update("update expo_AUTH_session set participant_id = -1 where token_hash = ?", Sessions.hash(token));
		assertThat(changed).isEqualTo(1);
		Answer gone = new ApiClient().token(token).post("GetMe");
		assertThat(gone.status()).isEqualTo(401);
		assertThat(gone.errorCode()).isEqualTo("notLoggedIn");

		String expired = demoSignIn(yael);
		Db.update("update expo_AUTH_session set expires_at = ? where token_hash = ?", Instant.now().minusSeconds(1), Sessions.hash(expired));
		Answer old = new ApiClient().token(expired).post("GetMe");
		assertThat(old.status()).isEqualTo(401);
		assertThat(old.errorCode()).isEqualTo("notLoggedIn");
		assertThat(Sessions.cleanup()).as("expired sign-ins are cleaned up").isGreaterThanOrEqualTo(1);
		assertThat(stored(expired)).isZero();

		assertThat(new ApiClient().token("x".repeat(500)).post("GetMe").status()).isEqualTo(401);
	}
}
