package com.leadspotting.expoconnect.commands;

import java.util.Map;

import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.ProfileService;
import com.leadspotting.expoconnect.web.Call;

/** Participants edit their own profile and their company's profile (logo, products, booth…). */
public final class ProfileCommands {


	private ProfileCommands() {
	}

	public record LogoInput(String dataUrl) {
	}

	/**
	 * SaveProfile, Data {fullName, title, type, country, languages, businessNeed, linkedinUsername, interestIds}: my own
	 * profile. The email can't be changed here (only organizers can).
	 */
	public static Object saveProfile(Call c) {
		Participant me = c.me();
		ProfileService.PersonUpdate body = c.data(ProfileService.PersonUpdate.class);
		ProfileService.PersonUpdate safe = new ProfileService.PersonUpdate(body.fullName(), body.title(), body.type(), null, body.country(),
				body.languages(), body.businessNeed(), body.linkedinUsername(), body.interestIds());
		return ViewMapper.person(ProfileService.updatePerson(me, safe, false), c.lang());
	}

	/**
	 * SaveCompany, Data {name, country, city, website, description, type, employeeRange, booth, categoryIds, targetMarkets,
	 * products}: my company's profile.
	 */
	public static Object saveCompany(Call c) {
		Participant me = c.me();
		ProfileService.CompanyUpdate body = c.data(ProfileService.CompanyUpdate.class);
		return ViewMapper.org(ProfileService.updateCompany(me.getOrganization(), me.getEvent().getId(), body), c.lang());
	}

	/** UploadCompanyLogo, Data {dataUrl}: PNG, JPEG, WebP or SVG as a data URL, up to 512 KB. */
	public static Object uploadLogo(Call c) {
		Organization o = c.me().getOrganization();
		long version = ProfileService.setLogo(o, c.data(LogoInput.class).dataUrl());
		return Map.of("logoUrl", ViewMapper.logoUrl(o.getId(), version));
	}

	/** RemoveCompanyLogo. */
	public static Object removeLogo(Call c) {
		Participant me = c.me();
		ProfileService.removeLogo(me.getOrganization());
		return Map.of("removed", true);
	}
	// the logo image itself: GetLogo in VenueCommands
}
