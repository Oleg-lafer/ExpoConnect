package com.leadspotting.expoconnect.service;

import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.commands.ViewMapper;
import com.leadspotting.expoconnect.web.ErrorDetails;

/**
 * 409: the requested time / place is not possible (or needs confirmation). Carries suggested alternative slots and,
 * when known, the clashes that caused it. The error answer gets "alternatives" (with a "hint" when there are some),
 * "conflicts" and, for "noTable", the "booth" they could meet at instead.
 */
public class ConflictException extends ApiException implements ErrorDetails {

	private final List<SlotSuggestion> alternatives;
	private final List<AvailabilityService.Conflict> conflicts;

	public ConflictException(String code, Map<String, Object> params, List<SlotSuggestion> alternatives) {
		this(code, params, alternatives, List.of());
	}

	public ConflictException(String code, Map<String, Object> params, List<SlotSuggestion> alternatives,
			List<AvailabilityService.Conflict> conflicts) {
		super(HttpStatus.CONFLICT, code, params);
		this.alternatives = alternatives;
		this.conflicts = conflicts;
	}

	public List<SlotSuggestion> getAlternatives() {
		return alternatives;
	}

	public List<AvailabilityService.Conflict> getConflicts() {
		return conflicts;
	}

	@Override
	public void addTo(Map<String, Object> error, String lang) {
		error.put("alternatives", alternatives);
		if (!alternatives.isEmpty()) {
			error.put("hint", Messages.get(lang, "conflictHint"));
		}
		if (!conflicts.isEmpty()) {
			error.put("conflicts", conflicts.stream().map(x -> ViewMapper.conflict(x, lang)).toList());
		}
		if (getParams() != null && getParams().get("booth") != null) {
			error.put("booth", getParams().get("booth")); // "noTable": the booth they could meet at instead
		}
	}

	/** A free slot both participants could use instead (event-local date and time). */
	public record SlotSuggestion(String date, String time, String end) {
	}
}
