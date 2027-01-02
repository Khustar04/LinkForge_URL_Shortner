package com.linkforge.config;

import java.util.List;
import java.util.Set;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.DateSchema;
import io.swagger.v3.oas.models.media.DateTimeSchema;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;

import static com.linkforge.config.OpenApiConfiguration.ref;

// The reports return Object, health returns a map, and errorCode is a ProblemDetail extension.
final class ReportSchemas {
    private ReportSchemas() {}

    static void register(Components components) {
        add(components, "Health", new ObjectSchema()
                .addProperty("application", text("LinkForge")).addProperty("status", text("UP"))
                .addProperty("version", text("1.0")));
        add(components, "ProblemDetail", new ObjectSchema()
                .addProperty("type", text("about:blank")).addProperty("title", text("Not Found"))
                .addProperty("status", new IntegerSchema().example(404))
                .addProperty("detail", text("No URL exists for this short code."))
                .addProperty("instance", text("/api/v1/urls/Guide-42").description("Request path without query."))
                .addProperty("errorCode", text("URL_NOT_FOUND").description("Stable machine-readable code.")));
        add(components, "ClickSummary", new ObjectSchema().addProperty("shortCode", text("Guide-42"))
                .addProperty("totalClicks", count(15)).addProperty("todayClicks", count(2))
                .addProperty("last7DaysClicks", count(5)).addProperty("last30DaysClicks", count(12))
                .addProperty("lastClickedAt", new DateTimeSchema().types(Set.of("string", "null"))
                        .example("2026-12-01T10:00:00Z")));
        add(components, "DailyClicks", new ObjectSchema().addProperty("date", new DateSchema().example("2026-12-01"))
                .addProperty("clicks", count(2)));
        var bucket = new ObjectSchema();
        bucket.addProperty("label", text("Unknown"));
        bucket.addProperty("clicks", count(2));
        bucket.setRequired(List.of("label", "clicks"));
        var items = new ArraySchema();
        items.setItems(bucket);
        items.setMaxItems(50);
        add(components, "Breakdown", new ObjectSchema().addProperty("totalClicks", count(2))
                .addProperty("items", items)
                .addProperty("otherClicks", count(0)));
    }

    private static void add(Components components, String name, Schema<?> schema) {
        schema.setRequired(List.copyOf(schema.getProperties().keySet()));
        components.addSchemas(name, schema);
    }

    private static Schema<?> text(String example) {
        return new StringSchema().example(example);
    }

    private static Schema<?> count(long example) {
        return new IntegerSchema().format("int64").minimum(java.math.BigDecimal.ZERO).example(example);
    }
}
