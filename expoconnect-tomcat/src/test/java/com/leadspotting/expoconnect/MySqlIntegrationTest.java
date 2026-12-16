package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import com.leadspotting.expoconnect.ApiClient.Answer;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;

/**
 * The whole app on a real MySQL 8.0 server: Flyway builds the schema, the
 * demo data is written, and the main pages and actions (search, matching, a meeting request and its acceptance, logos,
 * reports, audit log, chat, leads, arrivals) answer normally through ExpoConnect.jsp.
 */
class MySqlIntegrationTest {

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	private static Event event() {
		return Db.tx(() -> Daos.events.first().orElseThrow());
	}

	private static Participant person(String name) {
		return Db.tx(() -> Daos.participants.byEvent(Daos.events.first().orElseThrow().getId()).stream().filter(p -> p.getFullName().equals(name))
				.findFirst().orElseThrow());
	}

	/** A command that answers with a file: 200 and a file name. */
	private static void file(ApiClient who, String command, Object... fields) {
		Answer a = who.post(command, fields);
		assertThat(a.status()).as(command).isEqualTo(200);
		assertThat(a.raw().headers().firstValue("Content-Disposition")).as(command).isPresent();
	}

	@Test
	void theAppRunsOnMySql() throws Exception {
		assertThat(Db.tx(() -> Db.first("select version()", r -> r.str(1)).orElseThrow())).startsWith("8.0.");
		assertThat(Db.tx(() -> Db.first("select max(version) from expo_ACTIVITY_schema_history where success", r -> r.str(1)).orElse(null))).isNotBlank();
		assertThat(Db.tx(() -> Db.number("select count(*) from expo_DIRECTORY_participant"))).isGreaterThan(30);

		Event event = event();
		Participant tom = person("Tom Becker");
		ApiClient t = new ApiClient().demo("Tom Becker");
		ApiClient n = new ApiClient().demo("Noa Shapira");
		LocalDate day = event.getStartDate();
		long id = event.getId();

		t.ok("GetMe");
		t.ok("GetDashboard");
		t.ok("GetParticipants", "eventId", id, "q", "pack");
		t.ok("GetParticipants", "eventId", id, "page", 0, "size", 10);
		t.ok("GetMatches", "eventId", id, "limit", 10);
		t.ok("GetSuggestions", "eventId", id, "q", "a");
		t.ok("GetFacets", "eventId", id);
		t.ok("GetCalendar", "from", day.toString(), "to", day.plusDays(2).toString());
		t.ok("GetMeetings", "tab", "upcoming");
		t.ok("GetMeetings", "tab", "pending");
		t.ok("GetLeads", "scope", "company");
		t.ok("GetCompany");
		t.ok("GetCompanyStats");
		t.ok("GetMyStats");
		t.ok("GetConversations");
		t.ok("GetNotifications");
		t.ok("GetSettings");
		file(t, "ExportMyData");
		t.ok("GetSavedSearches");
		t.ok("GetVenue");

		n.ok("GetAdminDashboard", "day", day.toString());
		n.ok("GetInsights");
		n.ok("GetEventMeetings");
		n.ok("GetEventMeetings", "page", 0, "size", 20);
		n.ok("GetPeople", "page", 0, "size", 20, "q", "a");
		n.ok("GetAuditLog", "q", "a");
		n.ok("GetRegistrations", "status", "PENDING");
		n.ok("GetEventPackages");
		n.ok("GetChatReports");
		file(n, "ExportMeetings");
		file(n, "ExportParticipants");
		n.ok("GetArrivals", "q", "a", "state", "ARRIVED");
		n.ok("GetArrivals", "type", "BUYER", "state", "NOT_ARRIVED");

		// arrivals: mark (row lock) and undo on MySQL
		JsonNode marked = n.ok("MarkArrived", "id", tom.getId());
		assertThat(marked.path("stats").path("arrived").asInt()).isGreaterThanOrEqualTo(1);
		JsonNode undone = n.ok("UndoArrival", "id", tom.getId());
		assertThat(undone.path("item").path("arrivedAt").isNull()).isTrue();

		// a meeting request at a time both are free, accepted by the other side (the locked, conflict-checked path)
		Participant ravi = person("Ravi Sharma");
		String freeDate = null;
		String freeTime = null;
		for (int d = 1; d < 3 && freeDate == null; d++) { // from tomorrow: today's early slots may have passed
			JsonNode days = t.ok("GetAvailability", "with", ravi.getId(), "date", day.plusDays(d).toString(), "duration", 30).path("days");
			for (JsonNode slot : days.get(0).path("slots")) {
				if (slot.path("free").asBoolean(true) && !slot.path("time").isMissingNode() && freeDate == null) {
					freeDate = day.plusDays(d).toString();
					freeTime = slot.path("time").asString();
				}
			}
		}
		assertThat(freeDate).as("a free slot").isNotNull();
		JsonNode created = t.ok("RequestMeeting", "Data", Map.of("recipientId", ravi.getId(), "date", freeDate, "time", freeTime, "durationMinutes", 30,
				"locationPreference", "TABLE", "subject", "MySQL check"));
		JsonNode accepted = new ApiClient().demo("Ravi Sharma").ok("AcceptMeetingRequest", "id", created.path("id").asLong(), "Data", Map.of());
		assertThat(accepted.path("status").asString()).isEqualTo("CONFIRMED");

		// binary data (bytea): a company logo goes in and comes back unchanged
		byte[] png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
		t.ok("UploadCompanyLogo", "Data", Map.of("dataUrl", "data:image/png;base64," + Base64.getEncoder().encodeToString(png)));
		HttpResponse<byte[]> back = HttpClient.newHttpClient().send(
				HttpRequest.newBuilder(URI.create(TestServer.apiUrl() + "?Command=GetLogo&Id=" + tom.getOrganization().getId())).GET().build(),
				HttpResponse.BodyHandlers.ofByteArray());
		assertThat(back.statusCode()).isEqualTo(200);
		assertThat(back.body()).isEqualTo(png);
		t.ok("RemoveCompanyLogo");
	}
}
