package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.ApiClient.Answer;
import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.auth.LoginThrottle;
import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.model.UserAccount;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.web.Config;

import tools.jackson.databind.JsonNode;

/**
 * Sign-up, registration and organizer approval, over ExpoConnect.jsp with sign-in tokens. Scenarios that change an
 * event's people run in their own test event (with its own sign-up link); the demo event is only read.
 */
class AuthApiTest {

	private static final String DEMO_SLUG = "global-b2b-expo-2026";

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	@BeforeEach
	void throttle() {
		LoginThrottle.reset();
	}

	private static Event event() {
		return Db.tx(() -> Daos.events.findBySlug(DEMO_SLUG).orElseThrow());
	}

	private static Participant demoPerson(String name) {
		Long eventId = event().getId();
		return Db.tx(() -> Daos.participants.byEvent(eventId).stream().filter(p -> p.getFullName().equals(name)).findFirst().orElseThrow());
	}

	private static String unique(String local, String domain) {
		return local + "." + System.nanoTime() + "@" + domain;
	}

	/** Gives the test event a sign-up link (slug), like an event a super-admin created. */
	private static String withSlug(TestFixture.World w) {
		String slug = "auth-api-" + System.nanoTime();
		Db.tx(() -> {
			Event e = Daos.events.find(w.event().getId());
			e.setSlug(slug);
			Daos.events.update(e);
		});
		return slug;
	}

