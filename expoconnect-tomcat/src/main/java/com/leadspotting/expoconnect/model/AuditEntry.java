package com.leadspotting.expoconnect.model;

import java.time.Instant;


/**
 * One admin or security action (spec 17.1 audit trail): who did what to what, when and from where.
 * Names are copied in, so the entry stays readable after people or records are deleted.
 */
public class AuditEntry implements com.leadspotting.expoconnect.db.Entity {

	private Long id;
	/** The event it happened in (null for account-level actions). */
	private Long eventId;
	private Long actorAccountId;
	private Long actorParticipantId;
	private String actorName;
	/** e.g. "registration.approve", "event.settings", "export.participants". */
	private String action;
	private String targetType;
	private Long targetId;
	private String targetName;
	private String details;
	private String ip;
	private Instant at;

	public AuditEntry() {
	}

	public AuditEntry(Long eventId, Long actorAccountId, Long actorParticipantId, String actorName, String action, String targetType, Long targetId,
			String targetName, String details, String ip, Instant at) {
		this.eventId = eventId;
		this.actorAccountId = actorAccountId;
		this.actorParticipantId = actorParticipantId;
		this.actorName = actorName;
		this.action = action;
		this.targetType = targetType;
		this.targetId = targetId;
		this.targetName = targetName;
		this.details = details;
		this.ip = ip;
		this.at = at;
	}

	public Long getId() { return id; }
	public Long getEventId() { return eventId; }
	public Long getActorAccountId() { return actorAccountId; }
	public Long getActorParticipantId() { return actorParticipantId; }
	public String getActorName() { return actorName; }
	public String getAction() { return action; }
	public String getTargetType() { return targetType; }
	public Long getTargetId() { return targetId; }
	public String getTargetName() { return targetName; }
	public String getDetails() { return details; }
	public String getIp() { return ip; }
	public Instant getAt() { return at; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setEventId(Long eventId) { this.eventId = eventId; }
	public void setActorAccountId(Long actorAccountId) { this.actorAccountId = actorAccountId; }
	public void setActorParticipantId(Long actorParticipantId) { this.actorParticipantId = actorParticipantId; }
	public void setActorName(String actorName) { this.actorName = actorName; }
	public void setAction(String action) { this.action = action; }
	public void setTargetType(String targetType) { this.targetType = targetType; }
	public void setTargetId(Long targetId) { this.targetId = targetId; }
	public void setTargetName(String targetName) { this.targetName = targetName; }
	public void setDetails(String details) { this.details = details; }
	public void setIp(String ip) { this.ip = ip; }
	public void setAt(Instant at) { this.at = at; }
}
