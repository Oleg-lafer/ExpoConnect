package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingHistory;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;

/** Table meeting_history: every change of a meeting (who, what, when). */
public class MeetingHistoryDao extends Dao<MeetingHistory> {

	MeetingHistoryDao() {
		super(MeetingHistory.class, "expo_MEETING_history");
	}

	@Override
	protected String[] columns() {
		return new String[] { "meeting_id", "actor_id", "action", "from_status", "to_status", "old_start_at", "new_start_at", "note", "`at`" };
	}

	@Override
	protected Object[] values(MeetingHistory h) {
		return new Object[] { id(h.getMeeting()), id(h.getActor()), h.getAction(), h.getFromStatus(), h.getToStatus(), h.getOldStartAt(),
				h.getNewStartAt(), h.getNote(), h.getAt() };
	}

	@Override
	protected MeetingHistory read(Rows r, Map<String, Long> refs) throws SQLException {
		MeetingHistory h = new MeetingHistory();
		refs.put("meeting_id", r.lng("meeting_id"));
		refs.put("actor_id", r.lng("actor_id"));
		h.setAction(r.str("action"));
		h.setFromStatus(r.enumOf(MeetingStatus.class, "from_status"));
		h.setToStatus(r.enumOf(MeetingStatus.class, "to_status"));
		h.setOldStartAt(r.instant("old_start_at"));
		h.setNewStartAt(r.instant("new_start_at"));
		h.setNote(r.str("note"));
		h.setAt(r.instant("at"));
		return h;
	}

	@Override
	protected void link(List<Fresh<MeetingHistory>> fresh) {
		Map<Long, Meeting> meetings = Daos.meetings.byIds(refIds(fresh, "meeting_id"));
		Map<Long, Participant> actors = Daos.participants.byIds(refIds(fresh, "actor_id"));
		for (Fresh<MeetingHistory> f : fresh) {
			f.object().setMeeting(meetings.get(f.ref("meeting_id")));
			f.object().setActor(actors.get(f.ref("actor_id")));
		}
	}

	public List<MeetingHistory> byMeeting(Long meetingId) {
		return select("where meeting_id = ? order by `at`, id", meetingId);
	}
}
