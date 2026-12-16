package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import com.leadspotting.expoconnect.ApiClient.Answer;
import com.leadspotting.expoconnect.TestFixture.World;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.LocationPreference;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.service.ChatService;
import com.leadspotting.expoconnect.service.EventSetupService;
import com.leadspotting.expoconnect.service.SchedulingService;
import com.leadspotting.expoconnect.service.SchedulingService.RequestCommand;
import com.leadspotting.expoconnect.service.WebhookService;

/**
 * Spec 17.1 / 23.2 before launch: nobody reaches data of another event or another company.
 * <ol>
 * <li>Every command of the command table (ListCommands, so new commands are covered automatically) is checked: signed
 * out it answers 401 (unless it is for ANYONE), a participant gets 403 on staff / organizer / super-admin commands, it
 * refuses GET unless it is marked GET, and every command that takes an id is called by the organizer and by a
 * participant of a second event with ids of the first one: none may answer with success. Read commands without ids
 * are called too, and must not show the first event's people.</li>
 * <li>Inside one event, a participant of one company can't read or change another company's private data.</li>
 * </ol>
 * Both events are TestFixture events (the demo event is left alone: the outsiders' calls include deletions).
 */
class AccessIsolationTest {

	/** Commands that take no id of another event's data: they work on the caller's own event, profile or account. */
	private static final Set<String> NO_IDS = Set.of(
			// account, settings, privacy
			"Register", "GetMe", "SetLinkedin", "GetSettings", "SaveNotificationSettings", "GetPushKey", "SubscribePush", "UnsubscribePush",
			"TestPush", "RotateCalendarFeed", "SetUpTwoFactor", "EnableTwoFactor", "DisableTwoFactor", "ChangePassword", "ExportMyData",
			"DeleteMyAccount", "SaveConsent", "GetGoogleStatus", "DisconnectGoogleCalendar",
			// home, meetings, calendar
			"GetDashboard", "GetNotifications", "MarkAllNotificationsRead", "GetOutbox", "GetMeetings", "GetCalendar", "GetAvailabilityRules",
			"SaveAvailabilityRules", "GetBlocks", "AddBlock",
			// discover, profile, company, chat, leads, packages
			"GetEvents", "GetSavedSearches", "SaveSearch", "SaveProfile", "SaveCompany", "UploadCompanyLogo", "RemoveCompanyLogo", "GetCompany",
			"InviteColleague", "GetMyStats", "GetCompanyStats", "ExportCompanyMeetings", "GetConversations", "GetChatUnread", "GetChatReports",
			"GetLeads", "ExportLeads", "GetPackages",
			// venue, organizer
			"GetVenue", "UploadEventLogo", "RemoveEventLogo", "UploadVenueMap", "RemoveVenueMap", "GetTableQrCodes", "GetRegistrations",
			"GetAdminDashboard", "GetInsights", "ExportInsights", "GetEventMeetings", "ExportMeetings", "ExportParticipants", "ExportSummary",
			"GetEventSettings", "SaveEventSettings", "GetSectors", "AddSector", "GetTables", "AddTable", "GetEventPackages", "AddPackage", "GetPeople",
			"AddPerson", "ImportParticipants", "GetArrivals", "GetEventCompanies",
			// webhooks, audit, super-admin
			"GetWebhooks", "CreateWebhook", "GetWebhookEcho", "GetAuditLog", "ExportAuditLog", "GetMyEvents", "CreateEvent", "GetSystemStatus",
			"CreateBackup", "VerifyBackup");

	/** Public on purpose: an event's page (name, dates, sectors), as GET /events/{id} was. */
	private static final Set<String> PUBLIC = Set.of("GetEvent");

	/** Ids as filters (were query parameters): checked by what they answer, not by the status. */
	private static final Set<String> QUERY_IDS = Set.of("GetAvailability", "GetAvailabilityAt", "GetPairAvailability", "GetCompanyMeetings");

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	private static Participant fresh(Participant p) {
		return Daos.participants.find(p.getId());
	}

