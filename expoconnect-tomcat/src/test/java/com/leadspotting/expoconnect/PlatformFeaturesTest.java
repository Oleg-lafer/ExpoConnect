package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.TestFixture.World;
import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.auth.TwoFactorService;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.AuditEntry;
import com.leadspotting.expoconnect.model.ChatMessage;
import com.leadspotting.expoconnect.model.LocationPreference;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.model.ParticipationPackage;
import com.leadspotting.expoconnect.model.Webhook;
import com.leadspotting.expoconnect.model.WebhookDelivery;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.ChatService;
import com.leadspotting.expoconnect.service.EventSetupService;
import com.leadspotting.expoconnect.service.IcsService;
import com.leadspotting.expoconnect.service.PrivacyService;
import com.leadspotting.expoconnect.service.SchedulingService;
import com.leadspotting.expoconnect.service.SchedulingService.RequestCommand;
import com.leadspotting.expoconnect.service.TextMatcher;
import com.leadspotting.expoconnect.service.WebhookService;
import com.leadspotting.expoconnect.web.Config;
import com.leadspotting.expoconnect.web.RateLimiter;

/**
 * Chat rules, participation packages, smart text matching, the calendar feed, webhooks, notification choices,
 * two-step sign-in, privacy export / delete, rate limits and the audit trail. Services are called the way a command
 * calls them: each step in its own transaction, on freshly read people.
 */
class PlatformFeaturesTest {

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	private static Participant fresh(Participant p) {
		return Daos.participants.find(p.getId());
	}

	private static Meeting request(World w, Participant from, Participant to, String time) {
		return Db.tx(() -> SchedulingService.request(fresh(from),
				new RequestCommand(to.getId(), w.day().toString(), time, 30, "Intro", null, LocationPreference.TABLE), null));
	}

	private static String code(ApiException e) {
		return e.getCode();
	}

	private static String unique(String name) {
		return name + "." + System.nanoTime() + "@example-co.test";
	}

	// ---------------------------------------------------------------- chat

	@Test
	void chat_onlyBetweenPeopleWithAMeeting_andBlockingAndReportingWork() {
		World w = TestFixture.create(0, 12, 3);
		Participant buyer = w.buyer();
		Participant olive = w.foodExhibitor();
		Participant organizer = TestFixture.staff(w, ParticipantType.ORGANIZER, "Orli Organizer");

		// default mode: only people with a meeting or request between them
		ChatService.Permission none = Db.tx(() -> ChatService.permission(fresh(buyer), fresh(olive)));
		assertThat(none.allowed()).isFalse();
		assertThat(none.code()).isEqualTo("chatNotConnected");
		assertThatThrownBy(() -> Db.tx(() -> ChatService.send(fresh(buyer), olive.getId(), "Hi")))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(code(e)).isEqualTo("chatNotConnected"));
		// the event team can always write
		assertThat(Db.tx(() -> ChatService.permission(fresh(organizer), fresh(buyer))).allowed()).isTrue();

		request(w, buyer, olive, "10:00");
		ChatMessage hello = Db.tx(() -> ChatService.send(fresh(buyer), olive.getId(), "Hello! Looking forward to our meeting."));
		assertThat(Db.tx(() -> ChatService.unread(fresh(olive)))).isEqualTo(1);
		assertThat(Db.tx(() -> ChatService.thread(fresh(olive), fresh(buyer)))).extracting(ChatMessage::getBody)
				.containsExactly("Hello! Looking forward to our meeting.");
		assertThat(Db.tx(() -> ChatService.unread(fresh(olive)))).isZero(); // reading the thread marks it read

		// reported → the event team sees it and can hide it
		Db.tx(() -> ChatService.report(fresh(olive), hello.getId(), "spam"));
		assertThat(Db.tx(() -> ChatService.reports(fresh(organizer)))).extracting(ChatMessage::getId).contains(hello.getId());
		Db.tx(() -> ChatService.review(fresh(organizer), hello.getId(), "hide"));
		assertThat(Db.tx(() -> ChatService.thread(fresh(olive), fresh(buyer))).get(0).isHidden()).isTrue();
		// only the people in the conversation may report
		assertThatThrownBy(() -> Db.tx(() -> ChatService.report(fresh(w.autoExhibitor()), hello.getId(), "x"))).isInstanceOf(ApiException.class);

