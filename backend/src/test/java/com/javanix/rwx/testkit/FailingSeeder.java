package com.javanix.rwx.testkit;

import com.javanix.rwx.identity.UserCreatedEvent;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Stands in for a module's synchronous {@code UserCreatedEvent} seeder that breaks a constraint: it fails only for the
 * locale {@link #LOCALE}, which no real sign-up carries, so other tests are unaffected.
 */
public class FailingSeeder {

    public static final String LOCALE = "x-fail";

    private final AtomicInteger calls = new AtomicInteger();

    @EventListener
    void on(UserCreatedEvent event) {
        if (LOCALE.equals(event.locale())) {
            calls.incrementAndGet();
            throw new DataIntegrityViolationException("seeder constraint violation (test)");
        }
    }

    public int calls() {
        return calls.get();
    }

    public void reset() {
        calls.set(0);
    }
}