	/** The first event with something of everything: a confirmed meeting, a note, chat, a search, a package, a webhook, a block. */
	private record Victim(World w, Participant organizer, Meeting meeting, Map<String, Object> ids) {
	}

	private static Victim victim() {
		World w = TestFixture.create(0, 12, 2);
		Participant organizer = TestFixture.staff(w, ParticipantType.ORGANIZER, "First Organizer");
		Meeting m = Db.tx(() -> SchedulingService.request(fresh(w.buyer()),
				new RequestCommand(w.foodExhibitor().getId(), w.day().toString(), "10:00", 30, "Intro", null, LocationPreference.TABLE), null));
		Db.tx(() -> SchedulingService.accept(fresh(w.foodExhibitor()), m.getId()));
		ApiClient buyer = TestFixture.client(w.buyer());
		buyer.ok("SaveMeetingNote", "id", m.getId(), "Data", Map.of("notes", "Good fit"));
		buyer.ok("SaveSearch", "Data", Map.of("name", "Oil", "query", "q=oil"));
		Db.tx(() -> ChatService.send(fresh(w.buyer()), w.foodExhibitor().getId(), "See you at ten"));
		Db.tx(() -> EventSetupService.savePackage(Daos.events.find(w.event().getId()), null,
				new EventSetupService.PackageInput("Gold", "זהב", 10, null, false, "€ 100", "#C9A227")));
		Db.tx(() -> WebhookService.create(fresh(organizer), "http://localhost:9/hook", List.of("*")));
		TestFixture.block(w.buyer(), w.day(), "15:00", 60);

		Map<String, Object> ids = Db.tx(() -> {
			Long e = w.event().getId();
			MeetingResource table = Daos.resources.byEvent(e).get(0);
			if (table.getCheckinCode() == null) {
				table.setCheckinCode(EventSetupService.newCheckinCode());
				Daos.resources.update(table);
			}
			Map<String, Object> out = new LinkedHashMap<>();
			out.put("meeting", m.getId());
			out.put("participant", w.buyer().getId());
			out.put("participant2", w.foodExhibitor().getId());
			out.put("organization", w.buyer().getOrganization().getId());
			out.put("event", e);
			var account = Daos.accounts.all().get(0);
			out.put("account", account.getId());
			out.put("accountEmail", account.getEmail());
			out.put("note", Daos.notes.byMeeting(m.getId()).get(0).getId());
			out.put("notification", Daos.notifications.byRecipient(w.foodExhibitor().getId(), 10).get(0).getId());
			out.put("message", Daos.chatMessages.involving(w.buyer().getId()).get(0).getId());
			out.put("search", Daos.savedSearches.byOwner(w.buyer().getId()).get(0).getId());
			out.put("package", Daos.packages.byEvent(e).get(0).getId());
			out.put("table", table.getId());
			out.put("code", table.getCheckinCode());
			out.put("category", w.food().getId());
			out.put("webhook", Daos.webhooks.byEvent(e).get(0).getId());
			out.put("block", Daos.blocks.byParticipant(w.buyer().getId()).get(0).getId());
			return out;
		});
		// the message gets reported, so the staff's review command has something to find
		TestFixture.client(w.foodExhibitor()).ok("ReportChatMessage", "id", ids.get("message"), "Data", Map.of("reason", "test"));
		return new Victim(w, organizer, m, ids);
	}

