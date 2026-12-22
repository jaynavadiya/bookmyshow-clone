package com.joyn.bms.messaging;

import com.joyn.bms.contracts.EventEnvelope;
import tools.jackson.databind.json.JsonMapper;

/** Parsing helpers for consumers. */
public class EventEnvelopes {

    private final JsonMapper mapper;

    public EventEnvelopes(JsonMapper mapper) {
        this.mapper = mapper;
    }

    public EventEnvelope parse(String json) {
        return mapper.readValue(json, EventEnvelope.class);
    }

    public <T> T payloadAs(EventEnvelope envelope, Class<T> type) {
        return mapper.treeToValue(envelope.payload(), type);
    }

    public String toJson(EventEnvelope envelope) {
        return mapper.writeValueAsString(envelope);
    }
}
