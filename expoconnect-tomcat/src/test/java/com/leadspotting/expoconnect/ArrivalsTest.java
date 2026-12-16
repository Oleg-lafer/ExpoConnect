package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import com.leadspotting.expoconnect.ApiClient.Answer;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;

/** The Arrivals tab: the event team marks who physically arrived, once, and can undo a mistake. */
class ArrivalsTest {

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

	private static ApiClient demo(String name) {
		return new ApiClient().demo(name);
	}

	private static int arrived(ApiClient s) {
		return s.ok("GetArrivals", "size", 1).path("stats").path("arrived").asInt();
	}

	private static boolean isNull(JsonNode n) {
		return n == null || n.isNull() || n.isMissingNode();
	}

	@Test
	void theTeamMarksWhoArrived_twoDesksKeepTheFirstTime_andAMistakeCanBeUndone() {
		ApiClient noa = demo("Noa Shapira");
		ApiClient tamar = demo("Tamar Klein"); // meeting coordinator: works the desk too
		Long tom = person("Tom Becker").getId();
		try {
			JsonNode list = noa.ok("GetArrivals", "state", "ALL", "q", "Tom Becker");
			assertThat(list.path("total").asInt()).isEqualTo(1);
			assertThat(isNull(list.path("items").get(0).path("arrivedAt"))).isTrue();
			assertThat(isNull(list.path("stats").path("expected"))).isFalse();
			int before = arrived(noa);

			JsonNode first = noa.ok("MarkArrived", "id", tom);
			assertThat(isNull(first.path("item").path("arrivedAt"))).isFalse();
			assertThat(first.path("item").path("markedBy").asString()).isEqualTo("Noa Shapira");
			assertThat(first.path("stats").path("arrived").asInt()).isEqualTo(before + 1);

			// a second desk marks him again: the first time and name stay
			JsonNode again = tamar.ok("MarkArrived", "id", tom);
			assertThat(again.path("item").path("arrivedAt").asString()).isEqualTo(first.path("item").path("arrivedAt").asString());
			assertThat(again.path("item").path("markedBy").asString()).isEqualTo("Noa Shapira");
			assertThat(again.path("stats").path("arrived").asInt()).isEqualTo(before + 1);

			assertThat(noa.ok("GetArrivals", "state", "ARRIVED", "q", "tom becker").path("total").asInt()).isEqualTo(1);
			assertThat(noa.ok("GetArrivals", "state", "NOT_ARRIVED", "q", "tom becker").path("total").asInt()).isEqualTo(0);
			// shown in People and in the participants export too
			assertThat(isNull(noa.ok("GetPeople", "page", 0, "q", "tom becker").path("items").get(0).path("arrivedAt"))).isFalse();
			Answer csv = noa.post("ExportParticipants");
			assertThat(csv.status()).isEqualTo(200);
			assertThat(csv.raw().body()).contains("Arrival marked by");

			// participants can't mark anyone, themselves included
			ApiClient tomSession = demo("Tom Becker");
			assertThat(tomSession.post("MarkArrived", "id", tom).status()).isEqualTo(403);
			assertThat(tomSession.post("GetArrivals").status()).isEqualTo(403);

			JsonNode undone = noa.ok("UndoArrival", "id", tom);
			assertThat(isNull(undone.path("item").path("arrivedAt"))).isTrue();
			assertThat(isNull(undone.path("item").path("markedBy"))).isTrue();
			assertThat(undone.path("stats").path("arrived").asInt()).isEqualTo(before);
			assertThat(Db.tx(() -> Daos.participants.find(tom)).getArrivedAt()).isNull();
		} finally {
			noa.post("UndoArrival", "id", tom);
		}
	}

	@Test
	void onlyApprovedPeopleOfThisEvent_canBeMarked() {
		ApiClient noa = demo("Noa Shapira");
		Long eventId = event().getId();
		// someone from another event: not found
		Participant other = Db.tx(() -> Daos.participants.all().stream().filter(p -> !p.getEvent().getId().equals(eventId)).findFirst().orElseThrow());
		assertThat(noa.post("MarkArrived", "id", other.getId()).status()).isEqualTo(404);

		// waiting for approval: not on the list, and can't be marked until approved
		Participant p = Db.tx(() -> {
			Participant x = Daos.participants.byEvent(eventId).stream()
					.filter(y -> y.isDemo() && y.isApproved() && y.getFeaturedOrder() == null && !y.getType().isStaff() && y.getArrivedAt() == null)
					.findFirst().orElseThrow();
			x.setApproval(ApprovalStatus.PENDING);
			Daos.participants.update(x);
			return x;
		});
		try {
			assertThat(noa.ok("GetArrivals", "state", "ALL", "q", p.getFullName()).path("total").asInt()).isEqualTo(0);
			Answer conflict = noa.post("MarkArrived", "id", p.getId());
			assertThat(conflict.status()).isEqualTo(409);
			assertThat(conflict.errorCode()).isEqualTo("arrivalNotApproved");
		} finally {
			Db.tx(() -> {
				Participant x = Daos.participants.find(p.getId());
				x.setApproval(ApprovalStatus.APPROVED);
				Daos.participants.update(x);
			});
		}
		// event staff aren't on the list either
		assertThat(noa.ok("GetArrivals", "state", "ALL", "q", "Noa Shapira").path("total").asInt()).isEqualTo(0);
	}
}