	/** Each command that takes ids, with the fields that name the first event's data. */
	private static Map<String, Object[]> idCalls(Victim v) {
		Map<String, Object> id = v.ids();
		String day = v.w().day().toString();
		Map<String, Object[]> c = new LinkedHashMap<>();
		Object meeting = id.get("meeting");
		Object person = id.get("participant");
		// meetings
		for (String cmd : List.of("AcceptMeetingRequest", "DeclineMeetingRequest", "CancelMeeting", "CheckInMeeting", "GetMeeting", "GetMeetingIcs",
				"GetMeetingNote", "GetFreeTables")) {
			c.put(cmd, new Object[] { "id", meeting });
		}
		c.put("SetMeetingOutcome", new Object[] { "id", meeting, "Data", Map.of("status", "NO_SHOW") });
		c.put("RescheduleMeeting", new Object[] { "id", meeting, "Data", Map.of("date", day, "time", "13:00") });
		c.put("SaveMeetingNote", new Object[] { "id", meeting, "Data", Map.of("notes", "x") });
		c.put("AddMeetingGuest", new Object[] { "id", meeting, "Data", Map.of("participantId", id.get("participant2")) });
		c.put("RemoveMeetingGuest", new Object[] { "id", meeting, "participantId", person });
		c.put("ReassignTable", new Object[] { "id", meeting, "Data", Map.of("resourceId", id.get("table"), "reason", "x") });
		c.put("CheckInAtTable", new Object[] { "code", id.get("code") });
		c.put("RequestMeeting", new Object[] { "Data", Map.of("recipientId", person, "date", day, "time", "16:00", "durationMinutes", 30) });
		c.put("BookMeeting", new Object[] { "Data", Map.of("requesterId", id.get("participant2"), "recipientId", person, "date", day, "time", "16:30",
				"durationMinutes", 30, "confirm", true) });
		// people
		for (String cmd : List.of("ApproveRegistration", "RejectRegistration", "RemoveColleague", "GetParticipant", "DeletePerson", "InvitePerson",
				"MarkArrived", "UndoArrival")) {
			c.put(cmd, new Object[] { "id", person });
		}
		c.put("SetCompanyAdmin", new Object[] { "id", person, "Data", Map.of("companyAdmin", true) });
		c.put("UpdatePerson", new Object[] { "id", person, "Data", Map.of("fullName", "Changed") });
		for (String cmd : List.of("GetConversation", "RemoveMark", "GetSalesBrief", "SwitchEvent")) {
			c.put(cmd, new Object[] { "participantId", person });
		}
		c.put("SendChatMessage", new Object[] { "participantId", person, "Data", Map.of("body", "Hi") });
		c.put("BlockChat", new Object[] { "participantId", person, "Data", Map.of("blocked", true) });
		c.put("SetMark", new Object[] { "participantId", person, "Data", Map.of("kind", "FAVORITE") });
		c.put("GetPairAvailability", new Object[] { "a", person, "b", id.get("participant2"), "date", day });
		c.put("GetAvailability", new Object[] { "with", person, "company", id.get("organization"), "date", day });
		c.put("GetAvailabilityAt", new Object[] { "date", day, "time", "10:00", "duration", 30, "ids", String.valueOf(person) });
		c.put("GetCompanyMeetings", new Object[] { "member", person });
		// the event
		for (String cmd : List.of("GetParticipants", "GetMatches", "GetFacets", "GetSuggestions")) {
			c.put(cmd, new Object[] { "eventId", id.get("event"), "q", "ol" });
		}
		c.put("GetEvent", new Object[] { "id", id.get("event") });
		c.put("EnterEvent", new Object[] { "id", id.get("event") });
		c.put("FindEventOrganizerAccount", new Object[] { "eventId", id.get("event"), "email", id.get("accountEmail") });
		c.put("AssignEventOrganizer", new Object[] { "eventId", id.get("event"), "accountId", id.get("account") });
		c.put("UpdateEventCompany", new Object[] { "id", id.get("organization"), "Data", Map.of("name", "Changed") });
		c.put("UploadEventCompanyLogo", new Object[] { "id", id.get("organization"), "Data", Map.of("dataUrl", "data:image/png;base64,AAAA") });
		// notes, notifications, chat, searches, packages, tables, sectors, webhooks, blocks
		c.put("UpdateLead", new Object[] { "id", id.get("note"), "Data", Map.of("notes", "x", "leadStatus", "CLOSED") });
		c.put("MarkNotificationRead", new Object[] { "id", id.get("notification") });
		c.put("ReportChatMessage", new Object[] { "id", id.get("message"), "Data", Map.of("reason", "x") });
		c.put("ReviewChatReport", new Object[] { "id", id.get("message"), "Data", Map.of("action", "hide") });
		c.put("DeleteSavedSearch", new Object[] { "id", id.get("search") });
		c.put("UpdatePackage", new Object[] { "id", id.get("package"), "Data", Map.of("name", "Changed") });
		c.put("DeletePackage", new Object[] { "id", id.get("package") });
		c.put("ChoosePackage", new Object[] { "Data", Map.of("packageId", id.get("package")) });
		c.put("UpdateTable", new Object[] { "id", id.get("table"), "Data", Map.of("code", "X9") });
		c.put("DeleteTable", new Object[] { "id", id.get("table") });
		c.put("RotateTableQrCode", new Object[] { "id", id.get("table") });
		c.put("SaveVenuePins", new Object[] { "Data", List.of(Map.of("kind", "table", "id", id.get("table"), "x", 0.5, "y", 0.5)) });
		c.put("UpdateSector", new Object[] { "id", id.get("category"), "Data", Map.of("nameEn", "Changed") });
		c.put("DeleteSector", new Object[] { "id", id.get("category") });
		c.put("DeleteWebhook", new Object[] { "id", id.get("webhook") });
		c.put("TestWebhook", new Object[] { "id", id.get("webhook") });
		c.put("GetWebhookDeliveries", new Object[] { "id", id.get("webhook") });
		c.put("DeleteBlock", new Object[] { "id", id.get("block") });
		return c;
	}

