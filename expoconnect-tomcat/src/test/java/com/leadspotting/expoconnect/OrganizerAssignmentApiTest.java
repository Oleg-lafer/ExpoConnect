package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.ApiClient.Answer;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import tools.jackson.databind.JsonNode;

class OrganizerAssignmentApiTest {

	private static final String PASSWORD = "long-enough-pw";

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	private record Account(long id, String email) {
		ApiClient signIn() {
			ApiClient client = new ApiClient();
			return client.token(client.ok("SignIn", "email", email, "password", PASSWORD).path("token").asString());
		}
	}

	private static Account account(String name, boolean admin) {
		String email = UUID.randomUUID() + "@assignment.test";
		new ApiClient().ok("SignUp", "email", email, "password", PASSWORD, "fullName", name);
		return Db.tx(() -> {
			var account = Daos.accounts.byEmail(email).orElseThrow();
			if (admin) {
				account.setSuperAdmin(true);
				Daos.accounts.update(account);
			}
			return new Account(account.getId(), email);
		});
	}

	private static JsonNode event(ApiClient admin, String name) {
		return admin.ok("CreateEvent", "Data", Map.of("name", name, "startDate", "2027-05-10"));
	}

	private static JsonNode invite(ApiClient admin, Account account) {
		return admin.ok("AddPerson", "Data", Map.of("fullName", "Invited organizer", "email", account.email(),
				"company", "Events team", "type", "ORGANIZER"));
	}

	private static JsonNode assign(ApiClient admin, long eventId, Account account) {
		return admin.ok("AssignEventOrganizer", "eventId", eventId, "accountId", account.id());
	}

	@Test
	void pendingInviteBecomesAnOrganizerProfileForTheSameLogin() {
		ApiClient admin = account("Event owner", true).signIn();
		Account member = account("Michael", false);
		ApiClient visitor = member.signIn();
		JsonNode first = event(admin, "Visitor event");
		long firstId = first.path("id").asLong();
		admin.ok("SaveEventSettings", "Data", Map.of("status", "OPEN", "requireApproval", false));
		visitor.ok("Register", "Data", Map.of("eventSlug", first.path("slug").asString(), "fullName", "Michael",
				"company", "Visitor company", "linkedinUsername", "michael-test"));
		long visitorId = visitor.ok("GetMe").path("participant").path("id").asLong();

		long organizerEvent = event(admin, "Organizer event").path("id").asLong();
		JsonNode invited = invite(admin, member);
		long organizerId = invited.path("person").path("id").asLong();
		String inviteCode = invited.path("inviteLink").asString().split("code=", 2)[1];
		JsonNode found = admin.ok("FindEventOrganizerAccount", "eventId", organizerEvent,
				"email", " " + member.email().toUpperCase(Locale.ROOT) + " ");
		assertThat(found.path("accountId").asLong()).isEqualTo(member.id());
		assertThat(found.path("emailVerified").asBoolean()).isFalse();
		assertThat(found.path("email").asString()).isEqualTo(member.email());

		JsonNode assigned = assign(admin, organizerEvent, member);
		assertThat(assigned.path("eventId").asLong()).isEqualTo(organizerEvent);
		assertThat(assigned.path("accountId").asLong()).isEqualTo(member.id());
		assertThat(assigned.path("participantId").asLong()).isEqualTo(organizerId);
		assertThat(assigned.path("type").asString()).isEqualTo("ORGANIZER");
		assertThat(assigned.path("approval").asString()).isEqualTo("APPROVED");
		assertThat(assign(admin, organizerEvent, member)).isEqualTo(assigned);
		assertThat(visitor.post("GetInvite", "code", inviteCode).status()).isEqualTo(404);
		assertThat(Db.tx(() -> Db.number("select count(*) from expo_ACTIVITY_audit_entry "
				+ "where event_id = ? and action = 'event.assignOrganizer' and target_id = ?", organizerEvent, organizerId))).isEqualTo(1);

		ApiClient signedIn = member.signIn();
		JsonNode me = signedIn.ok("GetMe");
		assertThat(me.path("events")).hasSize(2);
		assertThat(me.path("event").path("id").asLong()).isEqualTo(firstId);
		assertThat(me.path("participant").path("id").asLong()).isEqualTo(visitorId);
		assertThat(me.path("participant").path("type").asString()).isEqualTo("VISITOR");
		assertThat(signedIn.ok("SwitchEvent", "participantId", organizerId).path("next").asString()).isEqualTo("admin.html");
		assertThat(signedIn.ok("GetEventSettings").path("slug").asString()).startsWith("organizer-event");
		assertThat(signedIn.post("GetAdminDashboard").ok()).isTrue();
	}

