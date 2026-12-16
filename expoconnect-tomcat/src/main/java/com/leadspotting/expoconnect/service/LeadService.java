package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;


import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.model.InterestLevel;
import com.leadspotting.expoconnect.model.LeadStatus;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingNote;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;

/**
 * Meeting results and leads (spec 12): after (or before) a meeting each person keeps a private note — rating,
 * interest, notes, follow-up — which becomes a lead with a status. Visible to the owner, the colleague it is
 * assigned to, and the company's admins; never to the organizer (spec 12.2).
 */
public final class LeadService {

	private LeadService() {
	}


	private static final Set<MeetingStatus> NOTABLE = EnumSet.of(MeetingStatus.CONFIRMED, MeetingStatus.CHECKED_IN, MeetingStatus.COMPLETED,
			MeetingStatus.NO_SHOW, MeetingStatus.RESCHEDULE_PROPOSED);


	/**
	 * Fields of a note. Null = leave as is (an empty string clears a text, 0 clears the rating). {@code assigneeId} is a colleague
	 * who follows the lead up.
	 */
	public record NoteInput(Integer rating, String interest, String notes, String discoveredInterests, String followUp, String followUpDate,
			String leadStatus, Long estimatedValue, String currency, Long assigneeId) {
	}

	/** My note on a meeting I'm in (empty if I haven't written one). */
	public static Optional<MeetingNote> mine(Participant me, Long meetingId) {
		Meeting m = attended(me, meetingId);
		return Daos.notes.byMeetingAndOwner(m.getId(), me.getId());
	}
	public static MeetingNote save(Participant me, Long meetingId, NoteInput in) {
		Meeting m = attended(me, meetingId);
		Instant now = App.now();
		MeetingNote n = Daos.notes.byMeetingAndOwner(m.getId(), me.getId()).orElseGet(() -> new MeetingNote(m, me, now));
		boolean created = n.getId() == null;
		if (in.rating() != null) {
			if (in.rating() != 0 && m.getStartAt().isAfter(now)) {
				throw new ApiException(HttpStatus.CONFLICT, "ratingTooEarly");
			}
			if (in.rating() < 0 || in.rating() > 5) {
				throw ApiException.badRequest("validation");
			}
			n.setRating(in.rating() == 0 ? null : in.rating());
		}
		if (in.notes() != null) {
			n.setNotes(AccountService.optional(in.notes(), 4000));
		}
		if (in.discoveredInterests() != null) {
			n.setDiscoveredInterests(AccountService.optional(in.discoveredInterests(), 1000));
		}
		applyLeadFields(me, n, in);
		n.setUpdatedAt(now);
		MeetingNote saved = Daos.notes.save(n);
		WebhookService.lead(created ? "lead.created" : "lead.updated", saved);
		return saved;
	}

	/** From the leads list: status, follow-up, value and who follows up (owner, assignee or company admin). */
	public static MeetingNote update(Participant me, Long noteId, NoteInput in) {
		MeetingNote n = Daos.notes.get(noteId).filter(x -> canSee(me, x)).orElseThrow(() -> ApiException.notFound("Lead"));
		boolean owner = n.getOwner().getId().equals(me.getId());
		if (owner) {
			return save(me, n.getMeeting().getId(), in);
		}
		applyLeadFields(me, n, new NoteInput(null, in.interest(), null, null, in.followUp(), in.followUpDate(), in.leadStatus(), in.estimatedValue(),
				in.currency(), in.assigneeId()));
		n.setUpdatedAt(App.now());
		Daos.notes.update(n);
		WebhookService.lead("lead.updated", n);
		return n;
	}

