package com.leadspotting.expoconnect.model;

import java.time.Instant;


/** Someone opened another participant's profile (for exhibitor statistics, spec 19.2). At most one per hour per pair. */
public class ProfileView implements com.leadspotting.expoconnect.db.Entity {

	private Long id;
	private Participant viewer;
	private Participant viewed;
	private Instant at;

	public ProfileView() {
	}

	public ProfileView(Participant viewer, Participant viewed, Instant at) {
		this.viewer = viewer;
		this.viewed = viewed;
		this.at = at;
	}

	public Long getId() { return id; }
	public Participant getViewer() { return viewer; }
	public Participant getViewed() { return viewed; }
	public Instant getAt() { return at; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setViewer(Participant viewer) { this.viewer = viewer; }
	public void setViewed(Participant viewed) { this.viewed = viewed; }
	public void setAt(Instant at) { this.at = at; }
}
