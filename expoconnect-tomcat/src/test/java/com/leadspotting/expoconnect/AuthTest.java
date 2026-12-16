package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import com.leadspotting.expoconnect.ApiClient.Answer;
import com.leadspotting.expoconnect.auth.LoginThrottle;
import com.leadspotting.expoconnect.auth.Passwords;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.UserAccount;

/** Signing in and out through ExpoConnect.jsp: options, demo picker, password, tokens, roles, errors. */
class AuthTest {

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	@BeforeEach
	void throttle() {
		LoginThrottle.reset();
	}

	@Test
	void signInPage_options_andDemoPicker() {
		ApiClient anon = new ApiClient();
		Answer get = anon.get("Command=GetAuthOptions");
		assertThat(get.ok()).isTrue();
		assertThat(get.raw().headers().firstValue("Access-Control-Allow-Origin")).contains("*");
		JsonNode options = get.result();
		assertThat(options.path("demo").asBoolean()).isTrue();
		assertThat(options.path("password").asBoolean()).isTrue();
		assertThat(options.path("signedIn").asBoolean()).isFalse();
		assertThat(options.path("event").path("name").asString()).isEqualTo("Global B2B Expo 2026");

		JsonNode he = new ApiClient().lang("he").ok("GetAuthOptions", "event", "global-b2b-expo-2026");
		assertThat(he.path("event").path("name").asString()).isEqualTo("תערוכת B2B הבינלאומית 2026");
		assertThat(he.path("demo").asBoolean()).as("a sign-up link shows no demo picker").isFalse();

		JsonNode users = anon.ok("GetDemoUsers");
		assertThat(users.get("featured")).extracting(f -> f.path("person").path("fullName").asString())
				.contains("Tom Becker", "Yael Cohen", "Noa Shapira", "Ravi Sharma", "Maya Levi");
		assertThat(users.get("others").size()).isGreaterThan(30);
	}

	@Test
	void demoSignIn_me_switchedOffAndSignOut() {
		ApiClient tom = new ApiClient();
		JsonNode users = tom.ok("GetDemoUsers");
		long tomId = 0;
		for (JsonNode f : users.get("featured")) {
			if ("Tom Becker".equals(f.path("person").path("fullName").asString())) {
				tomId = f.path("person").path("id").asLong();
			}
		}
		JsonNode signedIn = tom.ok("DemoSignIn", "participantId", tomId);
		assertThat(signedIn.path("next").asString()).isEqualTo("home.html");
		tom.token(signedIn.path("token").asString());

		JsonNode me = tom.ok("GetMe");
		assertThat(me.path("registration").asString()).isEqualTo("DONE");
		assertThat(me.path("participant").path("fullName").asString()).isEqualTo("Tom Becker");
		assertThat(me.path("participant").path("organization").path("name").asString()).isEqualTo("NordMart Retail");
		assertThat(me.path("participant").path("interests").size()).isEqualTo(2);
		assertThat(me.path("account").path("method").asString()).isEqualTo("demo");
		assertThat(me.path("event").path("days").size()).isEqualTo(3);
		assertThat(tom.ok("GetAuthOptions").path("signedIn").asBoolean()).isTrue();

		// organizers land on the dashboard
		assertThat(new ApiClient().demo("Noa Shapira").ok("GetMe").path("participant").path("type").asString()).isEqualTo("ORGANIZER");

		tom.ok("SignOut");
		Answer after = tom.post("GetMe");
		assertThat(after.status()).isEqualTo(401);
		assertThat(after.errorCode()).isEqualTo("notLoggedIn");
	}

	@Test
	void errors_unknownCommand_postOnly_language() {
		Answer unknown = new ApiClient().post("NoSuchCommand");
		assertThat(unknown.status()).isEqualTo(400);
		assertThat(unknown.body().path("errorCode").asString()).isEqualTo("UNSUPPORTED_COMMAND");
		assertThat(unknown.body().path("status").asString()).isEqualTo("error");

		assertThat(new ApiClient().get("Command=GetMe").status()).as("signed-in commands are POST only").isEqualTo(405);

		Answer he = new ApiClient().lang("he").post("GetMe");
		assertThat(he.status()).isEqualTo(401);
		assertThat(he.message()).doesNotContain("Please");

		JsonNode list = new ApiClient().ok("ListCommands");
		assertThat(list).extracting(c -> c.path("command").asString()).contains("SignIn", "GetMe");
	}

