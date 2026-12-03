package az.facebook.service;

import az.facebook.event.MessengerEvent;
import az.facebook.repository.OutboxRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class OutboxService {

    private final OutboxRepository outbox;
    private final JsonMapper json;

    public OutboxService(OutboxRepository outbox, JsonMapper json) {
        this.outbox = outbox;
        this.json = json;
    }

    /**
     * Stores the event in the caller's transaction: it commits or rolls back together with the change it describes.
     * MANDATORY: calling this outside a transaction is a bug (the event could be saved without the change).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(MessengerEvent event) {
        outbox.append(event.eventId(), event.conversationId(), event.type(), json.writeValueAsString(event));
    }
}
