package com.javanix.rwx.reminders.license;

import com.javanix.rwx.identity.UserCreatedEvent;
import com.javanix.rwx.reminders.common.ReminderEntity.Fields;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * The demo licenses every new account starts with. The keys are obvious placeholders, never real ones. Dates are
 * relative to the sign-up day. Synchronous on purpose: it runs in the sign-up transaction. Switched off with
 * {@code rwx.demo-data.enabled=false}.
 */
@Component
@ConditionalOnProperty(name = "rwx.demo-data.enabled", havingValue = "true", matchIfMissing = true)
class LicenseDemoData {

    /** {@code days}: expiry minus today, null for a lifetime item. */
    record Demo(String name, Integer days, String pattern, Integer customDays, int remindDays, String cost,
            String description, String key) {
    }

    static final List<Demo> LICENSES = List.of(
            new Demo("IDE subscription", 2, "yearly", null, 7, "289 USD", "Reminder window is open",
                    "DEMO-XXXX-0000-0001"),
            new Demo("Photo editor", 20, "monthly", null, 3, "9.99 USD", null, null),
            new Demo("Virtual machines", 90, "yearly", null, 14, "99.99 USD", "Pro edition", "DEMO-XXXX-0000-0002"),
            new Demo("Text editor", null, "lifetime", null, 3, "99 USD", "Bought once", "DEMO-LIFETIME-0000-0003"),
            new Demo("TLS certificate", 60, "custom", 365, 14, null, "Renew by hand every 365 days", null));

    private final LicenseRepository licenses;

    private final Clock clock;

    LicenseDemoData(LicenseRepository licenses, Clock clock) {
        this.licenses = licenses;
        this.clock = clock;
    }

    @EventListener
    void on(UserCreatedEvent event) {
        var now = clock.instant();
        for (int i = 0; i < LICENSES.size(); i++) {
            licenses.saveAndFlush(entity(event.userId(), LICENSES.get(i), now.minusSeconds(i)));
        }
    }

    static LicenseEntity entity(UUID userId, Demo demo, Instant now) {
        var today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        var expiry = demo.days() == null ? null : today.plusDays(demo.days());
        return new LicenseEntity(userId, UUID.randomUUID(), new Fields(demo.name(), expiry, demo.pattern(),
                demo.customDays(), demo.remindDays(), demo.cost(), demo.description(), demo.key()), now);
    }

}
