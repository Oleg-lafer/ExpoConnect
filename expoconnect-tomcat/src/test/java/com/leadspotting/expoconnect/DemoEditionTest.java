package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.auth.AccountService.RegistrationCommand;
import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.Notification;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.UserAccount;
import com.leadspotting.expoconnect.seed.DemoData;
import com.leadspotting.expoconnect.service.EventTime;

/** With a saved database: restarting after the demo event ended starts a new edition and keeps real accounts. */
class DemoEditionTest {

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	@Test
	void restartAfterTheEvent_startsANewEdition_andKeepsRealAccounts() {
		LocalDate today = LocalDate.now(ZoneId.of("Asia/Jerusalem"));
		Event before = Db.tx(() -> Daos.events.first().orElseThrow());
		Long sector = Db.tx(() -> Daos.categories.byEvent(before.getId()).get(0).getId());
		Participant real = Db.tx(() -> {
			SignedInUser u = AccountService.signUp("keep@real-co.test", "long-enough-pw", "Keep Me", "en");
			return AccountService.register(u, before.getId(), new RegistrationCommand("Keep Me", "Buyer", "BUYER", "Keep Co Test", "Israel", null, null,
					null, List.of(), List.of(sector), null, null, null, "keep-me"), "en");
		});

		// "the server was off for a while": the saved event ended a week ago, and demo meetings had sent reminders
		Db.tx(() -> {
			Event e = Daos.events.first().orElseThrow();
			e.setStartDate(today.minusDays(9));
			e.setEndDate(today.minusDays(7));
			Daos.events.update(e);
			Meeting m = Daos.meetings.byEvent(e.getId()).stream().filter(x -> x.getRequester().isDemo() && x.getRecipient().isDemo()).findFirst()
					.orElseThrow();
			Daos.notifications.insert(new Notification(m.getRequester(), "REMINDER_24H", m, m.getRecipient().getFullName(), null, Instant.now()));
		});
		DemoData.ensure();

		Event after = Db.tx(() -> Daos.events.first().orElseThrow());
		assertThat(after.getId()).isEqualTo(before.getId());
		assertThat(after.getStartDate()).isEqualTo(today);
		assertThat(after.getEndDate()).isEqualTo(today.plusDays(2));

		List<Participant> keptProfiles = Db.tx(() -> {
			UserAccount kept = Daos.accounts.byEmail("keep@real-co.test").orElseThrow();
			return Daos.participants.byAccount(kept.getId());
		});
		assertThat(keptProfiles).extracting(Participant::getId).containsExactly(real.getId());
		assertThat(keptProfiles.get(0).getApproval()).isEqualTo(ApprovalStatus.PENDING);

		List<Meeting> demoMeetings = Db.tx(() -> Daos.meetings.byEvent(after.getId()).stream()
				.filter(m -> m.getRequester().isDemo() && m.getRecipient().isDemo()).toList());
		assertThat(demoMeetings).isNotEmpty();
		assertThat(demoMeetings).allSatisfy(m -> assertThat(EventTime.localDate(after, m.getStartAt())).isBetween(today, today.plusDays(2)));
	}
}
