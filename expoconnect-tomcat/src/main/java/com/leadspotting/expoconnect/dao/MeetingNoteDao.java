package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.InterestLevel;
import com.leadspotting.expoconnect.model.LeadStatus;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingNote;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.security.Crypto;

/** Table meeting_note: a person's private notes, rating and lead on a meeting. The texts are stored encrypted. */
public class MeetingNoteDao extends Dao<MeetingNote> {

	MeetingNoteDao() {
		super(MeetingNote.class, "expo_MEETING_note");
	}

	@Override
	protected String[] columns() {
		return new String[] { "meeting_id", "owner_id", "assignee_id", "rating", "interest", "notes", "discovered_interests", "follow_up",
				"follow_up_date", "follow_up_reminded", "lead_status", "estimated_value", "currency", "created_at", "updated_at" };
	}

	@Override
	protected Object[] values(MeetingNote n) {
		return new Object[] { id(n.getMeeting()), id(n.getOwner()), id(n.getAssignee()), n.getRating(), n.getInterest(), n.getNotes(),
				n.getDiscoveredInterests(), n.getFollowUp(), n.getFollowUpDate(), n.isFollowUpReminded(), n.getLeadStatus(), n.getEstimatedValue(),
				n.getCurrency(), n.getCreatedAt(), n.getUpdatedAt() };
	}

	@Override
	protected Set<String> encrypted() {
		return Set.of("notes", "discovered_interests", "follow_up");
	}

	@Override
	protected MeetingNote read(Rows r, Map<String, Long> refs) throws SQLException {
		MeetingNote n = new MeetingNote();
		refs.put("meeting_id", r.lng("meeting_id"));
		refs.put("owner_id", r.lng("owner_id"));
		refs.put("assignee_id", r.lng("assignee_id"));
		n.setRating(r.integer("rating"));
		n.setInterest(r.enumOf(InterestLevel.class, "interest"));
		n.setNotes(Crypto.decrypt(r.str("notes")));
		n.setDiscoveredInterests(Crypto.decrypt(r.str("discovered_interests")));
		n.setFollowUp(Crypto.decrypt(r.str("follow_up")));
		n.setFollowUpDate(r.date("follow_up_date"));
		n.setFollowUpReminded(r.flag("follow_up_reminded"));
		n.setLeadStatus(r.enumOf(LeadStatus.class, "lead_status"));
		n.setEstimatedValue(r.lng("estimated_value"));
		n.setCurrency(r.str("currency"));
		n.setCreatedAt(r.instant("created_at"));
		n.setUpdatedAt(r.instant("updated_at"));
		return n;
	}

	@Override
	protected void link(List<Fresh<MeetingNote>> fresh) {
		Map<Long, Meeting> meetings = Daos.meetings.byIds(refIds(fresh, "meeting_id"));
		Set<Long> people = new HashSet<>(refIds(fresh, "owner_id"));
		people.addAll(refIds(fresh, "assignee_id"));
		Map<Long, Participant> ps = Daos.participants.byIds(people);
		for (Fresh<MeetingNote> f : fresh) {
			f.object().setMeeting(meetings.get(f.ref("meeting_id")));
			f.object().setOwner(ps.get(f.ref("owner_id")));
			f.object().setAssignee(ps.get(f.ref("assignee_id")));
		}
	}

	public Optional<MeetingNote> byMeetingAndOwner(Long meetingId, Long ownerId) {
		return selectFirst("where meeting_id = ? and owner_id = ?", meetingId, ownerId);
	}

	/** Notes I wrote or leads assigned to me, newest first. */
	public List<MeetingNote> mine(Long participantId) {
		return select("where owner_id = ? or assignee_id = ? order by updated_at desc, id desc", participantId, participantId);
	}

	/** Everyone's notes in one company (company admins see their team's leads). */
	public List<MeetingNote> forCompany(Long eventId, Long organizationId) {
		return query("select n.* from expo_MEETING_note n join expo_DIRECTORY_participant p on p.id = n.owner_id where p.event_id = ? and p.organization_id = ?"
				+ " order by n.updated_at desc, n.id desc", eventId, organizationId);
	}

	public List<MeetingNote> forEvent(Long eventId) {
		return query("select n.* from expo_MEETING_note n join expo_MEETING m on m.id = n.meeting_id where m.event_id = ? order by n.id", eventId);
	}

	public List<MeetingNote> followUpsDue(LocalDate day) {
		return select("where follow_up_date <= ? and (follow_up_reminded is null or follow_up_reminded = false) order by id", day);
	}

	public List<MeetingNote> byMeeting(Long meetingId) {
		return select("where meeting_id = ? order by id", meetingId);
	}

	public int deleteByMeeting(Long meetingId) {
		return Db.update("delete from expo_MEETING_note where meeting_id = ?", meetingId);
	}
}
