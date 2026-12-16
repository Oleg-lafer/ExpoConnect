package com.leadspotting.expoconnect.service;

import java.time.Instant;

/** Half-open time interval [start, end). */
public record Interval(Instant start, Instant end, String kind) {

	public boolean overlaps(Instant from, Instant to) {
		return start.isBefore(to) && end.isAfter(from);
	}
}
