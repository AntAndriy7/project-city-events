package com.cityevents.dto.event.deserializer;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

public class IsoOffsetDateTimeDeserializer extends StdDeserializer<OffsetDateTime> {

    public IsoOffsetDateTimeDeserializer() {
        super(OffsetDateTime.class);
    }

    @Override
    public OffsetDateTime deserialize(JsonParser parser, DeserializationContext context) throws JacksonException {
        if (!parser.hasToken(JsonToken.VALUE_STRING)) {
            return context.reportInputMismatch(OffsetDateTime.class,
                    "Expected an ISO-8601 date-time string with an explicit UTC offset");
        }
        try {
            return OffsetDateTime.parse(parser.getString());
        } catch (DateTimeParseException exception) {
            return context.reportInputMismatch(OffsetDateTime.class,
                    "Expected an ISO-8601 date-time string with an explicit UTC offset");
        }
    }
}
