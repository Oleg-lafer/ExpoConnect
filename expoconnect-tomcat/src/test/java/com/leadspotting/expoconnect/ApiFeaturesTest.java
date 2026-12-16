package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import com.leadspotting.expoconnect.ApiClient.Answer;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;

/**
 * Consent, two-step sign-in, the command list (was: API docs), the calendar feed, paging, notification choices, rejected
 * registrations and the audit log, through ExpoConnect.jsp.
 */
class ApiFeaturesTest {

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	private static Event event() {
		return Db.tx(() -> Daos.events.first().orElseThrow());
	}

	private static Participant demoPerson(String name) {
		return Db.tx(() -> Daos.participants.byEvent(Daos.events.first().orElseThrow().getId()).stream().filter(p -> p.getFullName().equals(name))
				.findFirst().orElseThrow());
	}

	/** The query string of a GetCalendarFeed address (the test calls the test server with it). */
	private static String query(String url) {
		assertThat(url).contains("Command=GetCalendarFeed");
		return url.substring(url.indexOf('?') + 1);
	}

	private static String unique(String name) {
		return name + "." + System.nanoTime() + "@example-co.test";
	}

	@Test
	void signUp_doesNotAskForTerms() {
		JsonNode signedUp = new ApiClient().ok("SignUp", "email", unique("noterms"), "password", "long-enough-pw", "fullName", "No Terms");
		assertThat(signedUp.path("token").asString()).isNotBlank();
	}

	@Test
	void twoFactor_signInAsksForTheCode() {
		String email = unique("twostep");
		ApiClient s = new ApiClient();
		s.token(s.ok("SignUp", "email", email, "password", "long-enough-pw", "fullName", "Two Step").path("token").asString());
		String secret = s.ok("SetUpTwoFactor").path("secret").asString();
		JsonNode enabled = s.ok("EnableTwoFactor", "code", totp(secret));
		assertThat(enabled.path("recoveryCodes").size()).isEqualTo(10);
		String recovery = enabled.path("recoveryCodes").get(0).asString();
		s.ok("SignOut");

		// the password alone is not enough any more
		ApiClient again = new ApiClient();
		JsonNode login = again.ok("SignIn", "email", email, "password", "long-enough-pw");
		assertThat(login.path("twoFactor").asBoolean()).isTrue();
		again.token(login.path("token").asString());
		assertThat(again.post("GetMe").status()).isEqualTo(401);
		assertThat(again.post("VerifyTwoFactor", "code", "123456").status()).isEqualTo(401);
		JsonNode verified = again.ok("VerifyTwoFactor", "code", recovery);
		assertThat(verified.has("next")).isTrue();
		again.token(verified.path("token").asString());
		assertThat(again.ok("GetMe").path("account").path("email").asString()).isEqualTo(email);
		JsonNode settings = again.ok("GetSettings");
		assertThat(settings.path("account").path("twoFactor").asBoolean()).isTrue();
		assertThat(settings.path("account").path("recoveryCodesLeft").asInt()).isEqualTo(9);
		assertThat(settings.path("signIns").get(0).path("action").asString()).isEqualTo("auth.signIn");
	}

	/**
	 * Was apiDocs_describeTheEndpoints (GET /api/v1/docs/openapi.json). There are no OpenAPI docs and no session cookie
	 * any more: ListCommands describes the API (each command, who may call it, its options), and the sign-in is the
	 * token DemoSignIn answers, sent back as the Token field.
	 */
	@Test
	void apiDocs_describeTheEndpoints() {
		ApiClient tom = new ApiClient().demo("Tom Becker");
		JsonNode list = tom.ok("ListCommands");
		Map<String, JsonNode> byName = new java.util.HashMap<>();
		for (JsonNode c : list) {
			assertThat(c.has("command") && c.has("role") && c.path("options").isArray()).as(c.toString()).isTrue();
			byName.put(c.path("command").asString(), c);
		}
		assertThat(byName.size()).isGreaterThan(100);
		assertThat(byName.get("SendChatMessage").path("role").asString()).isEqualTo("PARTICIPANT");
		assertThat(byName.get("RequestMeeting").path("role").asString()).isEqualTo("PARTICIPANT");
		assertThat(byName.get("GetAuditLog").path("role").asString()).isEqualTo("ORGANIZER");
		assertThat(byName.get("GetCalendarFeed").path("options")).extracting(JsonNode::asString).contains("GET");
		assertThat(byName.get("GetMe").path("options")).extracting(JsonNode::asString).contains("ALLOW_REJECTED");
		// the sign-in the list speaks of is the token: it works with it, and not without it
		assertThat(tom.token()).isNotBlank();
		assertThat(tom.ok("GetMe").path("participant").path("fullName").asString()).isEqualTo("Tom Becker");
		assertThat(new ApiClient().post("GetMe").status()).isEqualTo(401);
	}

