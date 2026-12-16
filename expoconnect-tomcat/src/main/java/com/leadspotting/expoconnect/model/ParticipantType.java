package com.leadspotting.expoconnect.model;

public enum ParticipantType {
	EXHIBITOR, BUYER, VISITOR, INVESTOR, ORGANIZER, COORDINATOR;

	/** Event staff run the event. They can send requests to attendees from their own profile. */
	public boolean isStaff() {
		return this == ORGANIZER || this == COORDINATOR;
	}

	/** Whether this role can be selected as an attendee for a meeting. */
	public boolean canMeet() {
		return !isStaff();
	}
}
