package com.leadspotting.expoconnect.model;

/** Where a business lead from a meeting stands (spec 12.1). */
public enum LeadStatus {
	NEW, IN_PROGRESS, OPPORTUNITY, CLOSED, NOT_RELEVANT;

	public boolean isOpen() {
		return this != CLOSED && this != NOT_RELEVANT;
	}
}