	@Test
	void calendarFeed_isAPrivateLink_thatCanBeReplaced() {
		Participant tomBefore = demoPerson("Tom Becker");
		try {
			ApiClient tom = new ApiClient().demo("Tom Becker");
			JsonNode feed = tom.ok("GetSettings").path("calendarFeed");
			assertThat(feed.path("webcal").asString()).startsWith("webcal://");
			String path = query(feed.path("url").asString());
			Answer ics = new ApiClient().get(path);
			assertThat(ics.status()).isEqualTo(200);
			assertThat(ics.raw().headers().firstValue("Content-Type").orElse("")).startsWith("text/calendar");
			assertThat(ics.raw().body()).contains("BEGIN:VCALENDAR");

			tom.ok("RotateCalendarFeed");
			assertThat(new ApiClient().get(path).status()).isEqualTo(404);
		} finally {
			Db.tx(() -> {
				Participant p = Daos.participants.find(tomBefore.getId());
				p.setCalendarToken(tomBefore.getCalendarToken());
				Daos.participants.update(p);
			});
		}
	}

	@Test
	void longLists_comeOnePageAtATime() {
		ApiClient noa = new ApiClient().demo("Noa Shapira");
		JsonNode page = noa.ok("GetPeople", "page", 0, "size", 5);
		assertThat(page.path("items").size()).isEqualTo(5);
		assertThat(page.path("total").asLong()).isGreaterThan(5);
		assertThat(page.path("hasMore").asBoolean()).isTrue();
		JsonNode buyers = noa.ok("GetPeople", "page", 0, "size", 5, "type", "BUYER");
		assertThat(buyers.path("items").size()).isPositive();
		assertThat(buyers.path("items")).allSatisfy(i -> assertThat(i.path("person").path("type").asString()).isEqualTo("BUYER"));
		// without "page" the old answer (a plain list) is unchanged
		JsonNode all = noa.ok("GetPeople");
		assertThat(all.isArray()).isTrue();
		assertThat(all.size()).isGreaterThan(5);

		ApiClient tom = new ApiClient().demo("Tom Becker");
		JsonNode found = tom.ok("GetParticipants", "eventId", event().getId(), "page", 0, "size", 3);
		assertThat(found.path("items").size()).isEqualTo(3);
		assertThat(found.path("items").get(0).has("score")).isTrue();
	}

	@Test
	void notificationChoices_areSaved_unknownOnesIgnored() {
		Participant before = demoPerson("Tom Becker");
		try {
			ApiClient tom = new ApiClient().demo("Tom Becker");
			JsonNode n = tom.ok("GetSettings").path("notifications");
			assertThat(n.path("mutedEmail").get(0).asString()).isEqualTo("messages");
			assertThat(n.path("pushKey").asString()).isNotBlank();
			JsonNode saved = tom.ok("SaveNotificationSettings", "Data", Map.of("mutedEmail", java.util.List.of("requests", "bogus"), "mutedPush",
					java.util.List.of("summary")));
			assertThat(saved.path("mutedEmail").size()).isEqualTo(1);
			assertThat(saved.path("mutedEmail").get(0).asString()).isEqualTo("requests");
			assertThat(saved.path("mutedPush").get(0).asString()).isEqualTo("summary");
		} finally {
			Db.tx(() -> {
				Participant p = Daos.participants.find(before.getId());
				p.setMutedEmail(before.getMutedEmail());
				p.setMutedPush(before.getMutedPush());
				Daos.participants.update(p);
			});
		}
	}