	@Test
	void anotherEvent_reachesNothingOfThisEvent_throughAnyEndpoint() {
		Victim v = victim();
		World other = TestFixture.create(0, 12, 1);
		Participant otherOrganizer = TestFixture.staff(other, ParticipantType.ORGANIZER, "Other Organizer");
		Map<String, ApiClient> outsiders = new LinkedHashMap<>();
		outsiders.put("other organizer", TestFixture.client(otherOrganizer));
		outsiders.put("other participant", TestFixture.client(other.buyer()));
		ApiClient participant = TestFixture.client(v.w().autoExhibitor());

		JsonNode list = new ApiClient().ok("ListCommands");
		assertThat(list.size()).isGreaterThan(100);
		Map<String, Object[]> idCalls = idCalls(v);
		List<String> unknown = new ArrayList<>();
		List<String> wrong = new ArrayList<>();
		List<String> deletions = new ArrayList<>();
		List<String> others = new ArrayList<>();
		for (JsonNode c : list) {
			String name = c.path("command").asString();
			String role = c.path("role").asString();
			List<String> options = new ArrayList<>();
			c.path("options").forEach(o -> options.add(o.asString()));

			// signed in: POST only (except public reads marked GET)
			if (!options.contains("GET")) {
				Answer get = new ApiClient().get("Command=" + name + "&Token=" + participant.token());
				if (get.status() != 405) {
					wrong.add("GET " + name + " → " + get.status() + " (expected 405)");
				}
			}
			if ("ANYONE".equals(role)) {
				continue;
			}
			// signed out: 401
			Answer anon = new ApiClient().post(name);
			if (anon.status() != 401) {
				wrong.add(name + " signed out → " + anon.status() + " (expected 401)");
			}
			// a participant: 403 on the event team's and the super-admin's commands
			if (Set.of("STAFF", "ORGANIZER", "SUPER_ADMIN").contains(role)) {
				Answer p = participant.post(name);
				if (p.status() != 403) {
					wrong.add(name + " as a participant → " + p.status() + " (expected 403)");
				}
			}
			if (idCalls.containsKey(name)) {
				(name.startsWith("Delete") || name.startsWith("Remove") ? deletions : others).add(name);
			} else if (!NO_IDS.contains(name)) {
				unknown.add(name);
			}
		}
		assertThat(unknown).as("commands this test doesn't know (add them to idCalls or NO_IDS)").isEmpty();
		assertThat(wrong).as("commands that answer the wrong caller").isEmpty();
		assertThat(others.size() + deletions.size()).isGreaterThan(50);

		List<String> leaks = new ArrayList<>();
		List<String> calls = new ArrayList<>(others);
		calls.addAll(deletions); // deletions last
		for (var who : outsiders.entrySet()) {
			for (String name : calls) {
				if (PUBLIC.contains(name)) {
					continue;
				}
				Answer a = who.getValue().post(name, idCalls.get(name));
				boolean ok = a.status() >= 200 && a.status() < 300;
				if (QUERY_IDS.contains(name)) {
					// ids in query parameters (as the old test did): they may answer, but never with the first event's people
					if (ok && mentionsFirstEvent(a.raw().body(), v)) {
						leaks.add(name + " → " + a.status() + " (" + who.getKey() + ") shows the first event's people");
					}
				} else if (ok) {
					leaks.add(name + " → " + a.status() + " (" + who.getKey() + ") " + a.raw().body());
				}
			}
			// reads without ids (and with the first event's ids sent anyway) never show the first event's people
			for (String name : NO_IDS) {
				if (!name.startsWith("Get") && !name.startsWith("Export")) {
					continue;
				}
				Answer a = who.getValue().post(name, "id", v.ids().get("participant"), "participantId", v.ids().get("participant"), "eventId",
						v.ids().get("event"), "member", v.ids().get("participant"));
				if (a.status() >= 200 && a.status() < 300 && mentionsFirstEvent(a.raw().body(), v)) {
					leaks.add(name + " → " + a.status() + " (" + who.getKey() + ") shows the first event's people");
				}
			}
		}
		assertThat(leaks).as("calls from another event that answered with success").isEmpty();
		// the first event's meeting is untouched
		Meeting after = Db.tx(() -> Daos.meetings.find(v.meeting().getId()));
		assertThat(after.getStatus().name()).isEqualTo("CONFIRMED");
	}

