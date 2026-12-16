package com.leadspotting.expoconnect.model;

import java.time.Instant;


/** Audit trail of every change to a meeting (spec: meeting_history). */
public class MeetingHistory implements com.leadspotting.expoconnect.db.Entity {

	private Long id;
	private Meeting meeting;
	private Participant actor;
	private String action;
	private MeetingStatus fromStatus;
	private MeetingStatus toStatus;
	private Instant oldStartAt;
	private Instant newStartAt;
	private String note;
	private Instant at;

	public MeetingHistory() {
	}

	public MeetingHistory(Meeting meeting, Participant actor, String action, MeetingStatus fromStatus, MeetingStatus toStatus,
			Instant oldStartAt, Instant newStartAt, String note, Instant at) {
		this.meeting = meeting;
		this.actor = actor;
		this.action = action;
		this.fromStatus = fromStatus;
		this.toStatus = toStatus;
		this.oldStartAt = oldStartAt;
		this.newStartAt = newStartAt;
		this.note = note;
		this.at = at;
	}

	public Long getId() { return id; }
	public Meeting getMeeting() { return meeting; }
	public Participant getActor() { return actor; }
	public String getAction() { return action; }
	public MeetingStatus getFromStatus() { return fromStatus; }
	public MeetingStatus getToStatus() { return toStatus; }
	public Instant getOldStartAt() { return oldStartAt; }
	public Instant getNewStartAt() { return newStartAt; }
	public String getNote() { return note; }
	public Instant getAt() { return at; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setMeeting(Meeting meeting) { this.meeting = meeting; }
	public void setActor(Participant actor) { this.actor = actor; }
	public void setAction(String action) { this.action = action; }
	public void setFromStatus(MeetingStatus fromStatus) { this.fromStatus = fromStatus; }
	public void setToStatus(MeetingStatus toStatus) { this.toStatus = toStatus; }
	public void setOldStartAt(Instant oldStartAt) { this.oldStartAt = oldStartAt; }
	public void setNewStartAt(Instant newStartAt) { this.newStartAt = newStartAt; }
	public void setNote(String note) { this.note = note; }
	public void setAt(Instant at) { this.at = at; }
}