	private static void applyLeadFields(Participant me, MeetingNote n, NoteInput in) {
		if (in.interest() != null) {
			n.setInterest(in.interest().isBlank() ? null : parse(InterestLevel.class, in.interest()));
		}
		if (in.followUp() != null) {
			n.setFollowUp(AccountService.optional(in.followUp(), 1000));
		}
		if (in.followUpDate() != null) {
			LocalDate d = null;
			if (!in.followUpDate().isBlank()) {
				try {
					d = LocalDate.parse(in.followUpDate().trim());
				} catch (java.time.format.DateTimeParseException e) {
					throw ApiException.badRequest("invalidDateTime");
				}
			}
			if (d == null || !d.equals(n.getFollowUpDate())) {
				n.setFollowUpReminded(false);
			}
			n.setFollowUpDate(d);
		}
		if (in.leadStatus() != null && !in.leadStatus().isBlank()) {
			n.setLeadStatus(parse(LeadStatus.class, in.leadStatus()));
		}
		if (in.estimatedValue() != null) {
			if (in.estimatedValue() < 0 || in.estimatedValue() > 1_000_000_000_000L) {
				throw ApiException.badRequest("validation");
			}
			n.setEstimatedValue(in.estimatedValue() == 0 ? null : in.estimatedValue());
		}
		if (in.currency() != null) {
			String c = in.currency().trim().toUpperCase(Locale.ROOT);
			if (!c.isEmpty() && !c.matches("[A-Z]{3}")) {
				throw ApiException.badRequest("validation");
			}
			n.setCurrency(c.isEmpty() ? null : c);
		}
		if (in.assigneeId() != null) {
			boolean mayAssign = n.getOwner().getId().equals(me.getId()) || (me.isCompanyAdmin() && me.isColleagueOf(n.getOwner()));
			if (!mayAssign) {
				throw new ApiException(HttpStatus.FORBIDDEN, "notCompanyAdmin");
			}
			Participant a = Daos.participants.get(in.assigneeId()).orElseThrow(() -> ApiException.notFound("Participant"));
			if (!a.isColleagueOf(n.getOwner())) {
				throw ApiException.badRequest("notColleague");
			}
			if (!a.getId().equals(n.getAssignee().getId())) {
				n.setFollowUpReminded(false);
			}
			n.setAssignee(a);
		}
	}

	/** Leads I own or that were assigned to me. */
	public static List<MeetingNote> myLeads(Participant me) {
		return Daos.notes.mine(me.getId()).stream().filter(n -> n.getOwner().getEvent().getId().equals(me.getEvent().getId())).toList();
	}

	/** Every lead of my company in this event (company admins only). */
	public static List<MeetingNote> companyLeads(Participant admin) {
		requireCompanyAdmin(admin);
		return Daos.notes.forCompany(admin.getEvent().getId(), admin.getOrganization().getId());
	}

	public static boolean canSee(Participant me, MeetingNote n) {
		return n.getOwner().getId().equals(me.getId()) || n.getAssignee().getId().equals(me.getId())
				|| (me.isCompanyAdmin() && me.isColleagueOf(n.getOwner()));
	}

	public static boolean isDue(MeetingNote n, LocalDate today) {
		return n.getFollowUpDate() != null && !n.getFollowUpDate().isAfter(today) && n.getLeadStatus().isOpen();
	}

	public static void requireCompanyAdmin(Participant me) {
		if (!me.isCompanyAdmin() || !me.isApproved() || me.getType().isStaff()) {
			throw new ApiException(HttpStatus.FORBIDDEN, "notCompanyAdmin");
		}
	}

	/** A meeting I'm in (a side or a guest who said yes) that was agreed: only then can I keep notes on it. */
	private static Meeting attended(Participant me, Long meetingId) {
		Meeting m = Daos.meetings.get(meetingId).orElseThrow(() -> ApiException.notFound("Meeting"));
		if (!m.attends(me)) {
			throw new ApiException(HttpStatus.FORBIDDEN, "notAttendee");
		}
		if (!NOTABLE.contains(m.getStatus()) || (m.getStatus() == MeetingStatus.RESCHEDULE_PROPOSED && !m.isPreviouslyConfirmed())) {
			throw new ApiException(HttpStatus.CONFLICT, "invalidTransition", java.util.Map.of("status", m.getStatus().name()));
		}
		return m;
	}

	private static <E extends Enum<E>> E parse(Class<E> type, String value) {
		try {
			return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("validation");
		}
	}
}
