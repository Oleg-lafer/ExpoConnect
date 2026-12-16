package com.leadspotting.expoconnect.web;

import java.io.IOException;

import com.leadspotting.expoconnect.commands.AdminCommands;
import com.leadspotting.expoconnect.commands.AuditCommands;
import com.leadspotting.expoconnect.commands.AuthCommands;
import com.leadspotting.expoconnect.commands.CalendarCommands;
import com.leadspotting.expoconnect.commands.ChatCommands;
import com.leadspotting.expoconnect.commands.CompanyCommands;
import com.leadspotting.expoconnect.commands.DiscoverCommands;
import com.leadspotting.expoconnect.commands.EventSetupCommands;
import com.leadspotting.expoconnect.commands.GoogleCommands;
import com.leadspotting.expoconnect.commands.HomeCommands;
import com.leadspotting.expoconnect.commands.LeadCommands;
import com.leadspotting.expoconnect.commands.MeetingCommands;
import com.leadspotting.expoconnect.commands.PackageCommands;
import com.leadspotting.expoconnect.commands.ProfileCommands;
import com.leadspotting.expoconnect.commands.SessionCommands;
import com.leadspotting.expoconnect.commands.SettingsCommands;
import com.leadspotting.expoconnect.commands.SuperAdminCommands;
import com.leadspotting.expoconnect.commands.SystemCommands;
import com.leadspotting.expoconnect.commands.VenueCommands;
import com.leadspotting.expoconnect.commands.WebhookCommands;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Runs the command API and the Google callback at their existing URLs. */
public final class ExpoConnectEndpointServlet extends HttpServlet {
	private static final long serialVersionUID = 1L;
	private static final String ALLOWED_METHODS = "GET, HEAD, POST, OPTIONS";

