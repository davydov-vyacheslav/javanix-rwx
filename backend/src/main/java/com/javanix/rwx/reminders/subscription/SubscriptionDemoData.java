package com.javanix.rwx.reminders.subscription;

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
 * The demo subscriptions every new account starts with, with expiry dates relative to the sign-up day so that the
 * list shows every state (overdue, today, soon, later, lifetime). Synchronous on purpose: it runs in the sign-up
 * transaction. Switched off with {@code rwx.demo-data.enabled=false}.
 */
@Component
@ConditionalOnProperty(name = "rwx.demo-data.enabled", havingValue = "true", matchIfMissing = true)
class SubscriptionDemoData {

    /** {@code days}: expiry minus today, null for a lifetime item. */
    record Demo(String name, Integer days, String pattern, Integer customDays, int remindDays, String cost,
            String description) {
    }

    static final List<Demo> SUBSCRIPTIONS = List.of(
            new Demo("Netflix", -3, "monthly", null, 3, "15.49 USD", "Family plan: overdue, shows the renew action"),
            new Demo("Spotify Premium", 0, "monthly", null, 3, "9.99 EUR", "Expires today"),
            new Demo("Cloud storage 200 GB", 5, "monthly", null, 5, "2.99 USD", "Reminder window is open"),
            new Demo("Gym membership", 30, "custom", 90, 14, "120 USD", "Renews every 90 days"),
            new Demo("Domain name", 200, "yearly", null, 14, "12 USD", null),
            new Demo("Lifetime backup plan", null, "lifetime", null, 3, "299 USD", "Paid once, never expires"));

    private final SubscriptionRepository subscriptions;

    private final Clock clock;

    SubscriptionDemoData(SubscriptionRepository subscriptions, Clock clock) {
        this.subscriptions = subscriptions;
        this.clock = clock;
    }

    @EventListener
    void on(UserCreatedEvent event) {
        var now = clock.instant();
        for (int i = 0; i < SUBSCRIPTIONS.size(); i++) {
            subscriptions.saveAndFlush(entity(event.userId(), SUBSCRIPTIONS.get(i), now.minusSeconds(i)));
        }
    }

    static SubscriptionEntity entity(UUID userId, Demo demo, Instant now) {
        var today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        var expiry = demo.days() == null ? null : today.plusDays(demo.days());
        return new SubscriptionEntity(userId, UUID.randomUUID(), new Fields(demo.name(), expiry, demo.pattern(),
                demo.customDays(), demo.remindDays(), demo.cost(), demo.description(), null), now);
    }

}
