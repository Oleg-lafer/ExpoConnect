package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.TestFixture.World;
import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.EmailMessage;
import com.leadspotting.expoconnect.model.LocationPreference;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Notification;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.ConflictException;
import com.leadspotting.expoconnect.service.EventSetupService;
import com.leadspotting.expoconnect.service.EventSetupService.ImportResult;
import com.leadspotting.expoconnect.service.EventSetupService.PersonInput;
import com.leadspotting.expoconnect.service.NotificationService;
import com.leadspotting.expoconnect.service.SchedulingService;
import com.leadspotting.expoconnect.service.SchedulingService.BookCommand;
import com.leadspotting.expoconnect.service.SchedulingService.RequestCommand;

/**
 * Notifications and reminders, booking on someone's behalf, invites, password reset and the CSV import, straight on
 * the services (each call in its own transaction, as a command would run it).
 */
class NewFeaturesTest {

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	private static Participant fresh(Participant p) {
		return Daos.participants.find(p.getId());
	}

	private static List<String> types(Participant p) {
		return Db.tx(() -> Daos.notifications.byRecipient(p.getId(), 50).stream().map(Notification::getType).toList());
	}

	private static List<String> subjects(String email) {
		return Db.tx(() -> Daos.emails.byToAddress(email, 50).stream().map(EmailMessage::getSubject).toList());
	}

	private static String unique(String local, String domain) {
		return local + "-" + System.nanoTime() + "@" + domain;
	}

	@Test
	void requestAndAccept_notifyTheOtherSide_inAppAndByEmail() {
		World w = TestFixture.create(0, 12, 2);
		Meeting m = Db.tx(() -> SchedulingService.request(fresh(w.buyer()), new RequestCommand(w.foodExhibitor().getId(), w.day().toString(), "10:00", 30,
				"Intro", null, LocationPreference.TABLE), null));
		assertThat(types(w.foodExhibitor())).containsExactly("REQUEST_RECEIVED");
		assertThat(subjects(w.foodExhibitor().getEmail())).anyMatch(s -> s.startsWith("Bea Buyer asked to meet you"));

		Db.tx(() -> SchedulingService.accept(fresh(w.foodExhibitor()), m.getId()));
		assertThat(types(w.buyer())).containsExactly("ACCEPTED");
		String[] texts = Db.tx(() -> {
			Notification n = Daos.notifications.byRecipient(w.buyer().getId(), 1).get(0);
			return new String[] { NotificationService.text(n, "en"), NotificationService.text(n, "he") };
		});
		assertThat(texts[0]).startsWith("Omer Olive accepted your meeting on");
		assertThat(texts[1]).contains("Omer Olive").contains("אישר");

		Db.tx(() -> SchedulingService.cancel(fresh(w.buyer()), m.getId(), "Plans changed"));
		assertThat(types(w.foodExhibitor())).contains("CANCELLED");
	}

	@Test
	void reminder30Minutes_isSentOnce_toBothSides() {
		World w = TestFixture.create(0, 12, 2);
		Long id = Db.tx(() -> {
			Meeting m = new Meeting();
			m.setEvent(Daos.events.find(w.event().getId()));
			m.setRequester(fresh(w.buyer()));
			m.setRecipient(fresh(w.foodExhibitor()));
			Instant start = App.now().plus(Duration.ofMinutes(20));
			m.setStartAt(start);
			m.setEndAt(start.plus(Duration.ofMinutes(30)));
			m.setStatus(MeetingStatus.CONFIRMED);
			m.setCreatedAt(App.now());
			m.setUpdatedAt(App.now());
			return Daos.meetings.save(m).getId();
		});
		NotificationService.reminders();
		NotificationService.reminders();
		assertThat(types(w.buyer())).containsExactly("REMINDER_30M");
		assertThat(types(w.foodExhibitor())).containsExactly("REMINDER_30M");
		assertThat(Db.tx(() -> Daos.meetings.find(id)).isReminded30m()).isTrue();
	}