		// blocked → the other side can't write any more
		Db.tx(() -> ChatService.block(fresh(olive), buyer.getId(), true));
		assertThatThrownBy(() -> Db.tx(() -> ChatService.send(fresh(buyer), olive.getId(), "Are you there?")))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(code(e)).isEqualTo("chatBlockedYou"));
		Db.tx(() -> ChatService.block(fresh(olive), buyer.getId(), false));
		assertThat(Db.tx(() -> ChatService.send(fresh(buyer), olive.getId(), "Thanks")).getBody()).isEqualTo("Thanks");
	}

	@Test
	void chat_canBeOpenToEveryone_orSwitchedOff() {
		World w = TestFixture.create(0, 12, 3);
		Long eventId = w.event().getId();
		assertThat(ChatService.mode(w.event())).isEqualTo(ChatService.CONNECTED);
		Db.tx(() -> EventSetupService.updateSettings(Daos.events.find(eventId), settings("everyone")));
		assertThat(Db.tx(() -> ChatService.permission(fresh(w.buyer()), fresh(w.autoExhibitor()))).allowed()).isTrue();
		Db.tx(() -> EventSetupService.updateSettings(Daos.events.find(eventId), settings("OFF")));
		assertThat(Db.tx(() -> ChatService.permission(fresh(w.buyer()), fresh(w.autoExhibitor()))).code()).isEqualTo("chatOff");
		assertThatThrownBy(() -> Db.tx(() -> EventSetupService.updateSettings(Daos.events.find(eventId), settings("SOMETIMES"))))
				.isInstanceOf(ApiException.class);
	}

	private static EventSetupService.Settings settings(String chatMode) {
		return new EventSetupService.Settings(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
				null, null, null, null, null, null, chatMode, null, null);
	}

	// ---------------------------------------------------------------- participation packages

	@Test
	void package_limitsHowManyRequestsSomeoneCanSend() {
		World w = TestFixture.create(0, 12, 3);
		Db.tx(() -> {
			ParticipationPackage basic = EventSetupService.savePackage(Daos.events.find(w.event().getId()), null,
					new EventSetupService.PackageInput("Basic", "בסיסי", 1, null, false, "€ 0", "#888888"));
			Participant buyer = fresh(w.buyer());
			buyer.setParticipationPackage(basic);
			Daos.participants.update(buyer);
		});

		request(w, w.buyer(), w.foodExhibitor(), "10:00");
		assertThatThrownBy(() -> request(w, w.buyer(), w.autoExhibitor(), "11:00"))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(code(e)).isEqualTo("requestQuota"));
	}

	// ---------------------------------------------------------------- smart matching

	@Test
	void textMatching_findsRelatedWords_notJustTheSameOnes() {
		var related = TextMatcher.similarity("We need cold-chain freight partners", "Refrigerated shipping and warehousing across Europe", Map.of());
		var unrelated = TextMatcher.similarity("We need cold-chain freight partners", "Cyber security software for banks", Map.of());
		assertThat(related.score()).isGreaterThan(0.3).isGreaterThan(unrelated.score());
		assertThat(unrelated.score()).isLessThan(0.15);
		// Hebrew and English meet through the same concept
		var hebrew = TextMatcher.similarity("מחפשים יבואן לישראל", "Importer and distributor for Israel", Map.of());
		assertThat(hebrew.score()).isGreaterThan(0.2);
	}

	// ---------------------------------------------------------------- calendar feed

	@Test
	void calendarFeed_hasConfirmedMeetings_inValidIcs() {
		World w = TestFixture.create(0, 12, 3);
		Meeting m = request(w, w.buyer(), w.foodExhibitor(), "10:00");
		Db.tx(() -> SchedulingService.accept(fresh(w.foodExhibitor()), m.getId()));
		Meeting pending = request(w, w.buyer(), w.autoExhibitor(), "12:00");

		String feed = Db.tx(() -> IcsService.feed(fresh(w.buyer()), Daos.meetings.forParticipant(w.buyer().getId()), App.now()));
		assertThat(feed).startsWith("BEGIN:VCALENDAR").contains("END:VCALENDAR").contains("UID:").contains("SEQUENCE:");
		assertThat(feed.split("BEGIN:VEVENT", -1)).hasSize(2); // only the confirmed one
		assertThat(feed).doesNotContain("expo-" + pending.getId() + "@");
		for (String line : feed.split("\r\n")) {
			assertThat(line.getBytes(StandardCharsets.UTF_8).length).as(line).isLessThanOrEqualTo(75);
		}
	}

	// ---------------------------------------------------------------- webhooks

	@Test
	void webhooks_queueASignedDelivery_forTheEventsTheyWant() throws Exception {
		World w = TestFixture.create(0, 12, 3);
		Participant organizer = TestFixture.staff(w, ParticipantType.ORGANIZER, "Hook Organizer");
		Webhook hook = Db.tx(() -> WebhookService.create(fresh(organizer), "http://localhost:9/hook", List.of("meeting.requested")));
		assertThat(hook.getSecret()).startsWith("whsec_");

		request(w, w.buyer(), w.foodExhibitor(), "10:00");
		List<WebhookDelivery> sent = Db.tx(() -> WebhookService.deliveries(fresh(organizer), hook.getId()));
		assertThat(sent).hasSize(1);
		assertThat(sent.get(0).getType()).isEqualTo("meeting.requested");
		assertThat(sent.get(0).getPayload()).contains("\"type\":\"meeting.requested\"").contains("Bea Buyer");
		// contact details are not in a pending request's payload
		assertThat(sent.get(0).getPayload()).doesNotContain("@test.example");

		// the signature is plain HMAC-SHA256, so any receiver can check it
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec("whsec_x".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
		String expected = HexFormat.of().formatHex(mac.doFinal("123.{}".getBytes(StandardCharsets.UTF_8)));
		assertThat(WebhookService.sign("whsec_x", "123.{}")).endsWith(expected);

		// only organizers / company admins may add them; only http(s) addresses
		assertThatThrownBy(() -> Db.tx(() -> WebhookService.create(fresh(w.buyer()), "https://example.com/x", List.of())))
				.isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> Db.tx(() -> WebhookService.create(fresh(organizer), "ftp://example.com/x", List.of())))
				.isInstanceOf(ApiException.class);
	}

	// ---------------------------------------------------------------- notification choices

	@Test
	void mutedCategory_isNotEmailed_butStillShownInTheApp() {
		World w = TestFixture.create(0, 12, 3);
		Participant robot = Db.tx(() -> {
			Participant r = fresh(w.autoExhibitor());
			r.setMutedEmail("requests");
			return Daos.participants.update(r);
		});
		int robotBefore = Db.tx(() -> Daos.emails.byToAddress(robot.getEmail(), 50).size());
		int oliveBefore = Db.tx(() -> Daos.emails.byToAddress(w.foodExhibitor().getEmail(), 50).size());
		long robotNotesBefore = Db.tx(() -> Daos.notifications.byRecipient(robot.getId(), 50).size());

		request(w, w.buyer(), robot, "10:00");
		request(w, w.buyer(), w.foodExhibitor(), "11:00");

		assertThat(Db.tx(() -> Daos.emails.byToAddress(robot.getEmail(), 50))).hasSize(robotBefore);
		assertThat(Db.tx(() -> Daos.emails.byToAddress(w.foodExhibitor().getEmail(), 50))).hasSize(oliveBefore + 1);
		// still shown in the app
		assertThat(Db.tx(() -> Daos.notifications.byRecipient(robot.getId(), 50))).hasSize((int) robotNotesBefore + 1);
	}

	// ---------------------------------------------------------------- two-step sign-in

	@Test
	void twoFactor_needsTheAppCode_andRecoveryCodesWorkOnce() {
		SignedInUser user = Db.tx(() -> AccountService.signUp(unique("totp"), "long-enough-pw", "Toto Tester", "en"));
		TwoFactorService.Setup s = Db.tx(() -> TwoFactorService.setup(user));
		assertThat(s.uri()).startsWith("otpauth://totp/").contains("secret=" + s.secret());
		assertThat(s.qrSvg()).startsWith("<svg");

		assertThatThrownBy(() -> Db.tx(() -> TwoFactorService.enable(user, "000000"))).isInstanceOf(ApiException.class);
		String now = ApiFeaturesTest.totp(s.secret());
		List<String> recovery = Db.tx(() -> TwoFactorService.enable(user, now));
		assertThat(recovery).hasSize(10);
		assertThat(Db.tx(() -> TwoFactorService.isEnabled(user.accountId()))).isTrue();

		// the same code can't be used twice (replay)
		assertThatThrownBy(() -> Db.tx(() -> TwoFactorService.verifySignIn(user.accountId(), now))).isInstanceOf(ApiException.class);
		Db.tx(() -> TwoFactorService.verifySignIn(user.accountId(), recovery.get(0)));
		assertThatThrownBy(() -> Db.tx(() -> TwoFactorService.verifySignIn(user.accountId(), recovery.get(0)))).isInstanceOf(ApiException.class);
		assertThat(Db.tx(() -> TwoFactorService.recoveryCodesLeft(Daos.accounts.find(user.accountId())))).isEqualTo(9);

		Db.tx(() -> TwoFactorService.disable(user, recovery.get(1)));
		assertThat(Db.tx(() -> TwoFactorService.isEnabled(user.accountId()))).isFalse();
	}

	// ---------------------------------------------------------------- privacy

	@Test
	void privacy_exportHasMyData_andDeleteRemovesTheAccount() {
		String email = unique("forget-me");
		SignedInUser user = Db.tx(() -> AccountService.signUp(email, "long-enough-pw", "Forget Me", "en"));
		Map<String, Object> data = Db.tx(() -> PrivacyService.export(user));
		assertThat(data).containsKey("account");
		assertThat(data.toString()).contains(email);

		assertThatThrownBy(() -> Db.tx(() -> PrivacyService.deleteAccount(user, "yes"))).isInstanceOfSatisfying(ApiException.class,
				e -> assertThat(code(e)).isEqualTo("confirmDelete"));
		Db.tx(() -> PrivacyService.deleteAccount(user, "DELETE"));
		assertThat(Db.tx(() -> Daos.accounts.get(user.accountId()))).isEmpty();

		SignedInUser demo = new SignedInUser(null, 1L, null, "demo", false);
		assertThatThrownBy(() -> Db.tx(() -> PrivacyService.deleteAccount(demo, "DELETE"))).isInstanceOf(ApiException.class);
	}

	// ---------------------------------------------------------------- rate limits

	/**
	 * Was a direct test of the Spring RateLimitFilter. The limit is now checked by the API itself (RateLimiter, before a
	 * command runs), so this switches it on with a small sign-in limit and calls ExpoConnect.jsp through a "proxy"
	 * (X-Forwarded-For), the way a real server sees callers. Calls straight from this machine are never limited.
	 */
	@Test
	void rateLimit_answers429_afterTooManySignInAttempts() throws Exception {
		Config.set("expo.rate-limit.enabled", "true");
		Config.set("expo.rate-limit.auth-per-5-minutes", "3");
		RateLimiter.reset();
		try {
			int last = 0;
			HttpResponse<String> limited = null;
			for (int i = 0; i < 4; i++) {
				limited = forgotPassword("203.0.113.9");
				last = limited.statusCode();
				if (i < 3) {
					assertThat(last).isEqualTo(200);
				}
			}
			assertThat(last).isEqualTo(429);
			assertThat(limited.body()).contains("rateLimited");
			assertThat(limited.headers().firstValue("Retry-After")).isPresent();
			// another address is not affected; pages outside the API aren't counted
			assertThat(forgotPassword("203.0.113.10").statusCode()).isEqualTo(200);
			HttpResponse<String> page = HTTP.send(HttpRequest.newBuilder(URI.create(TestServer.baseUrl() + "index.html"))
					.header("X-Forwarded-For", "203.0.113.9").GET().build(), HttpResponse.BodyHandlers.ofString());
			assertThat(page.statusCode()).isEqualTo(200);
		} finally {
			Config.set("expo.rate-limit.enabled", "false");
			Config.set("expo.rate-limit.auth-per-5-minutes", null);
			RateLimiter.reset();
		}
	}

	private static final HttpClient HTTP = HttpClient.newHttpClient();

	private static HttpResponse<String> forgotPassword(String clientIp) throws Exception {
		String form = "Command=ForgotPassword&Lang=en&email=" + java.net.URLEncoder.encode(unique("nobody"), StandardCharsets.UTF_8);
		return HTTP.send(HttpRequest.newBuilder(URI.create(TestServer.apiUrl())).header("Content-Type", "application/x-www-form-urlencoded")
				.header("X-Forwarded-For", clientIp).POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
	}

	// ---------------------------------------------------------------- audit trail

	@Test
	void audit_recordsWhoDidWhat_andCanBeSearched() {
		World w = TestFixture.create(0, 12, 3);
		Participant organizer = TestFixture.staff(w, ParticipantType.ORGANIZER, "Audit Organizer");
		Long eventId = w.event().getId();
		Db.tx(() -> {
			AuditService.log(fresh(organizer), "person.edit", "participant", w.buyer().getId(), w.buyer().getFullName(), "title=Buyer");
			AuditService.log(fresh(organizer), "export.meetings", "event", eventId, w.event().getName(), null);
		});

		List<AuditEntry> people = Db.tx(() -> Daos.audit.search(eventId, "person", "", 0, 10));
		assertThat(people).hasSize(1);
		assertThat(people.get(0).getActorName()).isEqualTo("Audit Organizer");
		assertThat(Db.tx(() -> Daos.audit.search(eventId, "", "bea", 0, 10))).hasSize(1);
		assertThat(Db.tx(() -> Daos.audit.count(eventId, "", ""))).isEqualTo(2);
	}
}
