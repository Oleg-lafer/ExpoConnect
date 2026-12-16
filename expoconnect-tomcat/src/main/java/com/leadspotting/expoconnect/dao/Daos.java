package com.leadspotting.expoconnect.dao;

/** All data access objects (one per table). They keep no state between transactions, so one of each is enough. */
public final class Daos {

	private Daos() {
	}

	public static final EventDao events = new EventDao();
	public static final CategoryDao categories = new CategoryDao();
	public static final OrganizationDao organizations = new OrganizationDao();
	public static final ParticipantDao participants = new ParticipantDao();
	public static final PackageDao packages = new PackageDao();
	public static final AccountDao accounts = new AccountDao();
	public static final AuthTokenDao authTokens = new AuthTokenDao();
	public static final ResourceDao resources = new ResourceDao();
	public static final MeetingDao meetings = new MeetingDao();
	public static final MeetingGuestDao guests = new MeetingGuestDao();
	public static final MeetingHistoryDao history = new MeetingHistoryDao();
	public static final MeetingNoteDao notes = new MeetingNoteDao();
	public static final AvailabilityRuleDao rules = new AvailabilityRuleDao();
	public static final AvailabilityBlockDao blocks = new AvailabilityBlockDao();
	public static final NotificationDao notifications = new NotificationDao();
	public static final EmailDao emails = new EmailDao();
	public static final ConversationDao conversations = new ConversationDao();
	public static final ChatMessageDao chatMessages = new ChatMessageDao();
	public static final ContactMarkDao marks = new ContactMarkDao();
	public static final SavedSearchDao savedSearches = new SavedSearchDao();
	public static final ProfileViewDao profileViews = new ProfileViewDao();
	public static final WebhookDao webhooks = new WebhookDao();
	public static final WebhookDeliveryDao deliveries = new WebhookDeliveryDao();
	public static final PushSubscriptionDao pushSubscriptions = new PushSubscriptionDao();
	public static final AuditDao audit = new AuditDao();
}
