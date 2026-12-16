package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.time.Clock;
import java.util.List;
import java.util.Map;


import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;

/**
 * Company teams (spec 5.4, US-013): a company admin invites colleagues to the event, makes other admins and
 * removes people; admins see the company's meetings and leads. Everyone sees who is on their team.
 */
public final class CompanyService {

	private CompanyService() {
	}



	public record ColleagueInput(String fullName, String email, String title, Boolean sendInvite) {
	}

	/** My company's people in this event (me included). */
	public static List<Participant> team(Participant me) {
		return Daos.participants.byEventAndOrganization(me.getEvent().getId(), me.getOrganization().getId());
	}

	/**
	 * A company admin adds a colleague: approved right away (the admin vouches for them), same company and role
	 * (an exhibitor's colleague is an exhibitor). They get an invite link to claim the profile.
	 */
	public static Participant invite(Participant admin, ColleagueInput in, String lang) {
		LeadService.requireCompanyAdmin(admin);
		Event e = admin.getEvent();
		Daos.events.lock(e.getId());
		String mail = AccountService.validEmail(in.email());
		if (!Daos.participants.byEventAndEmailIgnoreCase(e.getId(), mail).isEmpty()) {
			throw new ApiException(HttpStatus.CONFLICT, "emailInEvent", Map.of("email", mail));
		}
		Participant p = new Participant();
		p.setEvent(e);
		p.setOrganization(admin.getOrganization());
		p.setFullName(AccountService.required(in.fullName(), 120));
		p.setTitle(AccountService.optional(in.title(), 120));
		p.setEmail(mail);
		p.setType(admin.getType() == ParticipantType.VISITOR ? ParticipantType.VISITOR : admin.getType());
		p.setCountry(admin.getCountry());
		p.setLanguages(admin.getLanguages() == null ? "English" : admin.getLanguages());
		p.getInterests().addAll(admin.getInterests());
		p.setColor(EventSetupService.color(null));
		p.setApproval(ApprovalStatus.APPROVED);
		p.setRegisteredAt(App.now());
		p.setInviteCode(AccountService.newInviteCode());
		p.setLocale(lang);
		Daos.participants.save(p);
		if (in.sendInvite() == null || in.sendInvite()) {
			String eventName = "he".equals(lang) && e.getNameHe() != null ? e.getNameHe() : e.getName();
			Map<String, Object> params = Map.of("name", p.getFullName(), "inviter", admin.getFullName(), "company", admin.getOrganization().getName(),
					"event", eventName, "link", EventSetupService.inviteLink(p));
			EmailService.queue(mail, Messages.get(lang, "mail.colleague.subject", params), Messages.get(lang, "mail.colleague.body", params), e.getId());
		}
		AuditService.log(admin, "company.addColleague", "participant", p.getId(), p.getFullName(), admin.getOrganization().getName());
		return p;
	}

	/** Make a colleague a company admin, or take it away. The company always keeps at least one admin. */
	public static Participant setAdmin(Participant admin, Long id, boolean value) {
		LeadService.requireCompanyAdmin(admin);
		Participant p = colleague(admin, id);
		if (!value && p.isCompanyAdmin() && team(admin).stream().filter(Participant::isCompanyAdmin).count() <= 1) {
			throw new ApiException(HttpStatus.CONFLICT, "lastAdmin");
		}
		p.setCompanyAdmin(value);
		Daos.participants.update(p);
		AuditService.log(admin, value ? "company.makeAdmin" : "company.removeAdmin", "participant", p.getId(), p.getFullName(), null);
		return p;
	}

	/** Take a colleague off the event (only people without meetings; cancel those first). */
	public static void remove(Participant admin, Long id) {
		LeadService.requireCompanyAdmin(admin);
		Participant p = colleague(admin, id);
		if (p.getId().equals(admin.getId())) {
			throw ApiException.badRequest("validation");
		}
		if (Daos.meetings.countForParticipant(p.getId()) > 0) {
			throw new ApiException(HttpStatus.CONFLICT, "hasMeetings", Map.of("name", p.getFullName()));
		}
		AuditService.log(admin, "company.removeColleague", "participant", p.getId(), p.getFullName(), null);
		EventSetupService.removeParticipant(p);
	}

	private static Participant colleague(Participant admin, Long id) {
		Participant p = Daos.participants.get(id).orElseThrow(() -> ApiException.notFound("Participant"));
		if (!p.isColleagueOf(admin)) {
			throw ApiException.notFound("Participant");
		}
		return p;
	}
}
