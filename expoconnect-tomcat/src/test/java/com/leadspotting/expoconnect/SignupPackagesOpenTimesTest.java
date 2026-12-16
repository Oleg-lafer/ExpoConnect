package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import com.leadspotting.expoconnect.ApiClient.Answer;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.EventSetupService;

/** Registration dates, choosing a package after sign-up, "open to meet" times, and the extra demo events. */
class SignupPackagesOpenTimesTest {

	/** People who joined the demo event in these tests: taken off it again at the end. */
	private static final List<String> JOINED = new ArrayList<>();

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	@AfterAll
	static void cleanUp() {
		if (JOINED.isEmpty()) {
			return;
		}
		Db.tx(() -> {
			Long eventId = Daos.events.first().orElseThrow().getId();
			for (String email : JOINED) {
				for (Participant p : Daos.participants.byEventAndEmailIgnoreCase(eventId, email)) {
					EventSetupService.removeParticipant(p);
				}
			}
		});
	}

	private static Event event() {
		return Db.tx(() -> Daos.events.first().orElseThrow());
	}

	private static Participant person(String name) {
		return Db.tx(() -> Daos.participants.byEvent(Daos.events.first().orElseThrow().getId()).stream().filter(p -> p.getFullName().equals(name))
				.findFirst().orElseThrow());
	}

	private static ApiClient demo(String name) {
		return new ApiClient().demo(name);
	}

	private static String unique(String local, String domain) {
		return local + "-" + System.nanoTime() + "@" + domain;
	}

	private static Map<String, Object> join(String email) {
		JOINED.add(email);
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("eventSlug", event().getSlug());
		m.put("fullName", "Pat Tester");
		m.put("email", email);
		m.put("password", "long-enough-pw");
		m.put("company", "Tester Co");
		m.put("linkedinUsername", "pat-tester");
		return m;
	}

	private static void window(ApiClient organizer, String opens, String closes) {
		organizer.ok("SaveEventSettings", "Data", Map.of("registrationOpens", opens, "registrationCloses", closes));
	}

	@Test
	void signUp_onlyBetweenTheOpeningDayAndTheDeadline_withoutTerms() {
		ApiClient noa = demo("Noa Shapira");
		Event e = event();
		LocalDate today = LocalDate.now(ZoneId.of(e.getTimezone()));
		String oldOpens = e.getRegistrationOpens() == null ? "" : e.getRegistrationOpens().toString();
		String oldCloses = e.getRegistrationCloses() == null ? "" : e.getRegistrationCloses().toString();
		try {
			window(noa, today.plusDays(1).toString(), "");
			Answer options = new ApiClient().get("Command=GetAuthOptions&event=" + e.getSlug());
			assertThat(options.result().path("registrationOpen").asBoolean()).isFalse();
			assertThat(options.result().path("event").path("registrationState").asString()).isEqualTo("NOT_YET");
			Answer early = new ApiClient().post("JoinEvent", "Data", join(unique("early", "window-co.test")));
			assertThat(early.status()).isEqualTo(409);
			assertThat(early.errorCode()).isEqualTo("registrationNotYet");

			window(noa, "", today.minusDays(1).toString());
			Answer late = new ApiClient().post("JoinEvent", "Data", join(unique("late", "window-co.test")));
			assertThat(late.status()).isEqualTo(409);
			assertThat(late.errorCode()).isEqualTo("registrationEnded");

			Answer bad = noa.post("SaveEventSettings", "Data",
					Map.of("registrationOpens", today.plusDays(3).toString(), "registrationCloses", today.toString()));
			assertThat(bad.status()).isEqualTo(400);
			assertThat(bad.errorCode()).isEqualTo("invalidRegistrationDates");

			window(noa, today.minusDays(1).toString(), today.toString()); // the deadline day itself still counts
			Answer onTime = new ApiClient().post("JoinEvent", "Data", join(unique("ontime", "window-co.test")));
			assertThat(onTime.ok()).as("joined: %s", onTime.body()).isTrue(); // no terms needed (201 is now 200)
		} finally {
			window(noa, oldOpens, oldCloses);
		}
	}

