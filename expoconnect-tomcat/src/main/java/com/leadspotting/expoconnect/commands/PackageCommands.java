package com.leadspotting.expoconnect.commands;

import java.util.LinkedHashMap;
import java.util.Map;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipationPackage;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.HttpStatus;
import com.leadspotting.expoconnect.web.Call;

/**
 * Participation packages from the participant's side: the event's packages are suggested right after sign-up, and
 * choosing one ("buying" it) gives its limits at once. Payment itself stays outside the app; the organizer sees in
 * People who bought which package, and when.
 */
public final class PackageCommands {

	private PackageCommands() {
	}

	public record ChooseInput(Long packageId) {
	}

	/** GetPackages: the packages of my event, in the order the organizer listed them; "mine" marks the one I have. */
	public static Object list(Call c) {
		String lang = c.lang();
		Participant me = c.me();
		Long mine = me.getParticipationPackage() == null ? null : me.getParticipationPackage().getId();
		return Daos.packages.byEvent(me.getEvent().getId()).stream().map(p -> view(p, lang, p.getId().equals(mine))).toList();
	}

	/** ChoosePackage, Data {packageId}: choose (buy) a package. It can be changed later; the organizer can also give one in People. */
	public static Object choose(Call c) {
		Participant me = c.me();
		if (me.getType().isStaff()) {
			throw new ApiException(HttpStatus.FORBIDDEN, "organizerOnly");
		}
		Long packageId = c.data(ChooseInput.class).packageId();
		ParticipationPackage p = packageId == null ? null
				: Daos.packages.get(packageId).filter(x -> x.getEvent().getId().equals(me.getEvent().getId()))
						.orElseThrow(() -> ApiException.badRequest("packageNotOffered"));
		if (p == null) {
			throw ApiException.badRequest("packageNotOffered");
		}
		me.setParticipationPackage(p);
		me.setPackageBoughtAt(App.now());
		Daos.participants.update(me);
		AuditService.log(me, "package.bought", "package", p.getId(), p.getName(), (p.getPriceLabel() == null ? "" : p.getPriceLabel() + " · ") + me.getFullName());
		return view(p, c.lang(), true);
	}

	private static Map<String, Object> view(ParticipationPackage p, String lang, boolean mine) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", p.getId());
		m.put("name", p.name(lang));
		m.put("priceLabel", p.getPriceLabel());
		m.put("maxRequests", p.getMaxRequests());
		m.put("maxMeetingsPerDay", p.getMaxMeetingsPerDay());
		m.put("sponsored", p.isSponsored());
		m.put("color", p.getColor());
		m.put("mine", mine);
		return m;
	}
}
