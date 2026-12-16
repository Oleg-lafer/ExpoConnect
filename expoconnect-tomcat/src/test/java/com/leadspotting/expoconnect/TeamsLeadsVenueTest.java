package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.TestFixture.World;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.LocationPreference;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingNote;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Notification;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AvailabilityService;
import com.leadspotting.expoconnect.service.CompanyService;
import com.leadspotting.expoconnect.service.ConflictException;
import com.leadspotting.expoconnect.service.EventSetupService;
import com.leadspotting.expoconnect.service.EventTime;
import com.leadspotting.expoconnect.service.LeadService;
import com.leadspotting.expoconnect.service.LeadService.NoteInput;
import com.leadspotting.expoconnect.service.SchedulingService;
import com.leadspotting.expoconnect.service.SchedulingService.RequestCommand;

/**
 * Group meetings, "meet the company", the table waitlist, pending holds, leads privacy, QR check-in and company teams,
 * straight on the services (each call in its own transaction, as a command would run it).
 */
class TeamsLeadsVenueTest {

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	/** The participant as stored now (inside a transaction). */
	private static Participant fresh(Participant p) {
		return Daos.participants.find(p.getId());
	}

	private static Meeting request(Participant who, RequestCommand cmd) {
		return Db.tx(() -> SchedulingService.request(fresh(who), cmd, null));
	}

	private static Meeting accept(Participant who, Long meetingId) {
		return Db.tx(() -> SchedulingService.accept(fresh(who), meetingId));
	}

	private static Meeting accept(Participant who, Long meetingId, boolean allowConflict, boolean allowWaitlist, LocationPreference location) {
		return Db.tx(() -> SchedulingService.accept(fresh(who), meetingId, allowConflict, allowWaitlist, location));
	}

	private static Meeting meeting(Long id) {
		return Db.tx(() -> Daos.meetings.find(id));
	}

	private static Meeting agreed(World w, Participant a, Participant b, String time) {
		Meeting m = request(a, new RequestCommand(b.getId(), w.day().toString(), time, 30, "Intro", null, LocationPreference.TABLE));
		return accept(b, m.getId());
	}

	private static Instant at(World w, String time) {
		return EventTime.toInstant(w.event(), w.day().toString(), time);
	}

	private static Optional<AvailabilityService.Problem> check(Participant p, Instant start, Instant end) {
		return Db.tx(() -> AvailabilityService.check(fresh(p), start, end, null));
	}

	private static List<String> types(Participant p) {
		return Db.tx(() -> Daos.notifications.byRecipient(p.getId(), 50).stream().map(Notification::getType).toList());
	}

	private static void companyAdmin(Participant p) {
		Db.tx(() -> {
			Participant x = Daos.participants.find(p.getId());
			x.setCompanyAdmin(true);
			Daos.participants.update(x);
		});
	}