	@Test
	void packageChosenAfterSignUp_showsAsBoughtInPeople() {
		String email = unique("buyer", "pkg-co.test");
		ApiClient pat = new ApiClient();
		pat.token(pat.ok("JoinEvent", "Data", join(email)).path("token").asString());
		JsonNode list = pat.ok("GetPackages");
		List<String> names = new ArrayList<>();
		Long premium = null;
		for (JsonNode p : list) {
			names.add(p.path("name").asString());
			if ("Premium".equals(p.path("name").asString())) {
				premium = p.path("id").asLong();
			}
		}
		assertThat(names).contains("Basic", "Premium", "Sponsor");
		assertThat(pat.ok("ChoosePackage", "Data", Map.of("packageId", premium)).path("mine").asBoolean()).isTrue();
		assertThat(pat.ok("GetMe").path("package").path("name").asString()).isEqualTo("Premium");

		JsonNode people = demo("Noa Shapira").ok("GetPeople", "page", 0, "size", 5, "q", email);
		JsonNode row = people.path("items").get(0);
		assertThat(row.path("packageName").asString()).isEqualTo("Premium");
		assertThat(row.path("packageBoughtAt").asString("")).isNotEmpty();
		assertThat(row.path("packagePrice").asString()).isEqualTo("€ 490");
		// a package of another event can't be chosen
		assertThat(pat.post("ChoosePackage", "Data", Map.of("packageId", 999999)).status()).isEqualTo(400);
	}

	@Test
	void openToMeet_isFreeOutsideUsualHours_andHighlighted() {
		// Ronit meets only 09:00–13:00 on day two, but is "open to meet" 16:00–17:00 (demo data)
		Event e = event();
		LocalDate day2 = e.getStartDate().plusDays(1);
		ApiClient tom = demo("Tom Becker");
		Answer slots = tom.post("GetAvailability", "with", person("Ronit Adler").getId(), "date", day2.toString(), "duration", 30);
		assertThat(slots.ok()).isTrue();
		assertThat(slots.raw().body()).contains("{\"time\":\"16:00\",\"end\":\"16:30\",\"free\":true,\"reason\":null,\"open\":true,\"noTable\":false}");
		assertThat(slots.raw().body()).contains("{\"time\":\"14:30\",\"end\":\"15:00\",\"free\":false");

		JsonNode found = tom.ok("GetParticipants", "eventId", e.getId(), "page", 0, "size", 5, "q", "ronit");
		assertThat(found.path("items").get(0).path("openToMeet").path("start").asString()).isEqualTo("16:00");
		assertThat(found.path("items").get(0).path("openToMeet").path("kind").asString()).isEqualTo("OPEN");

		// anyone can mark their own time as open to meet; it can't go beyond the event's hours
		Long added = null;
		try {
			JsonNode open = tom.ok("AddBlock", "Data", Map.of("date", day2.toString(), "start", "17:00", "end", "18:00", "kind", "OPEN"));
			added = open.path("id").asLong();
			assertThat(open.path("kind").asString()).isEqualTo("OPEN");
			Answer outside = tom.post("AddBlock", "Data", Map.of("date", day2.toString(), "start", "18:00", "end", "19:30", "kind", "OPEN"));
			assertThat(outside.status()).isEqualTo(400);
			assertThat(outside.errorCode()).isEqualTo("outsideEventHours");
		} finally {
			if (added != null) {
				tom.ok("DeleteBlock", "id", added);
			}
		}
	}

	@Test
	void demo_hasAnEventThatEnded_andOneNextWeek() {
		JsonNode events = demo("Maya Levi").ok("GetMyEvents");
		Map<String, JsonNode> bySlug = new LinkedHashMap<>();
		for (JsonNode e : events) {
			bySlug.put(e.path("slug").asString(), e);
		}
		assertThat(bySlug).containsKey("global-b2b-expo-2026");
		assertThat(bySlug.get("medtech-health-summit-2026").path("status").asString()).isEqualTo("ENDED");
		assertThat(bySlug.get("agrifood-tech-summit-2026").path("status").asString()).isEqualTo("OPEN");
		assertThat(bySlug.get("medtech-health-summit-2026").path("meetings").asInt()).isEqualTo(16);
		JsonNode options = new ApiClient().get("Command=GetAuthOptions&event=agrifood-tech-summit-2026").result();
		assertThat(options.path("registrationOpen").asBoolean()).isTrue();
		assertThat(options.path("event").path("registrationCloses").asString("")).isNotEmpty();
	}
}
