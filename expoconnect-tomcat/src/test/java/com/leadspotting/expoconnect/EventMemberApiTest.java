package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import tools.jackson.databind.JsonNode;

class EventMemberApiTest {

	private static final String PASSWORD = "long-enough-pw";

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	@Test
	void addsMultipleAccountsAsApprovedVisitorsAndKeepsTheirExistingProfiles() {
		String name = "Directory " + UUID.randomUUID();
		var returning = account(name + " A");
		var newMember = account(name + " B");
		var newMemberTwo = account(name + " C");
		var source = TestFixture.create(0, 5, 1);
		var target = TestFixture.create(0, 5, 1);
		link(source.buyer(), returning);
		var organizer = organizer(target);

		JsonNode first = organizer.ok("SearchEventMembers", "q", name, "page", 0, "size", 1);
		assertThat(first.path("hasMore").asBoolean()).isTrue();
		assertThat(first.path("items").get(0).path("accountId").asLong()).isEqualTo(returning.id());
		JsonNode second = organizer.ok("SearchEventMembers", "q", name, "page", 1, "size", 1);
		assertThat(second.path("items").get(0).path("accountId").asLong()).isEqualTo(newMember.id());
		JsonNode exact = organizer.ok("SearchEventMembers", "q", newMember.email().toUpperCase(Locale.ROOT)).path("items");
		assertThat(exact).hasSize(1);
		assertThat(exact.get(0).path("maskedEmail").asString()).endsWith("@members.test").doesNotContain(newMember.email());
		assertThat(exact.get(0).has("email")).isFalse();

		JsonNode result = add(organizer, returning.id(), newMember.id(), newMember.id(), newMemberTwo.id());
		assertThat(result.path("added")).hasSize(3);
		assertThat(result.path("skipped")).isEmpty();
		long eventId = target.event().getId();
		long newParticipantId = Db.tx(() -> {
			var reused = Daos.participants.firstByEventAndAccount(eventId, returning.id()).orElseThrow();
			var firstNew = Daos.participants.firstByEventAndAccount(eventId, newMember.id()).orElseThrow();
			var secondNew = Daos.participants.firstByEventAndAccount(eventId, newMemberTwo.id()).orElseThrow();
			assertThat(reused.getFullName()).isEqualTo(name + " A");
			assertThat(reused.getOrganization().getId()).isEqualTo(source.buyer().getOrganization().getId());
			assertThat(reused.getTitle()).isEqualTo(source.buyer().getTitle());
			assertThat(reused.getInterests()).isEmpty();
			assertThat(reused.getType()).isEqualTo(ParticipantType.VISITOR);
			assertThat(reused.getApproval()).isEqualTo(ApprovalStatus.APPROVED);
			assertThat(reused.getInviteCode()).isNull();
			assertThat(firstNew.getOrganization().getName()).isEmpty();
			assertThat(firstNew.getOrganization().getId()).isNotEqualTo(secondNew.getOrganization().getId());
			assertThat(Daos.participants.find(source.buyer().getId()).getType()).isEqualTo(ParticipantType.BUYER);
			return reused.getId();
		});
		JsonNode people = organizer.ok("GetPeople", "page", 0).path("items");
		assertThat(people).anySatisfy(row -> {
			var profile = row.path("person");
			assertThat(profile.path("fullName").asString()).isEqualTo(name + " B");
			assertThat(profile.path("organization").path("initials").asString()).isEqualTo("?");
		});
		var memberClient = returning.signIn();
		assertThat(memberClient.ok("GetMe").path("events")).hasSize(2);
		assertThat(memberClient.ok("SwitchEvent", "participantId", newParticipantId).path("next").asString()).isEqualTo("home.html");
		assertThat(memberClient.ok("GetMe").path("event").path("id").asLong()).isEqualTo(eventId);

		JsonNode retry = add(organizer, returning.id(), newMember.id(), newMemberTwo.id());
		assertThat(retry.path("added")).isEmpty();
		assertThat(retry.path("skipped")).hasSize(3);
		assertThat(retry.path("skipped").get(0).path("reason").asString()).isEqualTo("ALREADY_IN_EVENT");
		assertThat(organizer.ok("SearchEventMembers", "q", name).path("items")).isEmpty();
		assertThat(Db.tx(() -> Db.number("select count(*) from expo_ACTIVITY_audit_entry "
				+ "where event_id = ? and action = 'person.add' and target_id = ?", eventId, newParticipantId))).isEqualTo(1);
	}