	private static Map<String, Object> map(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i + 1 < kv.length; i += 2) {
			m.put((String) kv[i], kv[i + 1]);
		}
		return m;
	}

	@Test
	void apiNeedsSignIn() {
		Answer me = new ApiClient().post("GetMe");
		assertThat(me.status()).isEqualTo(401);
		assertThat(me.errorCode()).isEqualTo("notLoggedIn");
		assertThat(new ApiClient().post("GetDashboard").status()).isEqualTo(401);
		Answer options = new ApiClient().get("Command=GetAuthOptions");
		assertThat(options.ok()).isTrue();
		assertThat(options.result().path("demo").asBoolean()).isTrue();
	}

	/**
	 * Was writesWithoutCsrfToken_areRejected. There are no cookies and no CSRF tokens any more: a sign-in is a token the
	 * page sends itself in the form, so a form another site posts carries no sign-in. Checked: no cookie is ever set,
	 * credentials aren't allowed cross-site, and a write without the token (or with a made-up one) is refused.
	 */
	@Test
	void writesWithoutSignInToken_areRejected() {
		String email = unique("csrf", "example-co.test");
		Answer signUp = new ApiClient().post("SignUp", "email", email, "password", "long-enough-pw", "fullName", "Csrf Test");
		assertThat(signUp.ok()).as(String.valueOf(signUp.body())).isTrue();
		assertThat(signUp.raw().headers().allValues("Set-Cookie")).as("no sign-in cookie").isEmpty();
		assertThat(signUp.raw().headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();

		Answer noToken = new ApiClient().post("ChangePassword", "current", "long-enough-pw", "password", "another-long-pw");
		assertThat(noToken.status()).isEqualTo(401);
		assertThat(noToken.errorCode()).isEqualTo("notLoggedIn");
		Answer forged = new ApiClient().token("made-up-" + System.nanoTime()).post("ChangePassword", "current", "long-enough-pw", "password",
				"another-long-pw");
		assertThat(forged.status()).isEqualTo(401);
		assertThat(forged.errorCode()).isEqualTo("notLoggedIn");
		// the page's own call, with its token, works
		new ApiClient().token(signUp.result().path("token").asString()).ok("ChangePassword", "current", "long-enough-pw", "password",
				"another-long-pw");
	}

	@Test
	void signUp_register_waitForApproval_thenBook() {
		TestFixture.World w = TestFixture.create(0, 12, 2);
		String slug = withSlug(w);
		Participant organizer = TestFixture.staff(w, ParticipantType.ORGANIZER, "Olga Organizer");
		long n = System.nanoTime();
		String email = "Dana." + n + "@Example-Co.test";
		String lower = email.toLowerCase(Locale.ROOT);

		ApiClient dana = new ApiClient();
		JsonNode signedUp = dana.ok("SignUp", "email", email, "password", "long-enough-pw", "fullName", "Dana Quorndale");
		assertThat(signedUp.path("next").asString()).isEqualTo("register.html");
		dana.token(signedUp.path("token").asString());
		JsonNode me = dana.ok("GetMe", "event", slug);
		assertThat(me.path("registration").asString()).isEqualTo("REQUIRED");
		assertThat(me.path("account").path("email").asString()).isEqualTo(lower);
		assertThat(me.path("event").path("categories").path(0).path("id").isNumber()).isTrue();
		Answer dash = dana.post("GetDashboard");
		assertThat(dash.status()).isEqualTo(403);
		assertThat(dash.errorCode()).isEqualTo("registrationRequired");

		Long sector = w.food().getId();
		JsonNode registered = dana.ok("Register", "Data", map("eventSlug", slug, "fullName", "Dana Quorndale", "title", "Buyer", "type", "BUYER",
				"company", "Levi Foods Test " + n, "country", "Israel", "interestIds", List.of(sector), "businessNeed", "Looking for suppliers",
				"linkedinUsername", "dana-quorndale"));
		assertThat(registered.path("next").asString()).isEqualTo("home.html");
		me = dana.ok("GetMe");
		assertThat(me.path("approval").asString()).isEqualTo("PENDING");
		assertThat(me.path("participant").path("type").asString()).isEqualTo("BUYER");
		Long danaId = Db.tx(() -> Daos.participants.byEmailIgnoreCase(lower).get(0).getId());

		// pending: can't book, and others can't see her
		Map<String, Object> request = map("recipientId", w.foodExhibitor().getId(), "date", w.day().toString(), "time", "10:00", "durationMinutes", 30,
				"locationPreference", "TABLE");
		Answer blocked = dana.post("RequestMeeting", "Data", request);
		assertThat(blocked.status()).isEqualTo(403);
		assertThat(blocked.errorCode()).isEqualTo("notApproved");
		ApiClient tom = TestFixture.client(w.autoExhibitor());
		assertThat(tom.ok("GetParticipants", "eventId", w.event().getId(), "q", "Quorndale").size()).isZero();
		assertThat(tom.post("GetParticipant", "id", danaId).status()).isEqualTo(404);

		// only the organizer can approve
		assertThat(tom.post("GetRegistrations").status()).isEqualTo(403);
		ApiClient noa = TestFixture.client(organizer);
		assertThat(noa.ok("GetRegistrations").path("items").path(0).path("email").asString()).isEqualTo(lower);
		assertThat(noa.ok("ApproveRegistration", "id", danaId).path("approval").asString()).isEqualTo("APPROVED");

		assertThat(dana.ok("GetMe").path("approval").asString()).isEqualTo("APPROVED");
		assertThat(tom.ok("GetParticipants", "eventId", w.event().getId(), "q", "Quorndale").size()).isEqualTo(1);
		// approved: the approval gate is passed (200, or 409 if the exhibitor happens to be busy at that time)
		Answer booked = dana.post("RequestMeeting", "Data", request);
		assertThat(booked.status()).as(String.valueOf(booked.body())).isIn(200, 409);

		// sign out, then back in with the password
		assertThat(dana.post("SignOut").ok()).isTrue();
		assertThat(dana.post("GetMe").status()).as("the stored sign-in is gone").isEqualTo(401);
		JsonNode back = new ApiClient().ok("SignIn", "email", lower, "password", "long-enough-pw");
		assertThat(back.path("next").asString()).isEqualTo("home.html");
	}

	@Test
	void wrongPasswords_areRejected_thenLockedOut() {
		String email = unique("lock", "example-co.test");
		new ApiClient().ok("SignUp", "email", email, "password", "correct-horse", "fullName", "Lock Test");
		for (int i = 0; i < 5; i++) {
			Answer wrong = new ApiClient().post("SignIn", "email", email, "password", "nope-nope");
			assertThat(wrong.status()).isEqualTo(401);
			assertThat(wrong.errorCode()).isEqualTo("badCredentials");
		}
		Answer locked = new ApiClient().post("SignIn", "email", email, "password", "correct-horse");
		assertThat(locked.status()).isEqualTo(429);
		assertThat(locked.errorCode()).isEqualTo("tooManyAttempts");
	}

	@Test
	void demoLogin_onlyForTheFictionalPeople() {
		TestFixture.World w = TestFixture.create(0, 12, 1);
		Participant p = Db.tx(() -> register(AccountService.signUp(unique("real", "example-co.test"), "long-enough-pw", "Real Person", "en"), w,
				"Real Co Test " + System.nanoTime()));
		assertThat(new ApiClient().post("DemoSignIn", "participantId", p.getId()).status()).isEqualTo(404);
	}

	@Test
	void googleSignIn_claimsPreRegisteredProfile_onlyWithVerifiedEmail() {
		TestFixture.World w = TestFixture.create(0, 12, 1);
		long n = System.nanoTime();
		String email = "pre." + n + "@company-x.test";
		Participant pre = Db.tx(() -> {
			Participant p = new Participant();
			p.setEvent(Daos.events.find(w.event().getId()));
			p.setOrganization(Daos.organizations.find(w.buyer().getOrganization().getId()));
			p.setFullName("Pre Registered");
			p.setEmail(email);
			p.setType(ParticipantType.BUYER);
			return Daos.participants.insert(p);
		});

		// a password sign-up (email not verified) can't take over that profile
		assertThatThrownBy(() -> Db.tx(() -> AccountService.signUp(email, "long-enough-pw", "Impostor", "en")))
				.isInstanceOf(ApiException.class).extracting("code").isEqualTo("emailPreRegistered");
		assertThatThrownBy(() -> Db.tx(() -> AccountService.signInWithGoogle("sub-unverified-" + n, email, false, "Pre", null)))
				.isInstanceOf(ApiException.class).extracting("code").isEqualTo("googleEmailUnverified");
		SignedInUser u = Db.tx(() -> AccountService.signInWithGoogle("sub-pre-" + n, email.replace("pre.", "PRE."), true, "Pre", null));
		assertThat(u.participantId()).isEqualTo(pre.getId());
		assertThat(Db.tx(() -> AccountService.landingPage(u))).isEqualTo("home.html");
	}

	@Test
	void googleSignIn_withTheSameVerifiedEmail_removesTheUnverifiedPassword() {
		long n = System.nanoTime();
		String email = "owner." + n + "@company-y.test";
		Db.tx(() -> AccountService.signUp(email, "typed-by-someone", "Owner", "en"));
		SignedInUser viaGoogle = Db.tx(() -> AccountService.signInWithGoogle("sub-owner-" + n, email, true, "Owner", null));
		assertThat(viaGoogle.method()).isEqualTo("google");
		assertThatThrownBy(() -> Db.tx(() -> AccountService.signIn(email, "typed-by-someone")))
				.isInstanceOf(ApiException.class).extracting("code").isEqualTo("badCredentials");
	}

	@Test
	void organizerEmails_becomeOrganizers_withoutApproval() {
		TestFixture.World w = TestFixture.create(0, 12, 1);
		long n = System.nanoTime();
		String ops = "Ops." + n + "@Expo-Organizer.test";
		String before = Config.get("expo.organizer-emails", null);
		Config.set("expo.organizer-emails", ops.toLowerCase(Locale.ROOT));
		try {
			SignedInUser opsUser = Db.tx(() -> AccountService.signUp(ops, "long-enough-pw", "Ops", "en"));
			Participant organizer = Db.tx(() -> register(opsUser, w, "Ops Co Test " + n));
			assertThat(organizer.getType()).isEqualTo(ParticipantType.ORGANIZER);
			assertThat(organizer.getApproval()).isEqualTo(ApprovalStatus.APPROVED);
			assertThat(Db.tx(() -> AccountService.landingPage(opsUser.withParticipant(organizer.getId())))).isEqualTo("admin.html");

			Participant other = Db.tx(() -> register(AccountService.signUp("someone." + n + "@expo-organizer.test", "long-enough-pw", "Someone", "en"), w,
					"Someone Co Test " + n));
			assertThat(other.getApproval()).isEqualTo(ApprovalStatus.PENDING);
		} finally {
			Config.set("expo.organizer-emails", before);
		}
	}

	private static Participant register(SignedInUser u, TestFixture.World w, String company) {
		Long sector = w.food().getId();
		return AccountService.register(u, w.event().getId(), new AccountService.RegistrationCommand("Real Person", "CEO", "EXHIBITOR", company, "Israel",
				null, null, null, List.of(sector), List.of(sector), null, null, null, "real-person"), "en");
	}

	// ---------------------------------------------------------------- short sign-up, super-admin, exports, busy check

	@Test
	void shortSignUp_needsOnlyNameEmailCompanyLinkedin() {
		TestFixture.World w = TestFixture.create(0, 12, 1);
		String slug = withSlug(w);
		long n = System.nanoTime();
		ApiClient s = new ApiClient();
		JsonNode joined = s.ok("JoinEvent", "Data", map("eventSlug", slug, "fullName", "Short Signup", "email", unique("short", "signup-co.test"),
				"password", "long-enough-pw", "company", "Short Co Test " + n, "linkedinUsername", "https://www.linkedin.com/in/short-signup/",
				"termsAccepted", true));
		assertThat(joined.path("next").asString()).isEqualTo("home.html");
		s.token(joined.path("token").asString());
		JsonNode me = s.ok("GetMe");
		assertThat(me.path("participant").path("type").asString()).isEqualTo("VISITOR");
		assertThat(me.path("participant").path("linkedinUsername").asString()).isEqualTo("short-signup");
		assertThat(me.path("approval").asString()).isEqualTo("PENDING");
		assertThat(me.path("profileComplete").asBoolean()).isFalse();
		// the optional questions later (the Discover nudge)
		JsonNode saved = s.ok("SaveProfile", "Data", map("type", "BUYER", "interestIds", List.of(w.food().getId())));
		assertThat(saved.path("type").asString()).isEqualTo("BUYER");
		assertThat(s.ok("GetMe").path("profileComplete").asBoolean()).isTrue();
		// LinkedIn is required
		Answer noLi = new ApiClient().post("JoinEvent", "Data", map("eventSlug", slug, "fullName", "No Li", "email", unique("noli", "signup-co.test"),
				"password", "long-enough-pw", "company", "X Co Test " + n, "termsAccepted", true));
		assertThat(noLi.status()).isEqualTo(400);
		assertThat(noLi.errorCode()).isEqualTo("linkedinRequired");
	}

	@Test
	void superAdmin_createsAnEvent_withSignupLink_andManagesIt() {
		Participant mayaProfile = demoPerson("Maya Levi");
		Long mayaAccount = mayaProfile.getAccount().getId();
		Long lastBefore = Db.tx(() -> Daos.accounts.find(mayaAccount).getLastParticipantId());
		try {
			ApiClient maya = new ApiClient().demo("Maya Levi");
			assertThat(maya.ok("GetMyEvents")).extracting(e -> e.path("slug").asString()).contains(DEMO_SLUG);
			JsonNode created = maya.ok("CreateEvent", "Data", map("name", "Food Week Test", "startDate", "2027-05-10", "endDate", "2027-05-11", "city", "Haifa"));
			String slug = created.path("slug").asString();
			assertThat(slug).startsWith("food-week-test");
			assertThat(created.path("status").asString()).isEqualTo("DRAFT");
			assertThat(created.path("next").asString()).isEqualTo("event.html");
			// now in the new event as its organizer: everything is editable
			assertThat(maya.ok("GetEventSettings").path("name").asString()).isEqualTo("Food Week Test");
			assertThat(maya.ok("GetSectors").size()).isEqualTo(8);
			assertThat(maya.ok("GetTables").size()).isEqualTo(10);
			Answer bad = maya.post("SaveEventSettings", "Data", map("status", "OPEN", "endDate", "2027-05-09"));
			assertThat(bad.status()).isEqualTo(400);
			assertThat(bad.errorCode()).isEqualTo("invalidDates");
			JsonNode saved = maya.ok("SaveEventSettings", "Data", map("status", "OPEN", "bufferMinutes", 10));
			assertThat(saved.path("status").asString()).isEqualTo("OPEN");
			assertThat(saved.path("bufferMinutes").asInt()).isEqualTo(10);
			// its sign-up link works for new people
			JsonNode options = new ApiClient().get("Command=GetAuthOptions&event=" + slug).result();
			assertThat(options.path("event").path("name").asString()).isEqualTo("Food Week Test");
			assertThat(options.path("registrationOpen").asBoolean()).isTrue();
			// ordinary users can't create events
			assertThat(new ApiClient().demo("Tom Becker").post("CreateEvent", "Data", map("name", "Nope", "startDate", "2027-01-01")).status())
					.isEqualTo(403);
		} finally {
			Db.tx(() -> {
				UserAccount a = Daos.accounts.find(mayaAccount);
				a.setLastParticipantId(lastBefore);
				Daos.accounts.update(a);
			});
		}
	}

	@Test
	void organizerExports_andCoordinatorPermissions() {
		ApiClient noa = new ApiClient().demo("Noa Shapira");
		Answer meetings = noa.post("ExportMeetings");
		assertThat(meetings.status()).isEqualTo(200);
		assertThat(meetings.raw().headers().firstValue("Content-Type").orElse("")).startsWith("text/csv");
		assertThat(meetings.raw().body()).startsWith("﻿Date,Start,End,Status");
		assertThat(noa.post("ExportParticipants").status()).isEqualTo(200);
		assertThat(noa.post("ExportSummary").status()).isEqualTo(200);
		ApiClient tamar = new ApiClient().demo("Tamar Klein"); // meeting coordinator
		assertThat(tamar.post("GetEventMeetings").status()).isEqualTo(200);
		assertThat(tamar.post("GetRegistrations").status()).isEqualTo(403);
		assertThat(tamar.post("GetEventSettings").status()).isEqualTo(403);
		assertThat(new ApiClient().demo("Tom Becker").post("ExportMeetings").status()).isEqualTo(403);
	}

	@Test
	void freeAt_marksWhoIsBusy_withoutSayingWhy() {
		ApiClient tom = new ApiClient().demo("Tom Becker");
		Participant yael = demoPerson("Yael Cohen");
		Participant ravi = demoPerson("Ravi Sharma");
		String day = event().getStartDate().plusDays(2).toString();
		JsonNode free = tom.ok("GetAvailabilityAt", "date", day, "time", "17:30", "duration", 30, "ids", yael.getId() + "," + ravi.getId());
		assertThat(free.size()).isEqualTo(2);
		assertThat(free.path(0).path("free").isBoolean()).isTrue();
	}
}