	@Test
	void staffBookOnBehalf_neverDoubleBooks_andTellsBothPeople() {
		World w = TestFixture.create(0, 12, 2);
		Participant organizer = TestFixture.staff(w, ParticipantType.ORGANIZER, "Orla Organizer");
		Participant coordinator = TestFixture.staff(w, ParticipantType.COORDINATOR, "Coby Coordinator");
		String day = w.day().toString();

		Meeting booked = Db.tx(() -> SchedulingService.bookOnBehalf(fresh(organizer), new BookCommand(w.buyer().getId(), w.foodExhibitor().getId(), day,
				"11:00", 30, "Intro", LocationPreference.TABLE, true)));
		assertThat(booked.getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
		assertThat(booked.getResource()).isNotNull();
		assertThat(booked.getBookedBy().getId()).isEqualTo(organizer.getId());
		assertThat(types(w.buyer())).containsExactly("BOOKED_FOR_YOU");
		assertThat(types(w.foodExhibitor())).containsExactly("BOOKED_FOR_YOU");

		// the buyer is busy at 11:00 now: not even staff can double-book them
		assertThatThrownBy(() -> Db.tx(() -> SchedulingService.bookOnBehalf(fresh(coordinator), new BookCommand(w.autoExhibitor().getId(),
				w.buyer().getId(), day, "11:00", 30, null, LocationPreference.TABLE, true)))).isInstanceOf(ConflictException.class);

		// a coordinator can send a request on someone's behalf
		Meeting request = Db.tx(() -> SchedulingService.bookOnBehalf(fresh(coordinator), new BookCommand(w.autoExhibitor().getId(), w.buyer().getId(),
				day, "14:00", 30, null, LocationPreference.TABLE, false)));
		assertThat(request.getStatus()).isEqualTo(MeetingStatus.PENDING);
		assertThat(types(w.autoExhibitor())).containsExactly("REQUEST_SENT_FOR_YOU");
		assertThat(types(w.buyer())).contains("REQUEST_RECEIVED");

		// attendees can't book for other people
		assertThatThrownBy(() -> Db.tx(() -> SchedulingService.bookOnBehalf(fresh(w.buyer()), new BookCommand(w.autoExhibitor().getId(),
				w.foodExhibitor().getId(), day, "16:00", 30, null, LocationPreference.TABLE, true)))).isInstanceOf(ApiException.class).extracting("code")
				.isEqualTo("organizerOnly");
	}

	@Test
	void staffCanInviteAnAttendeeAsThemselves() {
		World w = TestFixture.create(0, 12, 2);
		Participant organizer = TestFixture.staff(w, ParticipantType.ORGANIZER, "Orla Organizer");
		Participant coordinator = TestFixture.staff(w, ParticipantType.COORDINATOR, "Coby Coordinator");
		String day = w.day().toString();

		for (Participant staff : List.of(organizer, coordinator)) {
			ApiClient client = TestFixture.client(staff);
			Participant recipient = staff == organizer ? w.foodExhibitor() : w.autoExhibitor();
			var request = client.ok("RequestMeeting", "Data",
					Map.of("recipientId", recipient.getId(), "date", day, "time", "10:00", "durationMinutes", 30));
			long id = request.path("id").asLong();
			Db.tx(() -> {
				Meeting saved = Daos.meetings.find(id);
				assertThat(saved.getRequester().getId()).isEqualTo(staff.getId());
				assertThat(saved.getRecipient().getId()).isEqualTo(recipient.getId());
				assertThat(saved.getStatus()).isEqualTo(MeetingStatus.PENDING);
				assertThat(saved.getBookedBy()).isNull();
			});
			assertThat(client.ok("GetMeetings", "tab", "pending").path("meetings").get(0).path("id").asLong()).isEqualTo(id);
		}

		ApiClient client = TestFixture.client(organizer);
		assertThat(client.post("RequestMeeting", "Data",
				Map.of("recipientId", organizer.getId(), "date", day, "time", "11:00")).errorCode()).isEqualTo("selfMeeting");
		TestFixture.block(w.foodExhibitor(), w.day(), "11:00", 30);
		assertThat(client.post("RequestMeeting", "Data",
				Map.of("recipientId", w.foodExhibitor().getId(), "date", day, "time", "11:00", "durationMinutes", 30)).status()).isEqualTo(409);
		assertThat(client.ok("GetMeetings", "tab", "pending").path("meetings").size()).isEqualTo(1);
		assertThat(TestFixture.client(w.buyer()).post("RequestMeeting", "Data",
				Map.of("recipientId", coordinator.getId(), "date", day, "time", "11:00")).errorCode()).isEqualTo("cannotMeet");
	}

	@Test
	void inviteLink_claimsTheProfile_once() {
		World w = TestFixture.create(0, 12, 2);
		Participant organizer = TestFixture.staff(w, ParticipantType.ORGANIZER, "Ivy Inviter");
		String email = unique("invited", "guest-co.test");
		Participant p = Db.tx(() -> EventSetupService.addPerson(fresh(organizer), new PersonInput("Invited Person", email, "BUYER", "CTO", "Guest Co Test",
				"Israel", "invited-person", null, null, null, null, null, true), "en"));
		String code = p.getInviteCode();
		assertThat(code).isNotBlank();
		assertThat(subjects(email)).anyMatch(s -> s.startsWith("You're invited to"));

		SignedInUser u = Db.tx(() -> AccountService.acceptInvite(code, null, "long-enough-pw", "en"));
		assertThat(u.participantId()).isEqualTo(p.getId());
		Participant claimed = TestFixture.reload(p);
		assertThat(claimed.getAccount()).isNotNull();
		assertThat(claimed.getInviteCode()).isNull();
		assertThatThrownBy(() -> Db.tx(() -> AccountService.acceptInvite(code, null, "another-password", "en"))).isInstanceOf(ApiException.class);
		assertThat(Db.tx(() -> AccountService.signIn(email, "long-enough-pw")).participantId()).isEqualTo(p.getId());
	}

	@Test
	void passwordReset_byEmailLink_worksOnce() {
		long n = System.nanoTime();
		String email = "reset-" + n + "@me-co.test";
		String nobody = "nobody-" + n + "@me-co.test";
		Db.tx(() -> AccountService.signUp(email, "old-password-1", "Reset Me", "en"));
		Db.tx(() -> AccountService.forgotPassword(email.toUpperCase(), "en"));
		Db.tx(() -> AccountService.forgotPassword(nobody, "en")); // no account: silently nothing
		assertThat(subjects(nobody)).isEmpty();
		String body = Db.tx(() -> Daos.emails.byToAddress(email, 10).stream().filter(m -> m.getSubject().startsWith("Reset")).findFirst().orElseThrow()
				.getBody());
		String token = body.replaceAll("(?s).*reset\\.html\\?token=([A-Za-z0-9_-]+).*", "$1");

		Db.tx(() -> AccountService.resetPassword(token, "new-password-2"));
		assertThat(Db.tx(() -> AccountService.signIn(email, "new-password-2")).email()).isEqualTo(email);
		assertThatThrownBy(() -> Db.tx(() -> AccountService.signIn(email, "old-password-1"))).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> Db.tx(() -> AccountService.resetPassword(token, "third-password"))).isInstanceOf(ApiException.class).extracting("code")
				.isEqualTo("linkExpired");
	}