	@Test
	void groupMeeting_guestMustSayYes_beforeTheTimeIsTaken() {
		World w = TestFixture.create(0, 12, 3);
		Meeting m = agreed(w, w.buyer(), w.foodExhibitor(), "10:00");
		Participant rita = w.autoExhibitor();

		Db.tx(() -> SchedulingService.addGuest(fresh(w.buyer()), m.getId(), rita.getId()));
		assertThat(types(rita)).contains("GUEST_INVITED");
		// invited, not yet agreed: Rita is still free at 10:00
		assertThat(check(rita, at(w, "10:00"), at(w, "10:30"))).isEmpty();
		assertThatThrownBy(() -> Db.tx(() -> SchedulingService.addGuest(fresh(w.foodExhibitor()), m.getId(), rita.getId())))
				.isInstanceOf(ApiException.class).extracting("code").isEqualTo("alreadyInMeeting");
		// only the two sides can invite people
		Participant olga = TestFixture.colleague(w, w.foodExhibitor(), "Olga Olive", ParticipantType.EXHIBITOR);
		assertThatThrownBy(() -> Db.tx(() -> SchedulingService.addGuest(fresh(rita), m.getId(), olga.getId()))).isInstanceOf(ApiException.class);

		accept(rita, m.getId());
		assertThat(types(w.buyer())).contains("GUEST_ACCEPTED");
		assertThat(check(rita, at(w, "10:00"), at(w, "10:30"))).isPresent();
		assertThat(Db.tx(() -> Daos.meetings.forParticipant(rita.getId()))).extracting(Meeting::getId).contains(m.getId());

		// she leaves: the meeting stays confirmed for the two sides, and her time is free again
		Db.tx(() -> SchedulingService.cancel(fresh(rita), m.getId(), "Something came up"));
		assertThat(meeting(m.getId()).getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
		assertThat(Db.tx(() -> Daos.guests.byMeeting(m.getId()))).isEmpty();
		assertThat(check(rita, at(w, "10:00"), at(w, "10:30"))).isEmpty();
		assertThat(types(w.buyer())).contains("GUEST_DECLINED");
	}

	@Test
	void meetTheCompany_picksAColleagueWhoIsFree() {
		World w = TestFixture.create(0, 12, 3);
		Participant olga = TestFixture.colleague(w, w.foodExhibitor(), "Olga Olive", ParticipantType.EXHIBITOR);
		TestFixture.block(w.foodExhibitor(), w.day(), "11:00", 60);
		Long orgId = w.foodExhibitor().getOrganization().getId();

		Meeting m = request(w.buyer(), new RequestCommand(null, w.day().toString(), "11:00", 30, "Olive oil", null, LocationPreference.TABLE, orgId));
		assertThat(m.getRecipient().getId()).isEqualTo(olga.getId());
		assertThat(m.isViaCompany()).isTrue();
		assertThat(types(olga)).containsExactly("COMPANY_REQUEST");

		// nobody from the company free at 11:00 any more → 409 with other times
		TestFixture.block(olga, w.day(), "11:30", 30);
		assertThatThrownBy(() -> request(w.autoExhibitor(), new RequestCommand(null, w.day().toString(), "11:30", 30, null, null,
				LocationPreference.TABLE, orgId))).isInstanceOf(ConflictException.class).extracting("code").isEqualTo("companyBusy");
	}

	@Test
	void noFreeTable_offersTheWaitlist_andSeatsItWhenATableFreesUp() {
		World w = TestFixture.create(0, 12, 1); // one table only
		Meeting first = agreed(w, w.buyer(), w.foodExhibitor(), "10:00");
		assertThat(first.getResource()).isNotNull();
		Participant ben = TestFixture.colleague(w, w.buyer(), "Ben Buyer", ParticipantType.BUYER);
		Meeting second = request(ben, new RequestCommand(w.autoExhibitor().getId(), w.day().toString(), "10:00", 30, null, null,
				LocationPreference.TABLE));

		assertThatThrownBy(() -> accept(w.autoExhibitor(), second.getId())).isInstanceOf(ConflictException.class).extracting("code")
				.isEqualTo("noTable");
		Meeting waiting = accept(w.autoExhibitor(), second.getId(), false, true, null);
		assertThat(waiting.getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
		assertThat(waiting.isTableWaitlisted()).isTrue();
		assertThat(waiting.getResource()).isNull();

		// the first meeting is cancelled: its table goes to the waiting one, and they're told where to go
		Db.tx(() -> SchedulingService.cancel(fresh(w.buyer()), first.getId(), "Changed plans"));
		Meeting seated = meeting(second.getId());
		assertThat(seated.isTableWaitlisted()).isFalse();
		assertThat(seated.getResource()).isNotNull();
		assertThat(types(ben)).contains("TABLE_ASSIGNED");
	}

	@Test
	void noFreeTable_suggestsOnlyTimesWithATable_andOffersTheBoothOrOnline() {
		World w = TestFixture.create(0, 12, 1); // one table, taken 09:00–11:00 on the first day
		for (String time : List.of("09:00", "09:30", "10:00", "10:30")) {
			assertThat(agreed(w, w.buyer(), w.foodExhibitor(), time).getResource()).isNotNull();
		}
		Participant ben = TestFixture.colleague(w, w.buyer(), "Ben Buyer", ParticipantType.BUYER);
		Participant rita = w.autoExhibitor();
		Db.tx(() -> {
			Organization o = Daos.organizations.find(rita.getOrganization().getId());
			o.setBooth("B7");
			Daos.organizations.update(o);
		});

		// the request dialog marks the free times when no table is free
		var slots = Db.tx(() -> {
			Event e = Daos.events.find(w.event().getId());
			return SchedulingService.markFullTables(e, w.day(), 30, AvailabilityService.sharedSlots(fresh(ben), fresh(rita), w.day(), 30, null));
		});
		assertThat(slots.stream().filter(s -> s.time().equals("09:00")).findFirst().orElseThrow()).matches(s -> s.free() && s.noTable());
		assertThat(slots.stream().filter(s -> s.time().equals("11:00")).findFirst().orElseThrow()).matches(s -> s.free() && !s.noTable());

		Meeting m = request(ben, new RequestCommand(rita.getId(), w.day().toString(), "10:00", 30, null, null, LocationPreference.TABLE));
		ConflictException noTable = (ConflictException) catchThrowable(() -> accept(rita, m.getId()));
		assertThat(noTable.getCode()).isEqualTo("noTable");
		assertThat(noTable.getParams()).containsEntry("booth", "B7");
		// every suggested time has a free table: none before 11:00 on that day (both people are free from 09:00)
		assertThat(noTable.getAlternatives()).isNotEmpty().allSatisfy(a -> {
			if (a.date().equals(w.day().toString())) {
				assertThat(a.time()).isGreaterThanOrEqualTo("11:00");
			}
		});
		assertThat(noTable.getAlternatives().get(0)).isEqualTo(new ConflictException.SlotSuggestion(w.day().toString(), "11:00", "11:30"));

		// accept at the booth instead: confirmed at once, no table needed
		Meeting atBooth = accept(rita, m.getId(), false, false, LocationPreference.BOOTH);
		assertThat(atBooth.getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
		assertThat(atBooth.getLocationLabel()).isEqualTo("B7");
		assertThat(atBooth.getResource()).isNull();
		assertThat(atBooth.isTableWaitlisted()).isFalse();

		// or online
		Participant bianca = TestFixture.colleague(w, w.buyer(), "Bianca Buyer", ParticipantType.BUYER);
		Participant rolf = TestFixture.colleague(w, rita, "Rolf Robot", ParticipantType.EXHIBITOR);
		Meeting second = request(bianca, new RequestCommand(rolf.getId(), w.day().toString(), "10:00", 30, null, null, LocationPreference.TABLE));
		Meeting online = accept(rolf, second.getId(), false, false, LocationPreference.ONLINE);
		assertThat(online.getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
		assertThat(online.getLocationPreference()).isEqualTo(LocationPreference.ONLINE);
		assertThat(online.getResource()).isNull();

		// a booth only when one of the two companies has one
		Participant fiona = TestFixture.colleague(w, w.foodExhibitor(), "Fiona Olive", ParticipantType.EXHIBITOR);
		Participant bert = TestFixture.colleague(w, w.buyer(), "Bert Buyer", ParticipantType.BUYER);
		Meeting third = request(bert, new RequestCommand(fiona.getId(), w.day().toString(), "10:00", 30, null, null, LocationPreference.TABLE));
		assertThatThrownBy(() -> accept(fiona, third.getId(), false, false, LocationPreference.BOOTH)).isInstanceOf(ApiException.class)
				.extracting("code").isEqualTo("noBooth");
		assertThat(meeting(third.getId()).getStatus()).isEqualTo(MeetingStatus.PENDING);
	}

	@Test
	void pendingRequestHoldsTheTime_onlyWhenTheEventSaysSo() {
		World w = TestFixture.create(0, 12, 3);
		request(w.buyer(), new RequestCommand(w.foodExhibitor().getId(), w.day().toString(), "12:00", 30, null, null, LocationPreference.TABLE));
		// default: a pending request blocks nothing
		assertThat(check(w.foodExhibitor(), at(w, "12:00"), at(w, "12:30"))).isEmpty();

		Db.tx(() -> {
			Event e = Daos.events.find(w.event().getId());
			e.setPendingHoldsTime(true);
			Daos.events.update(e);
		});
		assertThat(check(w.foodExhibitor(), at(w, "12:00"), at(w, "12:30"))).get().extracting("code").isEqualTo("held");
		assertThatThrownBy(() -> request(w.autoExhibitor(), new RequestCommand(w.buyer().getId(), w.day().toString(), "12:00", 30, null, null,
				LocationPreference.TABLE))).isInstanceOf(ConflictException.class).extracting("code").isEqualTo("held");
	}

	@Test
	void notes_arePrivate_ratingWaitsForTheMeeting_andCompanyAdminsSeeTheTeamsLeads() {
		World w = TestFixture.create(0, 12, 3);
		Meeting m = agreed(w, w.buyer(), w.foodExhibitor(), "14:00"); // tomorrow: not started yet
		assertThatThrownBy(() -> Db.tx(() -> LeadService.save(fresh(w.buyer()), m.getId(), new NoteInput(4, null, null, null, null, null, null, null,
				null, null)))).isInstanceOf(ApiException.class).extracting("code").isEqualTo("ratingTooEarly");
		MeetingNote n = Db.tx(() -> LeadService.save(fresh(w.buyer()), m.getId(), new NoteInput(null, "HIGH", "Wants samples", null, "Send price list",
				w.day().toString(), "OPPORTUNITY", 50_000L, "EUR", null)));
		assertThat(n.getAssignee().getId()).isEqualTo(w.buyer().getId());

		// someone outside the meeting can't keep notes on it
		assertThatThrownBy(() -> Db.tx(() -> LeadService.save(fresh(w.autoExhibitor()), m.getId(), new NoteInput(null, null, "x", null, null, null, null,
				null, null, null)))).isInstanceOf(ApiException.class).extracting("code").isEqualTo("notAttendee");

		Participant boss = TestFixture.colleague(w, w.buyer(), "Bo Boss", ParticipantType.BUYER);
		assertThatThrownBy(() -> Db.tx(() -> LeadService.companyLeads(fresh(boss)))).isInstanceOf(ApiException.class).extracting("code")
				.isEqualTo("notCompanyAdmin");
		companyAdmin(boss);
		Participant admin = TestFixture.reload(boss);
		assertThat(Db.tx(() -> LeadService.companyLeads(fresh(admin)))).extracting(MeetingNote::getId).containsExactly(n.getId());
		assertThat(Db.tx(() -> LeadService.canSee(fresh(admin), Daos.notes.find(n.getId())))).isTrue();
		assertThat(Db.tx(() -> LeadService.canSee(fresh(w.foodExhibitor()), Daos.notes.find(n.getId())))).isFalse(); // the other side never sees it

		// the admin hands the follow-up to a colleague; not to someone from another company
		MeetingNote assigned = Db.tx(() -> LeadService.update(fresh(admin), n.getId(), new NoteInput(null, null, null, null, null, null, null, null, null,
				admin.getId())));
		assertThat(assigned.getAssignee().getId()).isEqualTo(admin.getId());
		assertThatThrownBy(() -> Db.tx(() -> LeadService.update(fresh(admin), n.getId(), new NoteInput(null, null, null, null, null, null, null, null, null,
				w.foodExhibitor().getId())))).isInstanceOf(ApiException.class).extracting("code").isEqualTo("notColleague");
	}

	@Test
	void tableQrCode_checksYouIn_onlyAtYourTable() {
		World w = TestFixture.create(0, 12, 2);
		List<MeetingResource> tables = Db.tx(() -> Daos.resources.byEvent(w.event().getId()));
		Long meetingId = Db.tx(() -> {
			for (MeetingResource t : tables) {
				MeetingResource r = Daos.resources.find(t.getId());
				r.setCheckinCode(EventSetupService.newCheckinCode());
				Daos.resources.update(r);
			}
			Meeting m = new Meeting();
			m.setEvent(Daos.events.find(w.event().getId()));
			m.setRequester(fresh(w.buyer()));
			m.setRecipient(fresh(w.foodExhibitor()));
			Instant start = App.now().plus(Duration.ofMinutes(10));
			m.setStartAt(start);
			m.setEndAt(start.plus(Duration.ofMinutes(30)));
			m.setStatus(MeetingStatus.CONFIRMED);
			m.setResource(Daos.resources.find(tables.get(0).getId()));
			m.setCreatedAt(App.now());
			m.setUpdatedAt(App.now());
			return Daos.meetings.save(m).getId();
		});
		String mine = Db.tx(() -> Daos.resources.find(tables.get(0).getId()).getCheckinCode());
		String other = Db.tx(() -> Daos.resources.find(tables.get(1).getId()).getCheckinCode());

		assertThat(Db.tx(() -> SchedulingService.checkInAtTable(fresh(w.foodExhibitor()), other)).result()).isEqualTo("WRONG_TABLE");
		SchedulingService.TableCheckIn r = Db.tx(() -> SchedulingService.checkInAtTable(fresh(w.foodExhibitor()), mine));
		assertThat(r.result()).isEqualTo("CHECKED_IN");
		assertThat(r.meeting().getId()).isEqualTo(meetingId);
		assertThat(Db.tx(() -> SchedulingService.checkInAtTable(fresh(w.foodExhibitor()), mine)).result()).isEqualTo("ALREADY");
		assertThat(Db.tx(() -> SchedulingService.checkInAtTable(fresh(w.autoExhibitor()), mine)).result()).isEqualTo("NO_MEETING");
		assertThatThrownBy(() -> Db.tx(() -> SchedulingService.checkInAtTable(fresh(w.buyer()), "not-a-code"))).isInstanceOf(ApiException.class);
		Meeting after = meeting(meetingId);
		assertThat(after.getRecipientCheckedInAt()).isNotNull();
		assertThat(after.getRequesterCheckedInAt()).isNull();
	}

	@Test
	void companyAdmin_addsColleagues_andTheCompanyKeepsAnAdmin() {
		World w = TestFixture.create(0, 12, 2);
		companyAdmin(w.buyer());
		Participant admin = TestFixture.reload(w.buyer());
		String caraEmail = "cara-" + System.nanoTime() + "@retail-co.test";
		Participant added = Db.tx(() -> CompanyService.invite(fresh(admin), new CompanyService.ColleagueInput("Cara Colleague", caraEmail, "Buyer", true),
				"en"));
		assertThat(added.isColleagueOf(admin)).isTrue();
		assertThat(added.isApproved()).isTrue();
		assertThat(added.getType()).isEqualTo(ParticipantType.BUYER);
		assertThat(added.getInviteCode()).isNotBlank();
		assertThat(Db.tx(() -> CompanyService.team(fresh(admin)))).extracting(Participant::getFullName).contains("Bea Buyer", "Cara Colleague");

		assertThatThrownBy(() -> Db.tx(() -> CompanyService.setAdmin(fresh(admin), admin.getId(), false))).isInstanceOf(ApiException.class)
				.extracting("code").isEqualTo("lastAdmin");
		String xEmail = "x-" + System.nanoTime() + "@olive-co.test";
		assertThatThrownBy(() -> Db.tx(() -> CompanyService.invite(fresh(w.foodExhibitor()), new CompanyService.ColleagueInput("X", xEmail, null, false),
				"en"))).isInstanceOf(ApiException.class).extracting("code").isEqualTo("notCompanyAdmin");
		Db.tx(() -> CompanyService.remove(fresh(admin), added.getId()));
		assertThat(Db.tx(() -> Daos.participants.get(added.getId()))).isEmpty();
	}
}
