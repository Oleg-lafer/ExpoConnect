package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.TestFixture.World;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.MatchingService;
import com.leadspotting.expoconnect.service.MatchingService.Match;

class MatchingServiceTest {

	private static Participant fresh(Participant p) {
		return Daos.participants.find(p.getId());
	}

	@Test
	void buyerLookingForFood_ranksTheFoodExhibitorFirst_withAReason() {
		World w = TestFixture.create(0, 12, 1);
		List<Match> ranked = Db.tx(() -> MatchingService.rank(fresh(w.buyer()), List.of(fresh(w.autoExhibitor()), fresh(w.foodExhibitor())), "en"));

		assertThat(ranked.get(0).participant().getId()).isEqualTo(w.foodExhibitor().getId());
		assertThat(ranked.get(0).score()).isGreaterThan(ranked.get(1).score()).isBetween(0, 100);
		assertThat(ranked.get(0).reason()).contains("Food");
	}

	@Test
	void reasonsAreTranslated() {
		World w = TestFixture.create(0, 12, 1);
		Match he = Db.tx(() -> MatchingService.rank(fresh(w.buyer()), List.of(fresh(w.foodExhibitor())), "he").get(0));
		assertThat(he.reason()).contains("מזון");
	}
}
