package com.leadspotting.expoconnect.model;

import java.time.LocalDate;
import java.time.LocalTime;


/** A participant's meeting hours for one event day. No rule for a day = the event's full hours. */
public class AvailabilityRule implements com.leadspotting.expoconnect.db.Entity {

	private Long id;
	private Participant participant;
	private LocalDate eventDay;
	private LocalTime startTime;
	private LocalTime endTime;
	private boolean available = true;

	public AvailabilityRule() {
	}

	public AvailabilityRule(Participant participant, LocalDate eventDay, LocalTime startTime, LocalTime endTime, boolean available) {
		this.participant = participant;
		this.eventDay = eventDay;
		this.startTime = startTime;
		this.endTime = endTime;
		this.available = available;
	}

	public Long getId() { return id; }
	public Participant getParticipant() { return participant; }
	public LocalDate getEventDay() { return eventDay; }
	public LocalTime getStartTime() { return startTime; }
	public void setStartTime(LocalTime startTime) { this.startTime = startTime; }
	public LocalTime getEndTime() { return endTime; }
	public void setEndTime(LocalTime endTime) { this.endTime = endTime; }
	public boolean isAvailable() { return available; }
	public void setAvailable(boolean available) { this.available = available; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setParticipant(Participant participant) { this.participant = participant; }
	public void setEventDay(LocalDate eventDay) { this.eventDay = eventDay; }
}
