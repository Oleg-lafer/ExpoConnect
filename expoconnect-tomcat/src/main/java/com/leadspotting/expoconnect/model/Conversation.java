package com.leadspotting.expoconnect.model;

import java.time.Instant;


/**
 * A private chat between two people of an event (spec 10.3). {@code a} is always the one with the lower id, so
 * each pair has one conversation. Each side keeps its own "read up to" time and can block the other.
 */
public class Conversation implements com.leadspotting.expoconnect.db.Entity {

	private Long id;
	private Event event;
	private Participant a;
	private Participant b;
	private Instant createdAt;
	private Instant lastMessageAt;
	private String lastPreview;
	private Long lastSenderId;
	private Instant aReadAt;
	private Instant bReadAt;
	private Boolean aBlocked;
	private Boolean bBlocked;
	/** Who wrote first (anti-spam: new conversations per day). */
	private Long startedById;

	public Conversation() {
	}

	public Conversation(Event event, Participant x, Participant y, Instant now) {
		this.event = event;
		this.a = x.getId() < y.getId() ? x : y;
		this.b = x.getId() < y.getId() ? y : x;
		this.createdAt = now;
	}

	public boolean has(Participant p) {
		return a.getId().equals(p.getId()) || b.getId().equals(p.getId());
	}

	public Participant other(Participant me) {
		return a.getId().equals(me.getId()) ? b : a;
	}

	public Instant readAt(Participant me) {
		return a.getId().equals(me.getId()) ? aReadAt : bReadAt;
	}

	public void markRead(Participant me, Instant at) {
		if (a.getId().equals(me.getId())) {
			aReadAt = at;
		} else {
			bReadAt = at;
		}
	}

	/** {@code me} blocked the other person. */
	public boolean blockedBy(Participant me) {
		return Boolean.TRUE.equals(a.getId().equals(me.getId()) ? aBlocked : bBlocked);
	}

	public void setBlockedBy(Participant me, boolean blocked) {
		if (a.getId().equals(me.getId())) {
			aBlocked = blocked;
		} else {
			bBlocked = blocked;
		}
	}

	public boolean isUnreadFor(Participant me) {
		Instant read = readAt(me);
		return lastMessageAt != null && lastSenderId != null && !lastSenderId.equals(me.getId()) && (read == null || read.isBefore(lastMessageAt));
	}

	public Long getId() { return id; }
	public Event getEvent() { return event; }
	public Participant getA() { return a; }
	public Participant getB() { return b; }
	public Instant getCreatedAt() { return createdAt; }
	public Instant getLastMessageAt() { return lastMessageAt; }
	public void setLastMessageAt(Instant lastMessageAt) { this.lastMessageAt = lastMessageAt; }
	public String getLastPreview() { return lastPreview; }
	public void setLastPreview(String lastPreview) { this.lastPreview = lastPreview; }
	public Long getLastSenderId() { return lastSenderId; }
	public void setLastSenderId(Long lastSenderId) { this.lastSenderId = lastSenderId; }
	public Long getStartedById() { return startedById; }
	public void setStartedById(Long startedById) { this.startedById = startedById; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setEvent(Event event) { this.event = event; }
	public void setA(Participant a) { this.a = a; }
	public void setB(Participant b) { this.b = b; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
	public void setAReadAt(Instant aReadAt) { this.aReadAt = aReadAt; }
	public Instant getAReadAt() { return aReadAt; }
	public void setBReadAt(Instant bReadAt) { this.bReadAt = bReadAt; }
	public Instant getBReadAt() { return bReadAt; }
	public void setABlocked(Boolean aBlocked) { this.aBlocked = aBlocked; }
	public Boolean isABlocked() { return aBlocked; }
	public void setBBlocked(Boolean bBlocked) { this.bBlocked = bBlocked; }
	public Boolean isBBlocked() { return bBlocked; }
}
