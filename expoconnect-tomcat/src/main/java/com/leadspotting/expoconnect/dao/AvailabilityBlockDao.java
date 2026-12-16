package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.AvailabilityBlock;
import com.leadspotting.expoconnect.model.Participant;

/** Table availability_block: blocked time (BUSY) and "open to meet" time (OPEN). */
public class AvailabilityBlockDao extends Dao<AvailabilityBlock> {

	AvailabilityBlockDao() {
		super(AvailabilityBlock.class, "expo_MEETING_availability_block");
	}

	@Override
	protected String[] columns() {
		return new String[] { "participant_id", "start_at", "end_at", "reason", "kind" };
	}

	@Override
	protected Object[] values(AvailabilityBlock b) {
		return new Object[] { id(b.getParticipant()), b.getStartAt(), b.getEndAt(), b.getReason(), b.getKind() };
	}

	@Override
	protected AvailabilityBlock read(Rows r, Map<String, Long> refs) throws SQLException {
		AvailabilityBlock b = new AvailabilityBlock();
		refs.put("participant_id", r.lng("participant_id"));
		b.setStartAt(r.instant("start_at"));
		b.setEndAt(r.instant("end_at"));
		b.setReason(r.str("reason"));
		b.setKind(r.str("kind"));
		return b;
	}

	@Override
	protected void link(List<Fresh<AvailabilityBlock>> fresh) {
		Map<Long, Participant> ps = Daos.participants.byIds(refIds(fresh, "participant_id"));
		for (Fresh<AvailabilityBlock> f : fresh) {
			f.object().setParticipant(ps.get(f.ref("participant_id")));
		}
	}

	public List<AvailabilityBlock> overlapping(Long participantId, Instant from, Instant to) {
		return select("where participant_id = ? and start_at < ? and end_at > ? order by start_at, id", participantId, to, from);
	}

	public List<AvailabilityBlock> byParticipant(Long participantId) {
		return select("where participant_id = ? order by start_at, id", participantId);
	}

	/** "Open to meet" times of these people that haven't ended yet. */
	public List<AvailabilityBlock> openUpcoming(Collection<Long> participantIds, Instant now) {
		return participantIds.isEmpty() ? List.of()
				: select("where participant_id in (?) and kind = 'OPEN' and end_at > ? order by start_at, id", participantIds, now);
	}
}