	@Test
	void passwordSignIn_wrongPassword_throttle() {
		String email = "pw-user@example.org";
		Db.tx(() -> {
			UserAccount a = new UserAccount();
			a.setEmail(email);
			a.setPasswordHash(Passwords.hash("correct horse battery"));
			a.setEmailVerified(true);
			Daos.accounts.insert(a);
			Participant p = Daos.participants.byEvent(Daos.events.first().orElseThrow().getId()).stream()
					.filter(x -> "Lena Hoffmann".equals(x.getFullName())).findFirst().orElseThrow();
			p.setAccount(a);
			Daos.participants.update(p);
		});

		Answer wrong = new ApiClient().post("SignIn", "email", email, "password", "wrong password!");
		assertThat(wrong.status()).isEqualTo(401);
		assertThat(wrong.errorCode()).isEqualTo("badCredentials");

		JsonNode ok = new ApiClient().ok("SignIn", "email", "PW-User@Example.org ", "password", "correct horse battery");
		assertThat(ok.path("next").asString()).isEqualTo("home.html");
		ApiClient lena = new ApiClient().token(ok.path("token").asString());
		JsonNode me = lena.ok("GetMe");
		assertThat(me.path("participant").path("fullName").asString()).isEqualTo("Lena Hoffmann");
		assertThat(me.path("account").path("method").asString()).isEqualTo("password");
		assertThat(me.path("events").size()).isEqualTo(1);

		for (int i = 0; i < 5; i++) {
			new ApiClient().post("SignIn", "email", email, "password", "nope nope nope");
		}
		assertThat(new ApiClient().post("SignIn", "email", email, "password", "correct horse battery").status())
				.as("locked after 5 wrong passwords").isEqualTo(429);
	}

	@Test
	void rejectedRegistration_seesOnlyAccountCommands() {
		ApiClient elena = new ApiClient().demo("Elena Georgiou");
		Long id = elena.ok("GetMe").path("participant").path("id").asLong();
		Db.tx(() -> {
			Participant p = Daos.participants.find(id);
			p.setApproval(ApprovalStatus.REJECTED);
			Daos.participants.update(p);
		});
		try {
			JsonNode me = elena.ok("GetMe");
			assertThat(me.path("approval").asString()).isEqualTo("REJECTED");
			Answer blocked = elena.post("SetLinkedin", "username", "elena-g");
			assertThat(blocked.status()).isEqualTo(403);
			assertThat(blocked.errorCode()).isEqualTo("registrationRejected");
		} finally {
			Db.tx(() -> {
				Participant p = Daos.participants.find(id);
				p.setApproval(ApprovalStatus.APPROVED);
				Daos.participants.update(p);
			});
		}
	}

	@Test
	void participantUpdates_writeOnlyChangedColumns() throws Exception {
		Long id = Db.tx(() -> Daos.participants.byEvent(Daos.events.first().orElseThrow().getId()).get(0).getId());
		String oldTitle = Db.tx(() -> Daos.participants.find(id).getTitle());
		// two requests at the same time read the same person; the registration desk marks the arrival and commits,
		// then the profile edit (which read the person before that) saves a new title
		CountDownLatch bothRead = new CountDownLatch(2);
		CountDownLatch deskDone = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<?> desk = pool.submit(() -> {
				Db.tx(() -> {
					Participant p = Daos.participants.find(id);
					bothRead.countDown();
					await(bothRead);
					p.setArrivedAt(App.now());
					p.setArrivalMarkedBy("Noa Shapira");
					Daos.participants.update(p);
				});
				deskDone.countDown();
			});
			Future<?> profile = pool.submit(() -> Db.tx(() -> {
				Participant p = Daos.participants.find(id);
				bothRead.countDown();
				await(deskDone);
				p.setTitle("Changed title");
				Daos.participants.update(p);
			}));
			desk.get(30, TimeUnit.SECONDS);
			profile.get(30, TimeUnit.SECONDS);
		} finally {
			pool.shutdownNow();
		}
		Participant fresh = Db.tx(() -> Daos.participants.find(id));
		assertThat(fresh.getTitle()).isEqualTo("Changed title");
		assertThat(fresh.getArrivalMarkedBy()).as("the profile edit kept the arrival").isEqualTo("Noa Shapira");
		Db.tx(() -> {
			Participant p = Daos.participants.find(id);
			p.setTitle(oldTitle);
			p.setArrivedAt(null);
			p.setArrivalMarkedBy(null);
			Daos.participants.update(p);
		});
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(20, TimeUnit.SECONDS)) {
				throw new IllegalStateException("Timed out waiting for the other transaction");
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}
}
