package com.leadspotting.expoconnect.model;

public enum ParticipantType {
	EXHIBITOR, BUYER, VISITOR, INVESTOR, ORGANIZER, COORDINATOR;

	/** Event staff run the event; they don't take meetings themselves. */
	public boolean isStaff() {
		return this == ORGANIZER || this == COORDINATOR;
	}

	public boolean canMeet() {
		return !isStaff();
	}
}
