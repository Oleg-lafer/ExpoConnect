package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.TestFixture.World;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.LocationPreference;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingHistory;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AvailabilityService;
import com.leadspotting.expoconnect.service.AvailabilityService.Conflict;
import com.leadspotting.expoconnect.service.AvailabilityService.ConflictLevel;
import com.leadspotting.expoconnect.service.ConflictException;
import com.leadspotting.expoconnect.service.SchedulingService;
import com.leadspotting.expoconnect.service.SchedulingService.RequestCommand;
import com.leadspotting.expoconnect.service.SchedulingService.RescheduleCommand;

/**
 * Meeting requests, accepting, conflicts, limits, tables and rescheduling, straight on the service (each call in its
 * own transaction, as a command would run it).
 */
class SchedulingServiceTest {

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	private static RequestCommand at(World w, Long recipientId, String time) {
		return new RequestCommand(recipientId, w.day().toString(), time, 30, "Intro", null, LocationPreference.TABLE);
	}

	private static Participant fresh(Participant p) {
		return Daos.participants.find(p.getId());
	}

	private static Meeting request(Participant who, RequestCommand cmd, String key) {
		return Db.tx(() -> SchedulingService.request(fresh(who), cmd, key));
	}

	private static Meeting accept(Participant who, Long meetingId) {
		return Db.tx(() -> SchedulingService.accept(fresh(who), meetingId));
	}

	private static Meeting accept(Participant who, Long meetingId, boolean allowConflict) {
		return Db.tx(() -> SchedulingService.accept(fresh(who), meetingId, allowConflict));
	}

	private static Meeting meeting(Long id) {
		return Db.tx(() -> Daos.meetings.find(id));
	}

	private static List<Conflict> conflicts(Long meetingId, Participant viewer) {
		return Db.tx(() -> AvailabilityService.conflictsFor(Daos.meetings.find(meetingId), fresh(viewer)));
	}

