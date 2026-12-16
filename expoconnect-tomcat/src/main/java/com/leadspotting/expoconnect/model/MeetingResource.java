package com.leadspotting.expoconnect.model;


/** A bookable meeting place: B2B table, room or VIP lounge seat. */
public class MeetingResource implements com.leadspotting.expoconnect.db.Entity {

	private Long id;
	private Event event;
	private String code;
	private String zone;
	private int capacity;
	private ResourceType type;
	/** Secret in the table's QR code: scanning it checks you in to your meeting at this table (spec 11.1). */
	private String checkinCode;
	/** Position on the venue map, in percent of its width / height (null = not placed). */
	private Double mapX;
	private Double mapY;

	public MeetingResource() {
	}

	public MeetingResource(Event event, String code, String zone, int capacity, ResourceType type) {
		this.event = event;
		this.code = code;
		this.zone = zone;
		this.capacity = capacity;
		this.type = type;
	}

	public Long getId() { return id; }
	public Event getEvent() { return event; }
	public String getCode() { return code; }
	public String getZone() { return zone; }
	public int getCapacity() { return capacity; }
	public ResourceType getType() { return type; }
	public void setCode(String code) { this.code = code; }
	public void setZone(String zone) { this.zone = zone; }
	public void setCapacity(int capacity) { this.capacity = capacity; }
	public void setType(ResourceType type) { this.type = type; }
	public String getCheckinCode() { return checkinCode; }
	public void setCheckinCode(String checkinCode) { this.checkinCode = checkinCode; }
	public Double getMapX() { return mapX; }
	public void setMapX(Double mapX) { this.mapX = mapX; }
	public Double getMapY() { return mapY; }
	public void setMapY(Double mapY) { this.mapY = mapY; }

	// ---- added for the data access classes
	public void setId(Long id) { this.id = id; }
	public void setEvent(Event event) { this.event = event; }
}
