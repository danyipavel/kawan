package app.kawan.wellbeing;

import app.kawan.platform.api.StaffDirectory;
import app.kawan.platform.api.StaffDirectory.StaffMember;
import app.kawan.platform.api.TrainingQuery;
import app.kawan.shared.i18n.Languages;
import app.kawan.shared.notify.Links;
import app.kawan.shared.notify.Mails;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/**
 * Notification mails of the wellbeing module. None of them ever contains a message, reply, contact detail, tracking
 * code or name of a person: only the location name and a link (NFR-003, REQ-WB-007/013). Mails go out after the
 * surrounding transaction commits.
 */
@Component
class WellbeingMails {
    /** Where staff work with the queue. */
    static final String QUEUE_PATH = "/api/v1/staff/wellbeing/queue";
    /** Where a submitter reads replies with their code (POST form, the code is never part of the link). */
    static final String STATUS_PATH = "/r/status";

    private final Mails mails;
    private final Links links;
    private final MessageSource messages;
    private final StaffDirectory directory;
    private final TrainingQuery training;

    WellbeingMails(Mails mails, Links links, MessageSource messages, StaffDirectory directory, TrainingQuery training) {
        this.mails = mails;
        this.links = links;
        this.messages = messages;
        this.directory = directory;
        this.training = training;
    }

    /** Trained admins of the tenant on the date; all admins if none is trained, so an escalation never goes unseen. */
    List<StaffMember> trainedAdminsOrAll(UUID tenantId, LocalDate on) {
        List<StaffMember> admins = directory.admins(tenantId);
        Set<UUID> trained = training.trainedUsers(tenantId, on);
        List<StaffMember> trainedAdmins = admins.stream().filter(a -> trained.contains(a.userId())).toList();
        return trainedAdmins.isEmpty() ? admins : trainedAdmins;
    }

    List<StaffMember> allAdmins(UUID tenantId) { return directory.admins(tenantId); }

    void toStaff(List<StaffMember> recipients, String key, String locationName) {
        for (StaffMember m : recipients) toStaff(m.email(), m.language(), key, locationName);
    }

    void toStaff(String email, String language, String key, String locationName) {
        if (email == null) return;
        Locale locale = Locale.forLanguageTag(Languages.orDefault(language));
        mails.sendAfterCommit(email, messages.getMessage("wb.mail." + key + ".subject", null, locale),
            messages.getMessage("wb.mail." + key + ".body", new Object[] {locationName, links.to(QUEUE_PATH)}, locale));
    }

    /** REQ-WB-013: "You have a reply, use your code to read it" - neutral wording, no content, no code. */
    void replyNotice(String email, String language) {
        Locale locale = Locale.forLanguageTag(Languages.orDefault(language));
        mails.sendAfterCommit(email, messages.getMessage("wb.mail.reply.subject", null, locale),
            messages.getMessage("wb.mail.reply.body", new Object[] {links.to(STATUS_PATH)}, locale));
    }
}