	@Test
	void requestThenAccept_confirmsAndAssignsTable() {
		World w = TestFixture.create(0, 12, 2);
		Meeting m = request(w.buyer(), at(w, w.foodExhibitor().getId(), "10:00"), null);
		assertThat(m.getStatus()).isEqualTo(MeetingStatus.PENDING);

		Meeting accepted = accept(w.foodExhibitor(), m.getId());
		assertThat(accepted.getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
		assertThat(accepted.getResource()).isNotNull();
		assertThat(accepted.getResource().getCode()).isEqualTo("T1");
	}

	@Test
	void onlyTheRecipientCanAccept() {
		World w = TestFixture.create(0, 12, 2);
		Meeting m = request(w.buyer(), at(w, w.foodExhibitor().getId(), "10:00"), null);
		assertThatThrownBy(() -> accept(w.buyer(), m.getId())).isInstanceOf(ApiException.class).extracting("code").isEqualTo("notAwaitingYou");
	}

	@Test
	void acceptingAnOverlappingRequest_needsExplicitConfirmation() {
		World w = TestFixture.create(0, 12, 2);
		Meeting first = request(w.buyer(), at(w, w.foodExhibitor().getId(), "10:00"), null);
		Meeting second = request(w.autoExhibitor(), at(w, w.foodExhibitor().getId(), "10:00"), null);
		accept(w.foodExhibitor(), first.getId());

		assertThatThrownBy(() -> accept(w.foodExhibitor(), second.getId())).isInstanceOfSatisfying(ConflictException.class, e -> {
			assertThat(e.getCode()).isEqualTo("conflictConfirm");
			assertThat(e.getConflicts()).extracting(Conflict::code).containsExactly("c.meeting");
			assertThat(e.getConflicts().get(0).meetingId()).isEqualTo(first.getId());
			assertThat(e.getAlternatives()).isNotEmpty();
			assertThat(e.getAlternatives().get(0).time()).isNotEqualTo("10:00");
		});
		assertThat(meeting(second.getId()).getStatus()).isEqualTo(MeetingStatus.PENDING);

		// confirmed by the user: both meetings stay, each on its own table, and the history says so
		Meeting doubleBooked = accept(w.foodExhibitor(), second.getId(), true);
		assertThat(doubleBooked.getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
		assertThat(doubleBooked.getResource().getCode()).isEqualTo("T2");
		assertThat(meeting(first.getId()).getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
		assertThat(Db.tx(() -> Daos.history.byMeeting(second.getId()))).extracting(MeetingHistory::getAction).contains("CONFLICT_ACCEPTED");
		assertThat(conflicts(first.getId(), w.foodExhibitor())).extracting(Conflict::code, Conflict::meetingId)
				.containsExactly(tuple("c.meeting", second.getId()));
	}

	@Test
	void theOtherPersonsConflict_cannotBeOverridden() {
		World w = TestFixture.create(0, 12, 2);
		Meeting request = request(w.buyer(), at(w, w.foodExhibitor().getId(), "10:00"), null);
		// meanwhile the buyer books 10:00 with someone else
		Meeting other = request(w.autoExhibitor(), at(w, w.buyer().getId(), "10:00"), null);
		accept(w.buyer(), other.getId());

		assertThat(conflicts(request.getId(), w.foodExhibitor())).extracting(Conflict::code, Conflict::level)
				.containsExactly(tuple("c.them", ConflictLevel.BLOCK));
		assertThatThrownBy(() -> accept(w.foodExhibitor(), request.getId(), true)).isInstanceOf(ConflictException.class).extracting("code")
				.isEqualTo("busy");
	}

	@Test
	void dailyLimit_cannotBeOverridden() {
		World w = TestFixture.create(0, 1, 2);
		Meeting a = request(w.buyer(), at(w, w.foodExhibitor().getId(), "10:00"), null);
		Meeting b = request(w.autoExhibitor(), at(w, w.foodExhibitor().getId(), "14:00"), null);
		accept(w.foodExhibitor(), a.getId());
		assertThatThrownBy(() -> accept(w.foodExhibitor(), b.getId(), true)).isInstanceOf(ConflictException.class).extracting("code")
				.isEqualTo("c.dailyLimit");
	}

	@Test
	void openRequestsForTheSameTime_areFlaggedAsInfo() {
		World w = TestFixture.create(0, 12, 2);
		Meeting a = request(w.buyer(), at(w, w.foodExhibitor().getId(), "11:00"), null);
		Meeting b = request(w.autoExhibitor(), at(w, w.foodExhibitor().getId(), "11:15"), null);
		assertThat(conflicts(a.getId(), w.foodExhibitor())).extracting(Conflict::code, Conflict::level, Conflict::meetingId)
				.containsExactly(tuple("c.request", ConflictLevel.INFO, b.getId()));
		// accepting one needs no confirmation: a request does not occupy the time yet
		assertThat(accept(w.foodExhibitor(), a.getId()).getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
		assertThat(conflicts(b.getId(), w.foodExhibitor())).extracting(Conflict::code, Conflict::level)
				.containsExactly(tuple("c.meeting", ConflictLevel.CONFIRM));
		// the requester of b sees that the exhibitor is no longer free, as a heads-up
		assertThat(conflicts(b.getId(), w.autoExhibitor())).extracting(Conflict::code, Conflict::level)
				.containsExactly(tuple("c.them", ConflictLevel.INFO));
	}

	@Test
	void blockedTime_isAClashThatCanBeConfirmed() {
		World w = TestFixture.create(0, 12, 2);
		Meeting m = request(w.buyer(), at(w, w.foodExhibitor().getId(), "12:00"), null);
		TestFixture.block(w.foodExhibitor(), w.day(), "12:00", 60);
		assertThatThrownBy(() -> accept(w.foodExhibitor(), m.getId()))
				.isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.getConflicts()).extracting(Conflict::code).containsExactly("c.blocked"));
		assertThat(accept(w.foodExhibitor(), m.getId(), true).getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
	}

	@Test
	void twoParallelAccepts_onlyOneWins() throws Exception {
		World w = TestFixture.create(0, 12, 5);
		Meeting a = request(w.buyer(), at(w, w.foodExhibitor().getId(), "11:00"), null);
		Meeting b = request(w.autoExhibitor(), at(w, w.foodExhibitor().getId(), "11:00"), null);

		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch go = new CountDownLatch(1);
		List<Future<String>> results = new ArrayList<>();
		for (Meeting m : List.of(a, b)) {
			Callable<String> task = () -> {
				go.await();
				try {
					accept(w.foodExhibitor(), m.getId());
					return "ok";
				} catch (ConflictException e) {
					return "conflict";
				}
			};
			results.add(pool.submit(task));
		}
		go.countDown();
		List<String> outcomes = new ArrayList<>();
		for (Future<String> f : results) {
			outcomes.add(f.get());
		}
		pool.shutdown();

		assertThat(outcomes).containsExactlyInAnyOrder("ok", "conflict");
		long confirmed = List.of(a, b).stream().map(m -> meeting(m.getId()).getStatus()).filter(s -> s == MeetingStatus.CONFIRMED).count();
		assertThat(confirmed).isEqualTo(1);
	}

	@Test
	void bufferBetweenMeetings_isEnforced() {
		World w = TestFixture.create(15, 12, 2);
		Meeting m = request(w.buyer(), at(w, w.foodExhibitor().getId(), "10:00"), null);
		accept(w.foodExhibitor(), m.getId());
		// 10:30 is back-to-back, but the event needs 15 minutes between meetings
		assertThatThrownBy(() -> request(w.autoExhibitor(), at(w, w.foodExhibitor().getId(), "10:30"), null)).isInstanceOf(ConflictException.class)
				.extracting("code").isEqualTo("busy");
	}

	@Test
	void dailyLimit_isEnforced() {
		World w = TestFixture.create(0, 1, 2);
		Meeting m = request(w.buyer(), at(w, w.foodExhibitor().getId(), "10:00"), null);
		accept(w.foodExhibitor(), m.getId());
		assertThatThrownBy(() -> request(w.autoExhibitor(), at(w, w.foodExhibitor().getId(), "14:00"), null)).isInstanceOf(ConflictException.class)
				.extracting("code").isEqualTo("dailyLimit");
	}

	@Test
	void blockedTimeAndEventHours_areRespected() {
		World w = TestFixture.create(0, 12, 2);
		TestFixture.block(w.foodExhibitor(), w.day(), "12:00", 60);
		assertThatThrownBy(() -> request(w.buyer(), at(w, w.foodExhibitor().getId(), "12:30"), null)).isInstanceOf(ConflictException.class)
				.extracting("code").isEqualTo("blocked");
		assertThatThrownBy(() -> request(w.buyer(), at(w, w.foodExhibitor().getId(), "18:00"), null)).isInstanceOf(ConflictException.class)
				.extracting("code").isEqualTo("outsideEventHours");
	}

	@Test
	void tableIsReusedOnceFree() {
		World w = TestFixture.create(0, 12, 1);
		Meeting a = request(w.buyer(), at(w, w.foodExhibitor().getId(), "09:00"), null);
		accept(w.foodExhibitor(), a.getId());
		Meeting b = request(w.autoExhibitor(), new RequestCommand(w.buyer().getId(), w.day().toString(), "09:30", 30, null, null, LocationPreference.TABLE),
				null);
		// the only table is free again at 09:30 — fine
		assertThat(accept(w.buyer(), b.getId()).getResource()).isNotNull();
	}

	@Test
	void sameIdempotencyKey_returnsTheSameRequest() {
		World w = TestFixture.create(0, 12, 2);
		String key = "key-" + System.nanoTime();
		Meeting first = request(w.buyer(), at(w, w.foodExhibitor().getId(), "15:00"), key);
		Meeting again = request(w.buyer(), at(w, w.foodExhibitor().getId(), "15:00"), key);
		assertThat(again.getId()).isEqualTo(first.getId());
	}

	@Test
	void rescheduleProposal_declineKeepsOriginal_acceptMoves() {
		World w = TestFixture.create(0, 12, 2);
		Meeting m = request(w.buyer(), at(w, w.foodExhibitor().getId(), "10:00"), null);
		accept(w.foodExhibitor(), m.getId());
		var originalStart = meeting(m.getId()).getStartAt();

		Meeting proposed = Db.tx(() -> SchedulingService.reschedule(fresh(w.buyer()), m.getId(), new RescheduleCommand(w.day().toString(), "13:00", null)));
		assertThat(proposed.getStatus()).isEqualTo(MeetingStatus.RESCHEDULE_PROPOSED);
		assertThat(proposed.awaiting().getId()).isEqualTo(w.foodExhibitor().getId());

		Meeting kept = Db.tx(() -> SchedulingService.decline(fresh(w.foodExhibitor()), m.getId(), "No"));
		assertThat(kept.getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
		assertThat(kept.getStartAt()).isEqualTo(originalStart);

		Db.tx(() -> SchedulingService.reschedule(fresh(w.buyer()), m.getId(), new RescheduleCommand(w.day().toString(), "13:00", null)));
		Meeting moved = accept(w.foodExhibitor(), m.getId());
		assertThat(moved.getStatus()).isEqualTo(MeetingStatus.CONFIRMED);
		assertThat(moved.getStartAt()).isAfter(originalStart);
	}

	@Test
	void cancelledMeeting_cannotBeAccepted() {
		World w = TestFixture.create(0, 12, 2);
		Meeting m = request(w.buyer(), at(w, w.foodExhibitor().getId(), "16:00"), null);
		Db.tx(() -> SchedulingService.cancel(fresh(w.buyer()), m.getId(), "changed plans"));
		assertThatThrownBy(() -> accept(w.foodExhibitor(), m.getId())).isInstanceOf(ApiException.class).extracting("code")
				.isEqualTo("invalidTransition");
	}
}
