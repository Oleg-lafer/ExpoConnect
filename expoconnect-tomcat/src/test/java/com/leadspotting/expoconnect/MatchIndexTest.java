package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.MatchIndex;
import com.leadspotting.expoconnect.service.MatchingService;

/** The precomputed matching snapshot: the same scores as scoring one pair at a time, and changes show at once. */
class MatchIndexTest {

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	private static Event event() {
		return Daos.events.first().orElseThrow();
	}

	private static Participant person(String name) {
		return Db.tx(() -> Daos.participants.byEvent(event().getId()).stream().filter(p -> p.getFullName().equals(name)).findFirst().orElseThrow());
	}

	@Test
	void fastScores_equalTheFullScore_forEveryPairInTheDemo() {
		Db.tx(() -> {
			MatchIndex.Snapshot snap = MatchIndex.snapshot(event());
			Map<Long, Participant> people = Daos.participants.byIds(snap.byId().keySet());
			int pairs = 0;
			for (Participant me : people.values()) {
				List<MatchingService.Ranked> ranked = MatchingService.rank(me, snap, e -> e.id() != me.getId());
				for (int i = 1; i < ranked.size(); i++) {
					assertThat(ranked.get(i - 1).score()).isGreaterThanOrEqualTo(ranked.get(i).score());
				}
				for (MatchingService.Ranked r : ranked) {
					int full = MatchingService.score(me, people.get(r.entry().id()), snap.context(), "en").score();
					assertThat(r.score()).as(me.getFullName() + " → " + r.entry().name()).isEqualTo(full);
					pairs++;
				}
			}
			assertThat(pairs).isGreaterThan(500);
		});
	}

	@Test
	void profileChangesAndRejections_showInDiscoverAtOnce() {
		Participant amit = person("Amit Peretz");
		ApiClient tom = new ApiClient().demo("Tom Becker");
		long eventId = Db.tx(() -> event().getId());
		assertThat(search(tom, eventId, "quantumsprout").path("total").asInt()).isZero();

		// Amit edits his profile: Tom finds him by the new word on his very next search
		new ApiClient().demo("Amit Peretz").ok("SaveProfile", "Data",
				Map.of("businessNeed", "Looking for quantumsprout growers and agricultural importers."));
		JsonNode found = search(tom, eventId, "quantumsprout");
		assertThat(found.path("total").asInt()).isEqualTo(1);
		assertThat(found.path("items").get(0).path("participant").path("fullName").asString()).isEqualTo("Amit Peretz");

		// the organizer rejects him: he is gone from search and recommendations at once
		approval(amit.getId(), ApprovalStatus.REJECTED);
		try {
			assertThat(search(tom, eventId, "amit").path("total").asInt()).isZero();
			JsonNode matches = tom.ok("GetMatches", "eventId", eventId, "limit", 50);
			assertThat(matches.toString()).doesNotContain("Amit Peretz");
		} finally {
			approval(amit.getId(), ApprovalStatus.APPROVED);
		}
		assertThat(search(tom, eventId, "amit").path("total").asInt()).isEqualTo(1);
	}

	private static JsonNode search(ApiClient who, long eventId, String q) {
		return who.ok("GetParticipants", "eventId", eventId, "page", 0, "size", 10, "q", q);
	}

	private static void approval(Long id, ApprovalStatus status) {
		Db.tx(() -> {
			Participant p = Daos.participants.find(id);
			p.setApproval(status);
			Daos.participants.update(p);
		});
	}
}
