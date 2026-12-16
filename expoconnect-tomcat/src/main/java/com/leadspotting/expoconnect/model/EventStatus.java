package com.leadspotting.expoconnect.model;

/** Event lifecycle (spec 4.1). People can register while the event is OPEN or LIVE. */
public enum EventStatus {
	DRAFT, OPEN, LIVE, ENDED, ARCHIVED;

	public boolean registrationOpen() {
		return this == OPEN || this == LIVE;
	}
}
