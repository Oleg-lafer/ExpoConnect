package com.leadspotting.expoconnect.model;

import java.util.EnumSet;
import java.util.Set;

/** Meeting lifecycle, spec section 7.3. */
public enum MeetingStatus {
	PENDING, RESCHEDULE_PROPOSED, CONFIRMED, CHECKED_IN, COMPLETED, DECLINED, CANCELLED, NO_SHOW, EXPIRED;

	/** Statuses whose time slot is really occupied (pending requests are a "soft hold" and do not block). */
	public static final Set<MeetingStatus> OCCUPYING = EnumSet.of(CONFIRMED, RESCHEDULE_PROPOSED, CHECKED_IN, COMPLETED);

	/** Statuses that still need an answer from someone. */
	public static final Set<MeetingStatus> OPEN = EnumSet.of(PENDING, RESCHEDULE_PROPOSED);

	public static final Set<MeetingStatus> FINAL = EnumSet.of(COMPLETED, DECLINED, CANCELLED, NO_SHOW, EXPIRED);

	public boolean isFinal() {
		return FINAL.contains(this);
	}

	/** Legal transitions only; anything else is rejected by the scheduling service. */
	public boolean canMoveTo(MeetingStatus next) {
		return switch (this) {
			case PENDING -> EnumSet.of(CONFIRMED, DECLINED, CANCELLED, EXPIRED, RESCHEDULE_PROPOSED, PENDING).contains(next);
			case RESCHEDULE_PROPOSED -> EnumSet.of(CONFIRMED, DECLINED, CANCELLED, RESCHEDULE_PROPOSED, EXPIRED).contains(next);
			case CONFIRMED -> EnumSet.of(CANCELLED, RESCHEDULE_PROPOSED, CHECKED_IN, NO_SHOW, COMPLETED).contains(next);
			case CHECKED_IN -> EnumSet.of(COMPLETED, CHECKED_IN).contains(next);
			default -> false;
		};
	}
}
