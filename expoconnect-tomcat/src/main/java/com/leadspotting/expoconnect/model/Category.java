package com.leadspotting.expoconnect.model;

import com.leadspotting.expoconnect.db.Entity;

/** A sector of an event (what companies do, what people look for). */
public class Category implements Entity {

	private Long id;
	private Event event;
	private String code;
	private String nameEn;
	private String nameHe;
	private String color;

	public Category() {
	}

	public Category(Event event, String code, String nameEn, String nameHe, String color) {
		this.event = event;
		this.code = code;
		this.nameEn = nameEn;
		this.nameHe = nameHe;
		this.color = color;
	}

	public String name(String lang) {
		return "he".equals(lang) ? nameHe : nameEn;
	}

	@Override
	public Long getId() { return id; }
	@Override
	public void setId(Long id) { this.id = id; }
	public Event getEvent() { return event; }
	public void setEvent(Event event) { this.event = event; }
	public String getCode() { return code; }
	public String getNameEn() { return nameEn; }
	public String getNameHe() { return nameHe; }
	public String getColor() { return color; }
	public void setCode(String code) { this.code = code; }
	public void setNameEn(String nameEn) { this.nameEn = nameEn; }
	public void setNameHe(String nameHe) { this.nameHe = nameHe; }
	public void setColor(String color) { this.color = color; }

	/** Same row (categories are compared by id, like the database does). */
	@Override
	public boolean equals(Object o) {
		return o instanceof Category c && id != null && id.equals(c.id);
	}

	@Override
	public int hashCode() {
		return id == null ? System.identityHashCode(this) : id.hashCode();
	}
}