	private static boolean mentionsFirstEvent(String body, Victim v) {
		return body.contains("\"" + v.w().buyer().getOrganization().getName() + "\"")
				|| body.contains("\"" + v.w().foodExhibitor().getOrganization().getName() + "\"") || body.contains(v.w().buyer().getEmail());
	}

	@Test
	void anotherCompany_inTheSameEvent_cannotReadOrChangePrivateData() {
		Victim v = victim();
		Long meeting = v.meeting().getId();
		Object note = v.ids().get("note");
		// Robots (another company of the same event) looks at the meeting and lead between Retail and Olive
		ApiClient robot = TestFixture.client(v.w().autoExhibitor());

		List<String> leaks = new ArrayList<>();
		check(leaks, robot, "GetMeeting", "id", meeting);
		check(leaks, robot, "GetMeetingNote", "id", meeting);
		check(leaks, robot, "SaveMeetingNote", "id", meeting, "Data", Map.of("notes", "x"));
		check(leaks, robot, "UpdateLead", "id", note, "Data", Map.of("notes", "x", "leadStatus", "CLOSED"));
		check(leaks, robot, "CancelMeeting", "id", meeting, "Data", Map.of("reason", "x"));
		check(leaks, robot, "CheckInMeeting", "id", meeting);
		check(leaks, robot, "GetMeetingIcs", "id", meeting);
		check(leaks, robot, "DeleteSavedSearch", "id", v.ids().get("search"));

		// lists only ever contain her own company's private data
		String leads = robot.post("GetLeads", "scope", "company").raw().body();
		assertThat(leads).doesNotContain("\"id\":" + note + ",");
		String companyMeetings = robot.post("GetCompanyMeetings", "member", v.ids().get("participant")).raw().body();
		assertThat(companyMeetings).doesNotContain("\"id\":" + meeting + ",");
		assertThat(leaks).as("another company's private data reached").isEmpty();
	}

	private static void check(List<String> leaks, ApiClient who, String command, Object... fields) {
		Answer a = who.post(command, fields);
		if (a.status() >= 200 && a.status() < 300) {
			leaks.add(command + " → " + a.status() + " " + a.raw().body());
		}
	}
}