	@Test
	void rejectedRegistration_seesNothingOfTheEvent_onlyTheirAccount() {
		Long eventId = event().getId();
		Participant p = Db.tx(() -> Daos.participants.byEvent(eventId).stream()
				.sorted(java.util.Comparator.comparing(Participant::getFullName))
				.filter(x -> x.isDemo() && x.isApproved() && x.getFeaturedOrder() == null && x.getType().canMeet()).findFirst().orElseThrow());
		Participant other = demoPerson("Tom Becker");
		ApiClient s = new ApiClient().demo(p.getFullName());
		String feed = query(s.ok("GetSettings").path("calendarFeed").path("url").asString());
		assertThat(new ApiClient().get(feed).status()).isEqualTo(200);
		assertThat(s.post("GetParticipants", "eventId", eventId).status()).isEqualTo(200);

		// the organizer rejects them while they are signed in: it applies to the very next call
		setApproval(p.getId(), ApprovalStatus.REJECTED);
		try {
			Object[][] calls = { { "GetParticipants", "eventId", eventId }, { "GetMatches", "eventId", eventId },
					{ "GetSalesBrief", "participantId", other.getId() }, { "GetMeetings", "tab", "upcoming" }, { "GetCalendar" }, { "GetDashboard" },
					{ "GetConversations" }, { "GetNotifications" }, { "GetVenue" }, { "GetLeads" }, { "GetCompany" }, { "GetEvent", "id", eventId } };
			for (Object[] call : calls) {
				Object[] fields = java.util.Arrays.copyOfRange(call, 1, call.length);
				Answer a = s.post((String) call[0], fields);
				assertThat(a.status()).as(call[0] + " " + a.body()).isEqualTo(403);
				assertThat(a.errorCode()).as((String) call[0]).isEqualTo("registrationRejected");
			}
			assertThat(s.post("RequestMeeting", "Data", Map.of()).status()).isEqualTo(403);
			assertThat(new ApiClient().get(feed).status()).isEqualTo(404);

			// what stays: who am I (with the decision), account security and the privacy tools
			JsonNode me = s.ok("GetMe");
			assertThat(me.path("approval").asString()).isEqualTo("REJECTED");
			assertThat(me.has("chatUnread")).isFalse();
			JsonNode settings = s.ok("GetSettings");
			assertThat(settings.has("account")).isTrue();
			assertThat(settings.has("notifications")).isFalse();
			assertThat(settings.has("calendarFeed")).isFalse();
			assertThat(s.post("ExportMyData").status()).isEqualTo(200);
			assertThat(s.post("SignOut").status()).isEqualTo(200);
		} finally {
			setApproval(p.getId(), ApprovalStatus.APPROVED);
		}
	}

	/** Changes only the approval, on a freshly loaded profile (the calls above may have changed other fields). */
	private static void setApproval(Long id, ApprovalStatus status) {
		Db.tx(() -> {
			Participant fresh = Daos.participants.find(id);
			fresh.setApproval(status);
			Daos.participants.update(fresh);
		});
	}

	@Test
	void auditLog_showsTheOrganizersChanges_toOrganizersOnly() {
		Long eventId = event().getId();
		String chatModeBefore = event().getChatMode();
		ApiClient noa = new ApiClient().demo("Noa Shapira");
		try {
			JsonNode saved = noa.ok("SaveEventSettings", "Data", Map.of("chatMode", "EVERYONE"));
			assertThat(saved.path("chatMode").asString()).isEqualTo("EVERYONE");
			JsonNode first = noa.ok("GetAuditLog", "action", "event").path("items").get(0);
			assertThat(first.path("action").asString()).isEqualTo("event.settings");
			assertThat(first.path("actor").asString()).isEqualTo("Noa Shapira");
			assertThat(first.path("details").asString()).contains("chatMode=EVERYONE");
			Answer csv = noa.post("ExportAuditLog");
			assertThat(csv.status()).isEqualTo(200);
			assertThat(csv.raw().body()).contains("event.settings");
			assertThat(new ApiClient().demo("Tom Becker").post("GetAuditLog").status()).isEqualTo(403);
		} finally {
			Db.tx(() -> {
				Event e = Daos.events.find(eventId);
				e.setChatMode(chatModeBefore);
				Daos.events.update(e);
			});
		}
	}

	// ---------------------------------------------------------------- an authenticator app (RFC 6238)

	/** The code an authenticator app shows now for this (base32) secret. */
	static String totp(String base32Secret) {
		try {
			Mac mac = Mac.getInstance("HmacSHA1");
			mac.init(new SecretKeySpec(base32(base32Secret), "HmacSHA1"));
			byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(App.now().getEpochSecond() / 30).array());
			int o = h[h.length - 1] & 0xf;
			int bin = ((h[o] & 0x7f) << 24) | ((h[o + 1] & 0xff) << 16) | ((h[o + 2] & 0xff) << 8) | (h[o + 3] & 0xff);
			return String.format("%06d", bin % 1_000_000);
		} catch (java.security.GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private static byte[] base32(String s) {
		String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		int buffer = 0;
		int bits = 0;
		for (char ch : s.toUpperCase().toCharArray()) {
			int v = alphabet.indexOf(ch);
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
}