	@Override
	protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
		switch (request.getMethod()) {
			case "GET", "HEAD", "POST" -> runEndpoint(request, response);
			case "OPTIONS" -> response.setHeader("Allow", ALLOWED_METHODS);
			default -> {
				response.setHeader("Allow", ALLOWED_METHODS);
				response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
			}
		}
	}

	private void runEndpoint(HttpServletRequest request, HttpServletResponse response) throws IOException {
		Api api = Api.of(request, response);
		if ("/google-callback.jsp".equals(request.getServletPath())) {
			response.setContentType("text/html; charset=UTF-8");
			api.command("GoogleCallback", Role.ANYONE, GoogleCommands::callback, Api.GET, Api.NO_TRANSACTION)
					.run("GoogleCallback");
			return;
		}

		response.setContentType("application/json; charset=UTF-8");
		registerCommands(api).run();
	}

	private static Api registerCommands(Api api) {
		return api
				// ---------------------------------------------------------------- signing in and out
				.command("GetAuthOptions",  Role.ANYONE,    AuthCommands::options,     Api.GET)
				.command("GetDemoUsers",    Role.ANYONE,    AuthCommands::demoUsers,   Api.GET)
				.command("DemoSignIn",      Role.ANYONE,    AuthCommands::demoSignIn)
				.command("SignIn",          Role.ANYONE,    AuthCommands::signIn)
				.command("SignOut",         Role.ANYONE,    AuthCommands::signOut)
				.command("SwitchEvent",     Role.SIGNED_IN, AuthCommands::switchEvent, Api.ALLOW_REJECTED)
				.command("VerifyTwoFactor", Role.ANYONE,    AuthCommands::verifyTwoFactor)

				// ---------------------------------------------------------------- sign-up, registration, invites, passwords
				.command("SignUp",          Role.ANYONE,    AuthCommands::signUp)
				.command("JoinEvent",       Role.ANYONE,    AuthCommands::join)
				.command("Register",        Role.SIGNED_IN, AuthCommands::register,       Api.ALLOW_REJECTED)
				.command("GetInvite",       Role.ANYONE,    AuthCommands::invite)
				.command("AcceptInvite",    Role.ANYONE,    AuthCommands::acceptInvite)
				.command("ForgotPassword",  Role.ANYONE,    AuthCommands::forgotPassword)
				.command("ResetPassword",   Role.ANYONE,    AuthCommands::resetPassword)
				.command("VerifyEmail",     Role.ANYONE,    AuthCommands::verifyEmail,    Api.GET)

				// ---------------------------------------------------------------- Google sign-in and calendar (Google returns to google-callback.jsp)
				.command("SignInWithGoogle",         Role.ANYONE,      GoogleCommands::signIn,     Api.GET)
				.command("ConnectGoogleCalendar",    Role.ANYONE,      GoogleCommands::connect,    Api.GET)
				.command("GetGoogleStatus",          Role.PARTICIPANT, GoogleCommands::status)
				.command("DisconnectGoogleCalendar", Role.PARTICIPANT, GoogleCommands::disconnect)

				// ---------------------------------------------------------------- me
				.command("GetMe",           Role.SIGNED_IN,   SessionCommands::me,          Api.ALLOW_REJECTED)
				.command("SetLinkedin",     Role.PARTICIPANT, SessionCommands::setLinkedin)

				// ---------------------------------------------------------------- my settings, security, privacy
				.command("GetSettings",              Role.SIGNED_IN,   SettingsCommands::settings,     Api.ALLOW_REJECTED)
				.command("SaveNotificationSettings", Role.PARTICIPANT, SettingsCommands::savePrefs)
				.command("GetPushKey",               Role.SIGNED_IN,   SettingsCommands::pushKey)
				.command("SubscribePush",            Role.PARTICIPANT, SettingsCommands::subscribe)
				.command("UnsubscribePush",          Role.PARTICIPANT, SettingsCommands::unsubscribe)
				.command("TestPush",                 Role.PARTICIPANT, SettingsCommands::testPush,     Api.NO_TRANSACTION)
				.command("RotateCalendarFeed",       Role.PARTICIPANT, SettingsCommands::rotateFeed)
				.command("GetCalendarFeed",          Role.ANYONE,      SettingsCommands::calendarFeed, Api.GET)
				.command("SetUpTwoFactor",           Role.SIGNED_IN,   SettingsCommands::setup2fa,     Api.ALLOW_REJECTED)
				.command("EnableTwoFactor",          Role.SIGNED_IN,   SettingsCommands::enable2fa,    Api.ALLOW_REJECTED)
				.command("DisableTwoFactor",         Role.SIGNED_IN,   SettingsCommands::disable2fa,   Api.ALLOW_REJECTED)
				.command("ChangePassword",           Role.SIGNED_IN,   SettingsCommands::password,     Api.ALLOW_REJECTED)
				.command("ExportMyData",             Role.SIGNED_IN,   SettingsCommands::export,       Api.ALLOW_REJECTED)
				.command("DeleteMyAccount",          Role.SIGNED_IN,   SettingsCommands::delete,       Api.ALLOW_REJECTED)
				.command("SaveConsent",              Role.SIGNED_IN,   SettingsCommands::consent,      Api.ALLOW_REJECTED)

				// ---------------------------------------------------------------- home page and notifications
				.command("GetDashboard",             Role.PARTICIPANT, HomeCommands::dashboard)
				.command("GetNotifications",         Role.PARTICIPANT, HomeCommands::notifications)
				.command("MarkAllNotificationsRead", Role.PARTICIPANT, HomeCommands::readAll)
				.command("MarkNotificationRead",     Role.PARTICIPANT, HomeCommands::read)
				.command("GetOutbox",                Role.SUPER_ADMIN, HomeCommands::outbox,  Api.ALLOW_REJECTED)

				// ---------------------------------------------------------------- meetings
				.command("RequestMeeting",       Role.PARTICIPANT, MeetingCommands::request)
				.command("AcceptMeetingRequest", Role.PARTICIPANT, MeetingCommands::accept)
				.command("DeclineMeetingRequest",Role.PARTICIPANT, MeetingCommands::decline)
				.command("RescheduleMeeting",    Role.PARTICIPANT, MeetingCommands::reschedule)
				.command("CancelMeeting",        Role.PARTICIPANT, MeetingCommands::cancel)
				.command("CheckInMeeting",       Role.PARTICIPANT, MeetingCommands::checkIn)
				.command("CheckInAtTable",       Role.PARTICIPANT, MeetingCommands::checkInAtTable)
				.command("AddMeetingGuest",      Role.PARTICIPANT, MeetingCommands::addGuest)
				.command("RemoveMeetingGuest",   Role.PARTICIPANT, MeetingCommands::removeGuest)
				.command("GetMeetings",          Role.PARTICIPANT, MeetingCommands::list)
				.command("GetMeeting",           Role.PARTICIPANT, MeetingCommands::get)
				.command("GetMeetingIcs",        Role.PARTICIPANT, MeetingCommands::ics)

				// ---------------------------------------------------------------- calendar and availability
				.command("GetCalendar",             Role.PARTICIPANT, CalendarCommands::calendar)
				.command("GetAvailability",         Role.PARTICIPANT, CalendarCommands::availability)
				.command("GetAvailabilityAt",       Role.PARTICIPANT, CalendarCommands::freeAt)
				.command("GetAvailabilityRules",    Role.PARTICIPANT, CalendarCommands::rules)
				.command("SaveAvailabilityRules",   Role.PARTICIPANT, CalendarCommands::saveRules)
				.command("GetBlocks",               Role.PARTICIPANT, CalendarCommands::blocks)
				.command("AddBlock",                Role.PARTICIPANT, CalendarCommands::addBlock)
				.command("DeleteBlock",             Role.PARTICIPANT, CalendarCommands::deleteBlock)

				// ---------------------------------------------------------------- discover people
				.command("GetEvents",          Role.PARTICIPANT, DiscoverCommands::events)
				.command("GetEvent",           Role.PARTICIPANT, DiscoverCommands::event)
				.command("GetParticipants",    Role.PARTICIPANT, DiscoverCommands::search)
				.command("GetMatches",         Role.PARTICIPANT, DiscoverCommands::matches)
				.command("GetFacets",          Role.PARTICIPANT, DiscoverCommands::facets)
				.command("GetSuggestions",     Role.PARTICIPANT, DiscoverCommands::suggest)
				.command("SetMark",            Role.PARTICIPANT, DiscoverCommands::mark)
				.command("RemoveMark",         Role.PARTICIPANT, DiscoverCommands::unmark)
				.command("GetSavedSearches",   Role.PARTICIPANT, DiscoverCommands::savedSearches)
				.command("SaveSearch",         Role.PARTICIPANT, DiscoverCommands::saveSearch)
				.command("DeleteSavedSearch",  Role.PARTICIPANT, DiscoverCommands::deleteSearch)
				.command("GetParticipant",     Role.PARTICIPANT, DiscoverCommands::participant)
				.command("GetSalesBrief",      Role.PARTICIPANT, DiscoverCommands::salesBrief, Api.NO_TRANSACTION)

				// ---------------------------------------------------------------- my profile and company
				.command("SaveProfile",           Role.PARTICIPANT, ProfileCommands::saveProfile)
				.command("SaveCompany",           Role.PARTICIPANT, ProfileCommands::saveCompany)
				.command("UploadCompanyLogo",     Role.PARTICIPANT, ProfileCommands::uploadLogo)
				.command("RemoveCompanyLogo",     Role.PARTICIPANT, ProfileCommands::removeLogo)
				.command("GetCompany",            Role.PARTICIPANT, CompanyCommands::team)
				.command("InviteColleague",       Role.PARTICIPANT, CompanyCommands::invite)
				.command("SetCompanyAdmin",       Role.PARTICIPANT, CompanyCommands::setAdmin)
				.command("RemoveColleague",       Role.PARTICIPANT, CompanyCommands::remove)
				.command("GetCompanyMeetings",    Role.PARTICIPANT, CompanyCommands::meetings)
				.command("GetMyStats",            Role.PARTICIPANT, CompanyCommands::myStats)
				.command("GetCompanyStats",       Role.PARTICIPANT, CompanyCommands::companyStats)
				.command("ExportCompanyMeetings", Role.PARTICIPANT, CompanyCommands::exportMeetings)

				// ---------------------------------------------------------------- chat
				.command("GetConversations",      Role.PARTICIPANT, ChatCommands::conversations)
				.command("GetChatUnread",         Role.PARTICIPANT, ChatCommands::unread)
				.command("GetConversation",       Role.PARTICIPANT, ChatCommands::thread)
				.command("SendChatMessage",       Role.PARTICIPANT, ChatCommands::send)
				.command("BlockChat",             Role.PARTICIPANT, ChatCommands::block)
				.command("ReportChatMessage",     Role.PARTICIPANT, ChatCommands::report)
				.command("GetChatReports",        Role.STAFF,       ChatCommands::reports)
				.command("ReviewChatReport",      Role.STAFF,       ChatCommands::review)

				// ---------------------------------------------------------------- meeting notes and leads
				.command("GetMeetingNote",        Role.PARTICIPANT, LeadCommands::note)
				.command("SaveMeetingNote",       Role.PARTICIPANT, LeadCommands::saveNote)
				.command("GetLeads",              Role.PARTICIPANT, LeadCommands::list)
				.command("UpdateLead",            Role.PARTICIPANT, LeadCommands::update)
				.command("ExportLeads",           Role.PARTICIPANT, LeadCommands::export)

				// ---------------------------------------------------------------- packages (participant side)
				.command("GetPackages",           Role.PARTICIPANT, PackageCommands::list)
				.command("ChoosePackage",         Role.PARTICIPANT, PackageCommands::choose)

				// ---------------------------------------------------------------- venue, images, QR codes
				.command("GetLogo",               Role.ANYONE,      VenueCommands::companyLogo,  Api.GET)
				.command("GetEventLogo",          Role.ANYONE,      VenueCommands::eventLogo,    Api.GET)
				.command("GetVenueMap",           Role.ANYONE,      VenueCommands::map,          Api.GET)
				.command("GetVenue",              Role.PARTICIPANT, VenueCommands::venue)
				.command("UploadEventLogo",       Role.ORGANIZER,   VenueCommands::uploadLogo)
				.command("RemoveEventLogo",       Role.ORGANIZER,   VenueCommands::removeLogo)
				.command("UploadVenueMap",        Role.ORGANIZER,   VenueCommands::uploadMap)
				.command("RemoveVenueMap",        Role.ORGANIZER,   VenueCommands::removeMap)
				.command("SaveVenuePins",         Role.ORGANIZER,   VenueCommands::pins)
				.command("GetTableQrCodes",       Role.STAFF,       VenueCommands::qr)
				.command("RotateTableQrCode",     Role.ORGANIZER,   VenueCommands::rotate)

				// ---------------------------------------------------------------- organizer: registrations, dashboard, meetings, exports
				.command("GetRegistrations",      Role.ORGANIZER, AdminCommands::registrations)
				.command("ApproveRegistration",   Role.ORGANIZER, AdminCommands::approve)
				.command("RejectRegistration",    Role.ORGANIZER, AdminCommands::reject)
				.command("GetAdminDashboard",     Role.STAFF,     AdminCommands::report)
				.command("GetInsights",           Role.STAFF,     AdminCommands::insights)
				.command("ExportInsights",        Role.STAFF,     AdminCommands::exportInsights)
				.command("GetEventMeetings",      Role.STAFF,     AdminCommands::meetings)
				.command("GetFreeTables",         Role.STAFF,     AdminCommands::freeTables)
				.command("ReassignTable",         Role.STAFF,     AdminCommands::reassign)
				.command("SetMeetingOutcome",     Role.STAFF,     AdminCommands::outcome)
				.command("GetPairAvailability",   Role.STAFF,     AdminCommands::availability)
				.command("BookMeeting",           Role.STAFF,     AdminCommands::book)
				.command("ExportMeetings",        Role.STAFF,     AdminCommands::exportMeetings)
				.command("ExportParticipants",    Role.STAFF,     AdminCommands::exportParticipants)
				.command("ExportSummary",         Role.STAFF,     AdminCommands::exportSummary)

				// ---------------------------------------------------------------- organizer: event setup, people, arrivals
				.command("GetEventSettings",       Role.ORGANIZER, EventSetupCommands::settings)
				.command("SaveEventSettings",      Role.ORGANIZER, EventSetupCommands::saveSettings)
				.command("GetSectors",             Role.ORGANIZER, EventSetupCommands::sectors)
				.command("AddSector",              Role.ORGANIZER, EventSetupCommands::addSector)
				.command("UpdateSector",           Role.ORGANIZER, EventSetupCommands::updateSector)
				.command("DeleteSector",           Role.ORGANIZER, EventSetupCommands::deleteSector)
				.command("GetTables",              Role.ORGANIZER, EventSetupCommands::tables)
				.command("AddTable",               Role.ORGANIZER, EventSetupCommands::addTable)
				.command("UpdateTable",            Role.ORGANIZER, EventSetupCommands::updateTable)
				.command("DeleteTable",            Role.ORGANIZER, EventSetupCommands::deleteTable)
				.command("GetEventPackages",       Role.ORGANIZER, EventSetupCommands::packages)
				.command("AddPackage",             Role.ORGANIZER, EventSetupCommands::addPackage)
				.command("UpdatePackage",          Role.ORGANIZER, EventSetupCommands::updatePackage)
				.command("DeletePackage",          Role.ORGANIZER, EventSetupCommands::deletePackage)
				.command("GetPeople",              Role.STAFF,     EventSetupCommands::people)
				.command("SearchEventMembers",     Role.ORGANIZER, EventSetupCommands::searchMembers)
				.command("AddEventMembers",        Role.ORGANIZER, EventSetupCommands::addMembers)
				.command("AddPerson",              Role.ORGANIZER, EventSetupCommands::addPerson)
				.command("UpdatePerson",           Role.ORGANIZER, EventSetupCommands::updatePerson)
				.command("DeletePerson",           Role.ORGANIZER, EventSetupCommands::deletePerson)
				.command("InvitePerson",           Role.ORGANIZER, EventSetupCommands::invite)
				.command("ImportParticipants",     Role.ORGANIZER, EventSetupCommands::importCsv)
				.command("GetArrivals",            Role.STAFF,     EventSetupCommands::arrivals)
				.command("MarkArrived",            Role.STAFF,     EventSetupCommands::markArrived)
				.command("UndoArrival",            Role.STAFF,     EventSetupCommands::undoArrival)
				.command("GetEventCompanies",      Role.ORGANIZER, EventSetupCommands::companies)
				.command("UpdateEventCompany",     Role.ORGANIZER, EventSetupCommands::updateCompany)
				.command("UploadEventCompanyLogo", Role.ORGANIZER, EventSetupCommands::companyLogo)

				// ---------------------------------------------------------------- webhooks (organizers and company admins)
				.command("GetWebhooks",          Role.PARTICIPANT, WebhookCommands::list)
				.command("CreateWebhook",        Role.PARTICIPANT, WebhookCommands::create)
				.command("DeleteWebhook",        Role.PARTICIPANT, WebhookCommands::delete)
				.command("TestWebhook",          Role.PARTICIPANT, WebhookCommands::test)
				.command("GetWebhookDeliveries", Role.PARTICIPANT, WebhookCommands::deliveries)
				.command("ReceiveWebhookEcho",   Role.ANYONE,      WebhookCommands::receive)
				.command("GetWebhookEcho",       Role.PARTICIPANT, WebhookCommands::received)

				// ---------------------------------------------------------------- audit trail
				.command("GetAuditLog",    Role.ORGANIZER, AuditCommands::list)
				.command("ExportAuditLog", Role.ORGANIZER, AuditCommands::export)

				// ---------------------------------------------------------------- super-admin: events and the system
				.command("GetMyEvents",     Role.SUPER_ADMIN, SuperAdminCommands::mine,     Api.ALLOW_REJECTED)
				.command("CreateEvent",     Role.SUPER_ADMIN, SuperAdminCommands::create,   Api.ALLOW_REJECTED)
				.command("EnterEvent",      Role.SUPER_ADMIN, SuperAdminCommands::enter,    Api.ALLOW_REJECTED)
				.command("FindEventOrganizerAccount", Role.SUPER_ADMIN, SuperAdminCommands::findOrganizerAccount, Api.ALLOW_REJECTED)
				.command("AssignEventOrganizer",     Role.SUPER_ADMIN, SuperAdminCommands::assignOrganizer,      Api.ALLOW_REJECTED)
				.command("GetSystemStatus", Role.SUPER_ADMIN, SystemCommands::status,       Api.ALLOW_REJECTED)
				.command("CreateBackup",    Role.SUPER_ADMIN, SystemCommands::backup,       Api.ALLOW_REJECTED)
				.command("VerifyBackup",    Role.SUPER_ADMIN, SystemCommands::verifyBackup, Api.ALLOW_REJECTED)
				.command("GetHealth",       Role.ANYONE,      SystemCommands::health,       Api.GET)
				.command("GetMetrics",     Role.ANYONE,      SystemCommands::metrics,      Api.GET);
	}
}
