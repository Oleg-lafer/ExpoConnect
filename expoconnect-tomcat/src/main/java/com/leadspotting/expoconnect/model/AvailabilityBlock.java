package com.leadspotting.expoconnect.model;

import java.time.Instant;


/**
 * A personal block in the calendar (spec: availability_exceptions). BUSY: blocked time, nobody can book it.
 * OPEN: "open to meet" — times the person would like meetings; others see them highlighted when they pick a time,
 * and they count as free even outside the person's usual meeting hours (never outside the event's hours).
 */
public class AvailabilityBlock implements com.leadspotting.expoconnect.db.Entity {

	public static final String BUSY = "BUSY";
	public static final String OPEN = "OPEN";

	private Long id;
	private Participant participant;
	private Instant startAt;
	private Instant endAt;
	private String reason;
	private String kind;

	public AvailabilityBlock() {
	}

	public AvailabilityBlock(Participant participant, Instant startAt, Instant endAt, String reason) {
		this(participant, startAt, endAt, reason, BUSY);
	}

	public AvailabilityBlock(Participant participant, Instant startAt, Instant endAt, String reason, String kind) {
		this.participant = participant;
		this.startAt = startAt;
		this.endAt = endAt;
		this.reason = reason;
		this.kind = kind;
	}

	public Long getId() { return id; }
	public Participant getParticipant() { return participant; }
	public Instant getStartAt() { return startAt; }
	public Instant getEndAt() { return endAt; }
	public String getReason() { return reason; }
	public String getKind() { return OPEN.equals(kind) ? OPEN : BUSY; }
	public boolean isOpen() { return OPEN.equals(kind); }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setParticipant(Participant participant) { this.participant = participant; }
	public void setStartAt(Instant startAt) { this.startAt = startAt; }
	public void setEndAt(Instant endAt) { this.endAt = endAt; }
	public void setReason(String reason) { this.reason = reason; }
	public void setKind(String kind) { this.kind = kind; }
}