	@Test
	void directlyCreatesAProfileOrPromotesOneAlreadyLinked() {
		ApiClient admin = account("Another owner", true).signIn();
		Account member = account("Existing account", false);
		ApiClient visitor = member.signIn();
		JsonNode existing = event(admin, "Existing visitor event");
		long existingId = existing.path("id").asLong();
		admin.ok("SaveEventSettings", "Data", Map.of("status", "OPEN", "requireApproval", false));
		visitor.ok("Register", "Data", Map.of("eventSlug", existing.path("slug").asString(), "fullName", "Visitor",
				"company", "Visitor company", "linkedinUsername", "existing-visitor"));
		long visitorId = visitor.ok("GetMe").path("participant").path("id").asLong();
		assertThat(assign(admin, existingId, member).path("participantId").asLong()).isEqualTo(visitorId);

		long anotherId = event(admin, "Direct assignment event").path("id").asLong();
		JsonNode assigned = assign(admin, anotherId, member);
		assertThat(assigned.path("participantId").asLong()).isNotEqualTo(visitorId);
		assertThat(assign(admin, anotherId, member)).isEqualTo(assigned);
		assertThat(member.signIn().ok("GetMe").path("events")).hasSize(2);
	}

	@Test
	void deniesOutsidersAndDoesNotTakeOverAnExistingProfile() {
		ApiClient admin = account("Owner", true).signIn();
		ApiClient outsider = account("Other super-admin", true).signIn();
		Account member = account("Requested member", false);
		ApiClient regular = member.signIn();
		long eventId = event(admin, "Restricted assignment event").path("id").asLong();

		assertThat(outsider.post("FindEventOrganizerAccount", "eventId", eventId, "email", member.email()).status()).isEqualTo(404);
		assertThat(outsider.post("AssignEventOrganizer", "eventId", eventId, "accountId", member.id()).status()).isEqualTo(404);
		assertThat(regular.post("FindEventOrganizerAccount", "eventId", eventId, "email", member.email()).status()).isEqualTo(403);
		assertThat(regular.post("AssignEventOrganizer", "eventId", eventId, "accountId", member.id()).status()).isEqualTo(403);

		long occupied = invite(admin, member).path("person").path("id").asLong();
		Account current = account("Account already linked", false);
		Db.tx(() -> {
			var profile = Daos.participants.find(occupied);
			profile.setAccount(Daos.accounts.find(current.id()));
			profile.setInviteCode(null);
			Daos.participants.update(profile);
		});
		Answer conflict = admin.post("AssignEventOrganizer", "eventId", eventId, "accountId", member.id());
		assertThat(conflict.status()).isEqualTo(409);
		assertThat(conflict.errorCode()).isEqualTo("organizerAssignmentConflict");
		assertThat(Db.tx(() -> Daos.participants.find(occupied).getAccount().getId())).isEqualTo(current.id());
	}

	@Test
	void concurrentAssignmentsAndInviteAcceptanceKeepOneProfile() throws Exception {
		Account owner = account("Concurrent owner", true);
		ApiClient admin = owner.signIn();
		ApiClient secondAdmin = owner.signIn();
		Account member = account("Concurrent member", false);
		ApiClient invitee = member.signIn();
		long eventId = event(admin, "Concurrent assignment event").path("id").asLong();
		JsonNode invited = invite(admin, member);
		long participantId = invited.path("person").path("id").asLong();
		String code = invited.path("inviteLink").asString().split("code=", 2)[1];

		CountDownLatch start = new CountDownLatch(1);
		var first = CompletableFuture.supplyAsync(() -> {
			await(start);
			return assign(admin, eventId, member);
		});
		var second = CompletableFuture.supplyAsync(() -> {
			await(start);
			return assign(secondAdmin, eventId, member);
		});
		var claim = CompletableFuture.supplyAsync(() -> {
			await(start);
			return invitee.post("AcceptInvite", "code", code);
		});
		start.countDown();
		assertThat(first.get(30, TimeUnit.SECONDS).path("participantId").asLong()).isEqualTo(participantId);
		assertThat(second.get(30, TimeUnit.SECONDS).path("participantId").asLong()).isEqualTo(participantId);
		assertThat(claim.get(30, TimeUnit.SECONDS).status()).isIn(200, 404);
		assertThat(Db.tx(() -> Daos.participants.eventAccountCandidates(eventId, member.id(), member.email())))
				.extracting(p -> p.getId()).containsExactly(participantId);
	}

	private static void await(CountDownLatch start) {
		try {
			if (!start.await(10, TimeUnit.SECONDS)) {
				throw new AssertionError("Concurrent assignment test did not start");
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new AssertionError(e);
		}
	}
}
