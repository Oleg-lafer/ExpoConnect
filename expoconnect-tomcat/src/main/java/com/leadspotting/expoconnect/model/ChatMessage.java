package com.leadspotting.expoconnect.model;

import java.time.Instant;


/** One chat message. People can report abuse; event staff review reports and can hide a message (spec 10.3). */
public class ChatMessage implements com.leadspotting.expoconnect.db.Entity {

	private Long id;
	private Conversation conversation;
	private Participant sender;
	private String body;
	private Instant sentAt;
	private Participant reportedBy;
	private String reportReason;
	private Instant reportedAt;
	/** Staff looked at the report (dismissed or hid the message). */
	private Boolean reviewed;
	/** Hidden by event staff: shown as "removed by the event team". */
	private Boolean hidden;

	public ChatMessage() {
	}

	public ChatMessage(Conversation conversation, Participant sender, String body, Instant sentAt) {
		this.conversation = conversation;
		this.sender = sender;
		this.body = body;
		this.sentAt = sentAt;
	}

	public Long getId() { return id; }
	public Conversation getConversation() { return conversation; }
	public Participant getSender() { return sender; }
	public String getBody() { return body; }
	public void setBody(String body) { this.body = body; }
	public Instant getSentAt() { return sentAt; }
	public Participant getReportedBy() { return reportedBy; }
	public String getReportReason() { return reportReason; }
	public Instant getReportedAt() { return reportedAt; }
	public void report(Participant by, String reason, Instant at) {
		this.reportedBy = by;
		this.reportReason = reason;
		this.reportedAt = at;
		this.reviewed = false;
	}
	public boolean isReviewed() { return Boolean.TRUE.equals(reviewed); }
	public void setReviewed(boolean v) { this.reviewed = v; }
	public boolean isHidden() { return Boolean.TRUE.equals(hidden); }
	public void setHidden(boolean v) { this.hidden = v; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setConversation(Conversation conversation) { this.conversation = conversation; }
	public void setSender(Participant sender) { this.sender = sender; }
	public void setSentAt(Instant sentAt) { this.sentAt = sentAt; }
	public void setReportedBy(Participant reportedBy) { this.reportedBy = reportedBy; }
	public void setReportReason(String reportReason) { this.reportReason = reportReason; }
	public void setReportedAt(Instant reportedAt) { this.reportedAt = reportedAt; }
}
