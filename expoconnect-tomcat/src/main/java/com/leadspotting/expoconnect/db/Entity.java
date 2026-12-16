package com.leadspotting.expoconnect.db;

/** A model object stored in one table row, with an identity "id" column. */
public interface Entity {

	Long getId();

	void setId(Long id);
}
