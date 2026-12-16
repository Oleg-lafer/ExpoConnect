package com.leadspotting.expoconnect.model;

import java.time.Instant;


/**
 * An extra person in a meeting (spec 7.1 "group meeting"): a colleague or anyone else one of the two sides
 * invited. The guest has to agree (and be free) before the time counts as busy for them. A guest who says no
 * or leaves is removed.
 */
public class MeetingGuest implements com.leadspotting.expoconnect.db.Entity {

	private Long id;
	private Meeting meeting;
	private Participant participant;
	private Participant addedBy;
	private boolean accepted;
	private Instant invitedAt;
	private Instant answeredAt;
	private Instant checkedInAt;

	public MeetingGuest() {
	}

	public MeetingGuest(Meeting meeting, Participant participant, Participant addedBy, Instant invitedAt) {
		this.meeting = meeting;
		this.participant = participant;
		this.addedBy = addedBy;
		this.invitedAt = invitedAt;
	}

	public Long getId() { return id; }
	public Meeting getMeeting() { return meeting; }
	public Participant getParticipant() { return participant; }
	public Participant getAddedBy() { return addedBy; }
	public boolean isAccepted() { return accepted; }
	public void setAccepted(boolean accepted) { this.accepted = accepted; }
	public Instant getInvitedAt() { return invitedAt; }
	public Instant getAnsweredAt() { return answeredAt; }
	public void setAnsweredAt(Instant answeredAt) { this.answeredAt = answeredAt; }
	public Instant getCheckedInAt() { return checkedInAt; }
	public void setCheckedInAt(Instant checkedInAt) { this.checkedInAt = checkedInAt; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setMeeting(Meeting meeting) { this.meeting = meeting; }
	public void setParticipant(Participant participant) { this.participant = participant; }
	public void setAddedBy(Participant addedBy) { this.addedBy = addedBy; }
	public void setInvitedAt(Instant invitedAt) { this.invitedAt = invitedAt; }
}
