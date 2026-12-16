package com.leadspotting.expoconnect.model;

import java.time.Instant;


/** A Discover search someone saved under a name; {@code query} is the URL query string of the filters. */
public class SavedSearch implements com.leadspotting.expoconnect.db.Entity {

	private Long id;
	private Participant owner;
	private String name;
	private String query;
	private Instant createdAt;

	public SavedSearch() {
	}

	public SavedSearch(Participant owner, String name, String query, Instant createdAt) {
		this.owner = owner;
		this.name = name;
		this.query = query;
		this.createdAt = createdAt;
	}

	public Long getId() { return id; }
	public Participant getOwner() { return owner; }
	public String getName() { return name; }
	public String getQuery() { return query; }
	public Instant getCreatedAt() { return createdAt; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setOwner(Participant owner) { this.owner = owner; }
	public void setName(String name) { this.name = name; }
	public void setQuery(String query) { this.query = query; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
