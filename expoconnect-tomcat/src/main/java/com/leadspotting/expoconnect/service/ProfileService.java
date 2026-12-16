package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;


import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.OrgType;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;

/**
 * Editing people and companies, used both by participants (their own profile and company) and by organizers
 * (anyone in their event). Every field is optional in an update: null means "leave as is".
 */
public final class ProfileService {

	private ProfileService() {
	}


	private static final Set<String> LOGO_TYPES = Set.of("image/png", "image/jpeg", "image/webp", "image/svg+xml");
	private static final int MAX_LOGO_BYTES = 512 * 1024;

	public record PersonUpdate(String fullName, String title, String type, String email, String country, String languages, String businessNeed,
			String linkedinUsername, List<Long> interestIds) {
	}

	public record CompanyUpdate(String name, String country, String city, String website, String description, String type, String employeeRange,
			String booth, List<Long> categoryIds, String targetMarkets, String products) {
	}

	/**
	 * @param staffEdit organizers may also change the email and set staff roles (organizer, coordinator)
	 */
	public static Participant updatePerson(Participant p, PersonUpdate u, boolean staffEdit) {
		List<Category> eventCategories = u.interestIds() == null ? List.of() : Daos.categories.byEvent(p.getEvent().getId());
		if (u.fullName() != null) {
			p.setFullName(AccountService.required(u.fullName(), 120));
		}
		if (u.title() != null) {
			p.setTitle(AccountService.optional(u.title(), 120));
		}
		if (u.type() != null && !u.type().isBlank()) {
			ParticipantType t = parseAnyType(u.type());
			if (t.isStaff() && !staffEdit) {
				throw ApiException.badRequest("validation");
			}
			if (!staffEdit && p.getType().isStaff()) {
				throw ApiException.badRequest("validation"); // staff can't turn themselves into attendees
			}
			p.setType(t);
		}
		if (staffEdit && u.email() != null) {
			p.setEmail(u.email().isBlank() ? null : AccountService.validEmail(u.email()));
		}
		if (u.country() != null) {
			p.setCountry(AccountService.optional(u.country(), 80));
		}
		if (u.languages() != null) {
			p.setLanguages(AccountService.optional(u.languages(), 200));
		}
		if (u.businessNeed() != null) {
			p.setBusinessNeed(AccountService.optional(u.businessNeed(), 1000));
		}
		if (u.linkedinUsername() != null) {
			p.setLinkedinUsername(LinkedIn.normalizeUsername(u.linkedinUsername()));
		}
		Daos.participants.update(p);
		if (u.interestIds() != null) {
			p.getInterests().clear();
			p.getInterests().addAll(AccountService.pick(eventCategories, u.interestIds()));
			Daos.participants.saveInterests(p);
		}
		return p;
	}
	public static Organization updateCompany(Organization o, Long eventId, CompanyUpdate u) {
		List<Category> eventCategories = u.categoryIds() == null ? List.of() : Daos.categories.byEvent(eventId);
		if (u.name() != null) {
			o.setName(AccountService.required(u.name(), 120));
		}
		if (u.country() != null) {
			o.setCountry(AccountService.optional(u.country(), 80));
		}
		if (u.city() != null) {
			o.setCity(AccountService.optional(u.city(), 80));
		}
		if (u.website() != null) {
			String w = AccountService.optional(u.website(), 200);
			if (w != null && !w.matches("(?i)^https?://.*")) {
				w = "https://" + w;
			}
			o.setWebsite(w);
		}
		if (u.description() != null) {
			o.setDescription(AccountService.optional(u.description(), 2000));
		}
		if (u.type() != null && !u.type().isBlank()) {
			try {
				o.setType(OrgType.valueOf(u.type().trim().toUpperCase(Locale.ROOT)));
			} catch (IllegalArgumentException e) {
				throw ApiException.badRequest("validation");
			}
		}
		if (u.employeeRange() != null) {
			o.setEmployeeRange(AccountService.optional(u.employeeRange(), 40));
		}
		if (u.booth() != null) {
			o.setBooth(AccountService.optional(u.booth(), 20));
		}
		if (u.categoryIds() != null) {
			// keep sectors of other events (a company can be in several events), replace this event's
			o.getCategories().removeIf(c -> c.getEvent().getId().equals(eventId));
			o.getCategories().addAll(AccountService.pick(eventCategories, u.categoryIds()));
		}
		if (u.targetMarkets() != null) {
			o.setTargetMarkets(AccountService.optional(u.targetMarkets(), 500));
		}
		if (u.products() != null) {
			o.setProducts(AccountService.optional(u.products(), 4000));
		}
		Daos.organizations.update(o);
		if (u.categoryIds() != null) {
			Daos.organizations.saveCategories(o);
		}
		return o;
	}

	/** An uploaded image: bytes and content type. */
	public record Image(byte[] bytes, String contentType) {
	}

	/** Decodes an image data URL ("data:image/png;base64,…"): PNG, JPEG, WebP or SVG up to maxBytes, else 400 errorCode. */
	public static Image decodeImage(String dataUrl, int maxBytes, String errorCode) {
		if (dataUrl == null || !dataUrl.startsWith("data:") || !dataUrl.contains(";base64,")) {
			throw ApiException.badRequest(errorCode);
		}
		String type = dataUrl.substring(5, dataUrl.indexOf(';')).toLowerCase(Locale.ROOT);
		if (!LOGO_TYPES.contains(type)) {
			throw ApiException.badRequest(errorCode);
		}
		byte[] bytes;
		try {
			bytes = Base64.getDecoder().decode(dataUrl.substring(dataUrl.indexOf(";base64,") + 8));
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest(errorCode);
		}
		if (bytes.length == 0 || bytes.length > maxBytes) {
			throw new ApiException(HttpStatus.BAD_REQUEST, errorCode);
		}
		return new Image(bytes, type);
	}

	/** Logo as a data URL ("data:image/png;base64,…"), max 512 KB. */
	public static long setLogo(Organization o, String dataUrl) {
		Image img = decodeImage(dataUrl, MAX_LOGO_BYTES, "logoTooLarge");
		return Daos.organizations.saveLogo(o.getId(), img.bytes(), img.contentType(), App.clock().millis());
	}

	public static void removeLogo(Organization o) {
		Daos.organizations.removeLogo(o.getId());
	}

	public static ParticipantType parseAnyType(String type) {
		try {
			return ParticipantType.valueOf(type.trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException | NullPointerException e) {
			throw ApiException.badRequest("validation");
		}
	}
}