	@Test
	void csvImport_createsUpdates_andReportsBadLines() {
		World w = TestFixture.create(0, 12, 2);
		Participant organizer = TestFixture.staff(w, ParticipantType.ORGANIZER, "Ira Importer");
		long n = System.nanoTime();
		String dana = "dana-" + n + "@csv-co.test";
		String csv = "Name;Email;Company;Type;Sectors\n"
				+ "\"Levi, Dana\";" + dana + ";CSV Foods;buyer;Food\n"
				+ "Rita X;rita-" + n + "@csv-co.test;Robots CSV;exhibitor;Automation\n"
				+ "Bad Row;bad-" + n + "@csv-co.test;Bad Co;astronaut;\n";
		ImportResult r = Db.tx(() -> EventSetupService.importCsv(fresh(organizer), csv, false, "en"));
		assertThat(r.created()).isEqualTo(2);
		assertThat(r.errors()).hasSize(1);
		assertThat(r.errors().get(0).get("line")).isEqualTo(4);

		ImportResult again = Db.tx(() -> EventSetupService.importCsv(fresh(organizer), "name,email,company,title\nDana Levi," + dana
				+ ",CSV Foods,Head of Buying\n", false, "en"));
		assertThat(again.updated()).isEqualTo(1);
		Participant p = Db.tx(() -> Daos.participants.byEventAndEmailIgnoreCase(w.event().getId(), dana).get(0));
		assertThat(p.getTitle()).isEqualTo("Head of Buying");
		assertThat(p.getType()).isEqualTo(ParticipantType.BUYER);
		assertThat(p.getInviteCode()).isNotBlank();
	}
}
