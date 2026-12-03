package com.javanix.rwx.media.book;

import com.javanix.rwx.api.model.BookSourceId;
import com.javanix.rwx.datasource.BookItem;
import com.javanix.rwx.datasource.BookRef;
import com.javanix.rwx.identity.UserCreatedEvent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * The demo books every new account starts with (real Open Library works, so covers and links work). Synchronous on
 * purpose, like every sign-up listener: it runs in the sign-up transaction. Switched off with
 * {@code rwx.demo-data.enabled=false}.
 */
@Component
@ConditionalOnProperty(name = "rwx.demo-data.enabled", havingValue = "true", matchIfMissing = true)
class BookDemoData {

    /** A demo book: the Open Library work and the user's own state. */
    record Demo(String workId, String title, String author, int year, String rating, String isbn, String coverId,
            String description, String status, boolean favorite) {
    }

    static final List<Demo> BOOKS = List.of(
            new Demo("OL893414W", "Dune", "Frank Herbert", 1965, "4.5", "9780340960196", "11481354",
                    "A boy, a desert planet and the spice that everyone wants.", "seen", true),
            new Demo("OL1168083W", "Nineteen Eighty-Four", "George Orwell", 1949, "4.0", "1787302547", "9267242",
                    "A dystopia of surveillance and rewritten truth.", "seen", false),
            new Demo("OL27482W", "The Hobbit", "J.R.R. Tolkien", 1937, null, "9788422615866", "14627509",
                    "A reluctant hobbit joins a company of dwarves to win back a dragon's gold.", "planned", true),
            new Demo("OL27258W", "Neuromancer", "William Gibson", 1984, "4.0", "9783608504880", "283860",
                    "The cyberpunk classic: a washed-up hacker gets one last job.", "seen", false));

    private final BookRepository books;

    private final Clock clock;

    BookDemoData(BookRepository books, Clock clock) {
        this.books = books;
        this.clock = clock;
    }

    @EventListener
    void on(UserCreatedEvent event) {
        var now = clock.instant();
        for (int i = 0; i < BOOKS.size(); i++) {
            books.saveAndFlush(entity(event.userId(), BOOKS.get(i), now.minusSeconds(i)));
        }
    }

    static BookEntity entity(UUID userId, Demo demo, Instant now) {
        var ref = new BookRef(BookSourceId.OPEN_LIBRARY, demo.workId());
        var item = new BookItem(ref, "https://openlibrary.org/works/" + demo.workId(), demo.title(), demo.author(),
                demo.description(), "https://covers.openlibrary.org/b/id/" + demo.coverId() + "-M.jpg", demo.year(),
                demo.rating() == null ? null : new BigDecimal(demo.rating()), demo.isbn());
        var book = new BookEntity(userId, UUID.randomUUID(), BookSourceId.OPEN_LIBRARY, demo.workId(),
                BookService.isbn(demo.isbn()), item, now);
        book.apply(demo.status(), demo.favorite(), now);
        return book;
    }

}