	@Test
	void protectsTheDirectoryAndSkipsExistingInvitationsAndUnavailableAccounts() {
		var target = TestFixture.create(0, 5, 1);
		var organizer = organizer(target);
		var coordinator = TestFixture.client(TestFixture.staff(target, ParticipantType.COORDINATOR, "Coordinator"));
		var attendee = TestFixture.client(target.buyer());
		var invited = account("Invite already exists");
		var available = account("Still available");
		assertThat(new ApiClient().post("SearchEventMembers").status()).isEqualTo(401);
		for (var outsider : List.of(coordinator, attendee)) {
			assertThat(outsider.post("SearchEventMembers").status()).isEqualTo(403);
			assertThat(outsider.post("AddEventMembers", "Data", Map.of("accountIds", List.of(available.id()))).status()).isEqualTo(403);
		}
		assertThat(organizer.post("AddEventMembers", "Data", Map.of("accountIds", List.of())).status()).isEqualTo(400);
		assertThat(organizer.post("AddEventMembers", "Data", "{\"accountIds\":[1.25]}").status()).isEqualTo(400);

		JsonNode existing = organizer.ok("AddPerson", "Data",
				Map.of("fullName", "Existing invitation", "email", invited.email(), "company", "Example company"));
		long existingId = existing.path("person").path("id").asLong();
		assertThat(organizer.ok("SearchEventMembers", "q", invited.email()).path("items")).isEmpty();
		JsonNode result = add(organizer, invited.id(), available.id(), Long.MAX_VALUE);
		assertThat(result.path("added")).hasSize(1);
		assertThat(result.path("added").get(0).path("accountId").asLong()).isEqualTo(available.id());
		assertThat(result.path("skipped")).hasSize(2);
		assertThat(result.path("skipped").toString()).contains("ALREADY_IN_EVENT", "UNAVAILABLE");
		Db.tx(() -> {
			var participant = Daos.participants.find(existingId);
			assertThat(participant.getAccount()).isNull();
			assertThat(participant.getInviteCode()).isNotBlank();
		});
	}

	private static JsonNode add(ApiClient organizer, Long... accountIds) {
		return organizer.ok("AddEventMembers", "Data", Map.of("accountIds", List.of(accountIds)));
	}

	private static ApiClient organizer(TestFixture.World event) {
		var account = account("Regular event organizer");
		link(TestFixture.staff(event, ParticipantType.ORGANIZER, "Regular event organizer"), account);
		return account.signIn();
	}

	private static void link(Participant participant, Account account) {
		Db.tx(() -> {
			Participant fresh = Daos.participants.find(participant.getId());
			fresh.setAccount(Daos.accounts.find(account.id()));
			fresh.setEmail(account.email());
			Daos.participants.update(fresh);
		});
	}

	private static Account account(String name) {
		String email = UUID.randomUUID() + "@members.test";
		new ApiClient().ok("SignUp", "email", email, "password", PASSWORD, "fullName", name);
		return new Account(Db.tx(() -> Daos.accounts.byEmail(email).orElseThrow().getId()), email);
	}

	private record Account(long id, String email) {
		ApiClient signIn() {
			ApiClient client = new ApiClient();
			return client.token(client.ok("SignIn", "email", email, "password", PASSWORD).path("token").asString());
		}
	}
}
