package com.leadspotting.expoconnect.integration;

import java.util.List;

/**
 * LinkedIn / sales-brief data as returned to the pages. One SalesBrief call per LinkedIn profile
 * returns the person, their company and talking points for a meeting.
 */
public final class SalesBriefModels {

	private SalesBriefModels() {
	}

	/** source: "salesbrief" (live API), "sample" (generated demo data), "notFound" or "error". */
	public record SalesBriefInfo(String source, String linkedinUrl, PersonInfo person, CompanyInfo company, BriefInfo brief) {

		public SalesBriefInfo withoutEmail() {
			if (person == null || person.email() == null) {
				return this;
			}
			PersonInfo p = person;
			return new SalesBriefInfo(source, linkedinUrl, new PersonInfo(p.name(), p.location(), p.summary(), p.imageUrl(), null,
					p.role(), p.tenure(), p.pastExperience(), p.education(), p.seniority()), company, brief);
		}
	}

	public record PersonInfo(String name, String location, String summary, String imageUrl, String email, String role, String tenure,
			String pastExperience, String education, String seniority) {
	}

	public record CompanyInfo(String name, String logoUrl, String linkedinUrl, String description, String industry, String audience,
			String location, String size, String founded, String maturity, String funding, String businessModel, String leadingClients,
			String relatedCompanies, String techStack, String events) {
	}

	public record BriefInfo(List<String> painPoints, String iceBreaker, String talkingPoints, String crossExperience, String commonGrounds,
			String personalPostSummary, List<String> personalPosts, String companyPostSummary, List<String> companyPosts) {
	}
}
