package com.leadspotting.expoconnect.model;

import java.time.Instant;



/** A participant's private mark on someone in Discover: a favorite, or "not relevant" (hidden from suggestions). */
public class ContactMark implements com.leadspotting.expoconnect.db.Entity {

	public enum Kind {
		FAVORITE, HIDDEN
	}

	private Long id;
	private Participant owner;
	private Participant target;
	private Kind kind;
	private Instant createdAt;

	public ContactMark() {
	}

	public ContactMark(Participant owner, Participant target, Kind kind, Instant createdAt) {
		this.owner = owner;
		this.target = target;
		this.kind = kind;
		this.createdAt = createdAt;
	}

	public Long getId() { return id; }
	public Participant getOwner() { return owner; }
	public Participant getTarget() { return target; }
	public Kind getKind() { return kind; }
	public void setKind(Kind kind) { this.kind = kind; }
	public Instant getCreatedAt() { return createdAt; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setOwner(Participant owner) { this.owner = owner; }
	public void setTarget(Participant target) { this.target = target; }
}
