package com.leadspotting.expoconnect.model;

import java.time.Instant;


/**
 * Every email the app produces goes through this outbox. A background job sends QUEUED messages
 * when SMTP is configured; otherwise (and for the fictional demo addresses) they are only kept here.
 */
public class EmailMessage implements com.leadspotting.expoconnect.db.Entity {

	public enum Status {
		QUEUED, SENT, NOT_SENT, FAILED
	}

	private Long id;
	private String toAddress;
	private String subject;
	private String body;
	private Status status = Status.QUEUED;
	private String note;
	private int attempts;
	private Instant createdAt;
	private Instant sentAt;
	/** Event this mail belongs to (for the organizer's outbox view). */
	private Long eventId;

	public EmailMessage() {
	}

	public EmailMessage(String toAddress, String subject, String body, Long eventId, Instant createdAt) {
		this.toAddress = toAddress;
		this.subject = subject;
		this.body = body;
		this.eventId = eventId;
		this.createdAt = createdAt;
	}

	public Long getId() { return id; }
	public String getToAddress() { return toAddress; }
	public String getSubject() { return subject; }
	public String getBody() { return body; }
	public Status getStatus() { return status; }
	public void setStatus(Status status) { this.status = status; }
	public String getNote() { return note; }
	public void setNote(String note) { this.note = note == null || note.length() <= 500 ? note : note.substring(0, 500); }
	public int getAttempts() { return attempts; }
	public void setAttempts(int attempts) { this.attempts = attempts; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getSentAt() { return sentAt; }
	public void setSentAt(Instant sentAt) { this.sentAt = sentAt; }
	public Long getEventId() { return eventId; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setToAddress(String toAddress) { this.toAddress = toAddress; }
	public void setSubject(String subject) { this.subject = subject; }
	public void setBody(String body) { this.body = body; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
	public void setEventId(Long eventId) { this.eventId = eventId; }
}
