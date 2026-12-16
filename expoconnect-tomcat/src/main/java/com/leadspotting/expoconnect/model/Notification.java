package com.leadspotting.expoconnect.model;

import java.time.Instant;


/**
 * An in-app notification (spec 10). The text is built when it is shown, in the reader's language,
 * from the type and the stored names/times.
 */
public class Notification implements com.leadspotting.expoconnect.db.Entity {

	private Long id;
	private Participant recipient;
	/** e.g. REQUEST_RECEIVED, ACCEPTED, REMINDER_30M (see NotificationService). */
	private String type;
	private Meeting meeting;
	/** Who did it (name), or the other person in the meeting. */
	private String actorName;
	/** Short extra detail: a time ("Wed 18 Nov 10:30"), a table code or a reason. */
	private String detail;
	private Instant createdAt;
	private Instant readAt;

	public Notification() {
	}

	public Notification(Participant recipient, String type, Meeting meeting, String actorName, String detail, Instant createdAt) {
		this.recipient = recipient;
		this.type = type;
		this.meeting = meeting;
		this.actorName = actorName;
		this.detail = detail;
		this.createdAt = createdAt;
	}

	public Long getId() { return id; }
	public Participant getRecipient() { return recipient; }
	public String getType() { return type; }
	public Meeting getMeeting() { return meeting; }
	public String getActorName() { return actorName; }
	public String getDetail() { return detail; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getReadAt() { return readAt; }
	public void setReadAt(Instant readAt) { this.readAt = readAt; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setRecipient(Participant recipient) { this.recipient = recipient; }
	public void setType(String type) { this.type = type; }
	public void setMeeting(Meeting meeting) { this.meeting = meeting; }
	public void setActorName(String actorName) { this.actorName = actorName; }
	public void setDetail(String detail) { this.detail = detail; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
