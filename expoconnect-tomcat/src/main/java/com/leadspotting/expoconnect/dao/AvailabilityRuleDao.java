package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.AvailabilityRule;
import com.leadspotting.expoconnect.model.Participant;

/** Table availability_rule: a person's meeting hours for one event day (or a day off). */
public class AvailabilityRuleDao extends Dao<AvailabilityRule> {

	AvailabilityRuleDao() {
		super(AvailabilityRule.class, "expo_MEETING_availability_rule");
	}

	@Override
	protected String[] columns() {
		return new String[] { "participant_id", "event_day", "start_time", "end_time", "available" };
	}

	@Override
	protected Object[] values(AvailabilityRule r) {
		return new Object[] { id(r.getParticipant()), r.getEventDay(), r.getStartTime(), r.getEndTime(), r.isAvailable() };
	}

	@Override
	protected AvailabilityRule read(Rows r, Map<String, Long> refs) throws SQLException {
		AvailabilityRule a = new AvailabilityRule();
		refs.put("participant_id", r.lng("participant_id"));
		a.setEventDay(r.date("event_day"));
		a.setStartTime(r.time("start_time"));
		a.setEndTime(r.time("end_time"));
		a.setAvailable(r.flag("available"));
		return a;
	}

	@Override
	protected void link(List<Fresh<AvailabilityRule>> fresh) {
		Map<Long, Participant> ps = Daos.participants.byIds(refIds(fresh, "participant_id"));
		for (Fresh<AvailabilityRule> f : fresh) {
			f.object().setParticipant(ps.get(f.ref("participant_id")));
		}
	}

	public List<AvailabilityRule> byParticipant(Long participantId) {
		return select("where participant_id = ? order by event_day, id", participantId);
	}

	public Optional<AvailabilityRule> byParticipantAndDay(Long participantId, LocalDate day) {
		return selectFirst("where participant_id = ? and event_day = ?", participantId, day);
	}
}
