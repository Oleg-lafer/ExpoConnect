package com.leadspotting.expoconnect.web;

import java.util.Map;

/**
 * An error that adds fields to the error answer besides code and message. A meeting that can't take place at the
 * asked time adds the other times when both people are free ("alternatives"), the clashes and the booth they could
 * meet at instead (see ConflictException).
 */
public interface ErrorDetails {

	void addTo(Map<String, Object> error, String lang);
}
