package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingGuest;
import com.leadspotting.expoconnect.model.Participant;

/** Table meeting_guest: other people invited to join a meeting. */
public class MeetingGuestDao extends Dao<MeetingGuest> {

	MeetingGuestDao() {
		super(MeetingGuest.class, "expo_MEETING_guest");
	}

	@Override
	protected String[] columns() {
		return new String[] { "meeting_id", "participant_id", "added_by_id", "accepted", "invited_at", "answered_at", "checked_in_at" };
	}

	@Override
	protected Object[] values(MeetingGuest g) {
		return new Object[] { id(g.getMeeting()), id(g.getParticipant()), id(g.getAddedBy()), g.isAccepted(), g.getInvitedAt(), g.getAnsweredAt(),
				g.getCheckedInAt() };
	}

	@Override
	protected MeetingGuest read(Rows r, Map<String, Long> refs) throws SQLException {
		MeetingGuest g = new MeetingGuest();
		refs.put("meeting_id", r.lng("meeting_id"));
		refs.put("participant_id", r.lng("participant_id"));
		refs.put("added_by_id", r.lng("added_by_id"));
		g.setAccepted(r.flag("accepted"));
		g.setInvitedAt(r.instant("invited_at"));
		g.setAnsweredAt(r.instant("answered_at"));
		g.setCheckedInAt(r.instant("checked_in_at"));
		return g;
	}

	@Override
	protected void link(List<Fresh<MeetingGuest>> fresh) {
		Map<Long, Meeting> meetings = Daos.meetings.byIds(refIds(fresh, "meeting_id"));
		Set<Long> people = new HashSet<>(refIds(fresh, "participant_id"));
		people.addAll(refIds(fresh, "added_by_id"));
		Map<Long, Participant> ps = Daos.participants.byIds(people);
		for (Fresh<MeetingGuest> f : fresh) {
			f.object().setMeeting(meetings.get(f.ref("meeting_id")));
			f.object().setParticipant(ps.get(f.ref("participant_id")));
			f.object().setAddedBy(ps.get(f.ref("added_by_id")));
		}
	}

	public List<MeetingGuest> byParticipant(Long participantId) {
		return select("where participant_id = ? order by id", participantId);
	}

	public List<MeetingGuest> byMeeting(Long meetingId) {
		return select("where meeting_id = ? order by id", meetingId);
	}

	public List<MeetingGuest> byMeetings(Collection<Long> meetingIds) {
		return meetingIds.isEmpty() ? List.of() : select("where meeting_id in (?) order by id", meetingIds);
	}
}
