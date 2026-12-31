package com.healthmanagement.backend.apple;

import org.springframework.stereotype.Component;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Streaming parsers for Apple Health exports: 导出.xml / export.xml (multi-hundred-MB) and
 * workout GPX route files. Elements are forwarded to a listener; nothing is buffered in memory.
 */
@Component
public class AppleExportParser {
    static final DateTimeFormatter EXPORT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z");
    private static final Pattern HK_DEVICE_ADDRESS = Pattern.compile("^<<HKDevice: 0[xX][0-9A-Fa-f]+>");
    private static final int MAX_DEVICE_LENGTH = 300;

    public void parseExportXml(Path xml, AppleModels.Listener listener) throws IOException {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(xml), 1 << 16)) {
            XMLStreamReader reader = factory().createXMLStreamReader(in, StandardCharsets.UTF_8.name());
            try {
                while (reader.hasNext()) {
                    int event = reader.next();
                    if (event != XMLStreamConstants.START_ELEMENT) {
                        continue;
                    }
                    if (reader.getLocalName().equals("HealthData")) {
                        continue; // root element; its children are the interesting top-level entries
                    }
                    switch (reader.getLocalName()) {
                        case "ExportDate" -> listener.onExportDate(instant(reader.getAttributeValue(null, "value")));
                        case "Me" -> {
                            Map<String, String> attributes = new LinkedHashMap<>();
                            for (int i = 0; i < reader.getAttributeCount(); i++) {
                                attributes.put(reader.getAttributeLocalName(i), reader.getAttributeValue(i));
                            }
                            listener.onMe(attributes);
                        }
                        case "Record" -> parseRecord(reader, listener);
                        case "Workout" -> parseWorkout(reader, listener);
                        case "ActivitySummary" -> parseActivitySummary(reader, listener);
                        // Correlation/ClinicalRecord/Audiogram/VisionPrescription children duplicate
                        // top-level records or carry no quantity data; skip their whole subtrees.
                        default -> skipSubtree(reader);
                    }
                }
            } finally {
                reader.close();
            }
        } catch (XMLStreamException exception) {
            throw new IOException("Malformed Apple Health export XML: " + exception.getMessage(), exception);
        }
    }

    /** Streams track points of one GPX route file to the consumer. */
    public void parseRoute(Path gpx, Consumer<AppleModels.AppleRoutePointRow> consumer) throws IOException {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(gpx), 1 << 15)) {
            XMLStreamReader reader = factory().createXMLStreamReader(in, StandardCharsets.UTF_8.name());
            try {
                AppleModels.AppleRoutePointRow point = null;
                String text = null;
                while (reader.hasNext()) {
                    int event = reader.next();
                    if (event == XMLStreamConstants.START_ELEMENT) {
                        String name = reader.getLocalName();
                        if (name.equals("trkpt")) {
                            point = new AppleModels.AppleRoutePointRow(null,
                                    decimal(reader.getAttributeValue(null, "lon")),
                                    decimal(reader.getAttributeValue(null, "lat")), null, null, null);
                        }
                    } else if (event == XMLStreamConstants.CHARACTERS && point != null) {
                        text = reader.getText();
                    } else if (event == XMLStreamConstants.END_ELEMENT) {
                        String name = reader.getLocalName();
                        if (point != null && text != null && !text.isBlank()) {
                            point = switch (name) {
                                case "ele" -> withElevation(point, decimal(text));
                                case "time" -> withTime(point, Instant.parse(text.trim()));
                                case "speed" -> withSpeed(point, decimal(text));
                                case "course" -> withCourse(point, decimal(text));
                                default -> point;
                            };
                        }
                        text = null;
                        if (name.equals("trkpt") && point != null) {
                            if (point.time() != null && point.lon() != null && point.lat() != null) {
                                consumer.accept(point);
                            }
                            point = null;
                        }
                    }
                }
            } finally {
                reader.close();
            }
        } catch (XMLStreamException exception) {
            throw new IOException("Malformed GPX route file: " + exception.getMessage(), exception);
        }
    }

    private void parseRecord(XMLStreamReader reader, AppleModels.Listener listener) throws XMLStreamException {
        String type = trim(reader.getAttributeValue(null, "type"));
        String rawValue = trim(reader.getAttributeValue(null, "value"));
        String sourceName = trim(reader.getAttributeValue(null, "sourceName"));
        String startText = reader.getAttributeValue(null, "startDate");
        if (type == null || rawValue == null || sourceName == null || startText == null) {
            skipSubtree(reader);
            return;
        }
        Instant startAt = instant(startText);
        if (startAt == null) {
            skipSubtree(reader);
            return;
        }
        String unit = trim(reader.getAttributeValue(null, "unit"));
        String device = trim(reader.getAttributeValue(null, "device"));
        Instant endAt = instant(reader.getAttributeValue(null, "endDate"));
        Instant creationAt = instant(reader.getAttributeValue(null, "creationDate"));
        boolean quantity = type.startsWith("HKQuantityTypeIdentifier");
        String identityDevice = AppleActivityAggregation.Metric.supports(type) ? stableDeviceDescription(device) : device;
        listener.onRecord(new AppleModels.AppleRecordRow(
                recordKey(type, sourceName, truncate(identityDevice, MAX_DEVICE_LENGTH), startAt, endAt, rawValue),
                type,
                quantity ? "quantity" : "category",
                quantity ? parseDecimal(rawValue) : null,
                truncate(rawValue, 200),
                unit,
                truncate(sourceName, 200),
                truncate(device, MAX_DEVICE_LENGTH),
                startAt,
                endAt,
                creationAt));
        skipSubtree(reader); // MetadataEntry children are not persisted
    }

    private void parseWorkout(XMLStreamReader reader, AppleModels.Listener listener) throws XMLStreamException {
        String activityType = trim(reader.getAttributeValue(null, "workoutActivityType"));
        String sourceName = trim(reader.getAttributeValue(null, "sourceName"));
        String startText = reader.getAttributeValue(null, "startDate");
        if (activityType == null || sourceName == null || startText == null) {
            skipSubtree(reader);
            return;
        }
        Instant startAt = instant(startText);
        Instant endAt = instant(reader.getAttributeValue(null, "endDate"));
        Instant creationAt = instant(reader.getAttributeValue(null, "creationDate"));
        String device = truncate(trim(reader.getAttributeValue(null, "device")), 300);
        BigDecimal durationSec = minutesToSeconds(reader.getAttributeValue(null, "duration"));
        BigDecimal distanceKm = distanceToKm(reader.getAttributeValue(null, "totalDistance"),
                reader.getAttributeValue(null, "totalDistanceUnit"));
        BigDecimal energyKcal = unitValue(reader.getAttributeValue(null, "totalEnergyBurned"),
                reader.getAttributeValue(null, "totalEnergyBurnedUnit"), "kcal");
        List<Object> statistics = new ArrayList<>();
        List<Object> events = new ArrayList<>();
        Map<String, String> metadata = new LinkedHashMap<>();
        String routeFile = null;

        outer:
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                switch (reader.getLocalName()) {
                    case "WorkoutStatistics" -> statistics.add(statistics(reader));
                    case "WorkoutEvent" -> events.add(eventAttributes(reader));
                    case "MetadataEntry" -> {
                        String key = reader.getAttributeValue(null, "key");
                        if (key != null) {
                            metadata.put(key, reader.getAttributeValue(null, "value"));
                        }
                    }
                    case "WorkoutZoneGroup" -> statistics.add(zoneGroup(reader));
                    case "WorkoutRoute" -> routeFile = routeFile(reader);
                    default -> skipSubtree(reader); // nested Records duplicate top-level rows
                }
            } else if (event == XMLStreamConstants.END_ELEMENT && reader.getLocalName().equals("Workout")) {
                break outer;
            }
        }
        listener.onWorkout(new AppleModels.AppleWorkoutRow(
                workoutKey(activityType, sourceName, startAt, endAt),
                activityType,
                durationSec,
                distanceKm,
                energyKcal,
                statisticValue(statistics, "HKQuantityTypeIdentifierActiveEnergyBurned", "sum"),
                statisticValue(statistics, "HKQuantityTypeIdentifierBasalEnergyBurned", "sum"),
                statisticValue(statistics, "HKQuantityTypeIdentifierHeartRate", "average"),
                metsValue(metadata),
                truncate(sourceName, 200),
                device,
                startAt,
                endAt,
                creationAt,
                json(statistics),
                json(events),
                json(metadata),
                routeFile));
    }

    /** Reads one numeric field out of the collected WorkoutStatistics maps. */
    @SuppressWarnings("unchecked")
    private static BigDecimal statisticValue(List<Object> statistics, String type, String field) {
        for (Object item : statistics) {
            if (item instanceof Map<?, ?> map && type.equals(map.get("type"))) {
                return parseDecimal((String) ((Map<String, Object>) map).get(field));
            }
        }
        return null;
    }

    private static BigDecimal metsValue(Map<String, String> metadata) {
        String raw = metadata.get("HKAverageMETs");
        // Apple writes "9.38227 kcal/hr·kg"; keep the numeric prefix.
        if (raw == null) {
            return null;
        }
        int split = raw.indexOf(' ');
        return parseDecimal(split < 0 ? raw : raw.substring(0, split));
    }

    private Map<String, Object> statistics(XMLStreamReader reader) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", reader.getAttributeValue(null, "type"));
        map.put("sum", reader.getAttributeValue(null, "sum"));
        map.put("average", reader.getAttributeValue(null, "average"));
        map.put("minimum", reader.getAttributeValue(null, "minimum"));
        map.put("maximum", reader.getAttributeValue(null, "maximum"));
        map.put("unit", reader.getAttributeValue(null, "unit"));
        return map;
    }

    private List<Map<String, Object>> zoneGroup(XMLStreamReader reader) throws XMLStreamException {
        List<Map<String, Object>> zones = new ArrayList<>();
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT && reader.getLocalName().equals("WorkoutZone")) {
                Map<String, Object> zone = new LinkedHashMap<>();
                zone.put("type", "WorkoutZone");
                zone.put("metric", reader.getAttributeValue(null, "type"));
                zone.put("minimum", reader.getAttributeValue(null, "minimum"));
                zone.put("maximum", reader.getAttributeValue(null, "maximum"));
                zone.put("duration", reader.getAttributeValue(null, "duration"));
                zone.put("unit", reader.getAttributeValue(null, "durationUnit"));
                zones.add(zone);
            } else if (event == XMLStreamConstants.END_ELEMENT && reader.getLocalName().equals("WorkoutZoneGroup")) {
                break;
            }
        }
        return zones;
    }

    private Map<String, Object> eventAttributes(XMLStreamReader reader) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", reader.getAttributeValue(null, "type"));
        map.put("date", reader.getAttributeValue(null, "date"));
        map.put("duration", reader.getAttributeValue(null, "duration"));
        map.put("durationUnit", reader.getAttributeValue(null, "durationUnit"));
        return map;
    }

    private String routeFile(XMLStreamReader reader) throws XMLStreamException {
        String path = null;
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT && reader.getLocalName().equals("FileReference")) {
                path = reader.getAttributeValue(null, "path");
            } else if (event == XMLStreamConstants.END_ELEMENT && reader.getLocalName().equals("WorkoutRoute")) {
                break;
            }
        }
        return path;
    }

    private void parseActivitySummary(XMLStreamReader reader, AppleModels.Listener listener) {
        LocalDate date = parseDate(reader.getAttributeValue(null, "dateComponents"));
        if (date == null) {
            return;
        }
        listener.onActivitySummary(new AppleModels.AppleActivitySummaryRow(
                date,
                unitValue(reader.getAttributeValue(null, "activeEnergyBurned"),
                        reader.getAttributeValue(null, "activeEnergyBurnedUnit"), "kcal"),
                decimal(reader.getAttributeValue(null, "activeEnergyBurnedGoal")),
                unitValue(reader.getAttributeValue(null, "appleMoveTime"),
                        reader.getAttributeValue(null, "appleMoveTimeUnit"), "min"),
                decimal(reader.getAttributeValue(null, "appleMoveTimeGoal")),
                unitValue(reader.getAttributeValue(null, "appleExerciseTime"),
                        reader.getAttributeValue(null, "appleExerciseTimeUnit"), "min"),
                decimal(reader.getAttributeValue(null, "appleExerciseTimeGoal")),
                decimal(reader.getAttributeValue(null, "appleStandHours")),
                decimal(reader.getAttributeValue(null, "appleStandHoursGoal"))));
    }

    private static void skipSubtree(XMLStreamReader reader) throws XMLStreamException {
        int depth = 1;
        while (depth > 0 && reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                depth++;
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                depth--;
            }
        }
    }

    private static String recordKey(String type, String source, String device, Instant start, Instant end,
            String value) {
        return sha256(framed(type) + framed(source) + framed(device) + framed(String.valueOf(start))
                + framed(String.valueOf(end)) + framed(value));
    }

    private static String stableDeviceDescription(String device) {
        // The HKDevice object address can change on each export. Keep the descriptive fields in the key.
        return device == null ? null : HK_DEVICE_ADDRESS.matcher(device).replaceFirst("<<HKDevice>");
    }

    private static String workoutKey(String activityType, String source, Instant start, Instant end) {
        return sha256(framed(activityType) + framed(source) + framed(String.valueOf(start))
                + framed(String.valueOf(end)));
    }

    private static String framed(String value) {
        return value == null ? "0:" : value.length() + ":" + value;
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static Instant instant(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return EXPORT_TIME.parse(text.trim(), java.time.OffsetDateTime::from).toInstant();
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static LocalDate parseDate(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(text.trim());
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static BigDecimal parseDecimal(String text) {
        try {
            return text == null || text.isBlank() ? null : new BigDecimal(text.trim());
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static BigDecimal decimal(String text) {
        return parseDecimal(text);
    }

    private static BigDecimal minutesToSeconds(String text) {
        BigDecimal minutes = parseDecimal(text);
        return minutes == null ? null : minutes.multiply(BigDecimal.valueOf(60));
    }

    private static BigDecimal distanceToKm(String value, String unit) {
        return unitValue(value, unit, "km");
    }

    private static BigDecimal unitValue(String value, String unit, String canonicalUnit) {
        BigDecimal number = parseDecimal(value);
        if (number == null) {
            return null;
        }
        if (unit == null || unit.isBlank() || unit.trim().equals(canonicalUnit)) {
            return number;
        }
        return switch (unit.trim()) {
            case "mi" -> number.multiply(new BigDecimal("1.609344"));
            case "m" -> number.movePointLeft(3);
            default -> number;
        };
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private static XMLInputFactory factory() {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        // The export carries a DOCTYPE; never resolve external entities.
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        // Heart-rate device attributes contain hundreds of thousands of &lt;/&gt; character
        // references; raise the JDK's cumulative replacement limits for this trusted local file.
        for (String limit : List.of("jdk.xml.maxGeneralEntitySizeLimit", "jdk.xml.totalEntitySizeLimit",
                "jdk.xml.entityReplacementLimit", "jdk.xml.maxParameterEntitySizeLimit")) {
            try {
                factory.setProperty(limit, String.valueOf(Integer.MAX_VALUE));
            } catch (IllegalArgumentException ignored) {
                // Non-JDK factories reject these properties; their defaults apply.
            }
        }
        return factory;
    }

    /** Minimal JSON writer for parser-collected statistics/events/metadata (values are XML strings). */
    private static String json(Object value) {
        StringBuilder builder = new StringBuilder();
        appendJson(value, builder);
        return builder.toString();
    }

    private static void appendJson(Object value, StringBuilder builder) {
        if (value == null) {
            builder.append("null");
        } else if (value instanceof Map<?, ?> map) {
            builder.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    builder.append(',');
                }
                first = false;
                appendString(String.valueOf(entry.getKey()), builder);
                builder.append(':');
                appendJson(entry.getValue(), builder);
            }
            builder.append('}');
        } else if (value instanceof List<?> list) {
            builder.append('[');
            boolean first = true;
            for (Object item : list) {
                if (!first) {
                    builder.append(',');
                }
                first = false;
                appendJson(item, builder);
            }
            builder.append(']');
        } else {
            appendString(String.valueOf(value), builder);
        }
    }

    private static void appendString(String value, StringBuilder builder) {
        builder.append('"');
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            switch (character) {
                case '"' -> builder.append("\\\"");
                case '\\' -> builder.append("\\\\");
                case '\n' -> builder.append("\\n");
                case '\r' -> builder.append("\\r");
                case '\t' -> builder.append("\\t");
                default -> {
                    if (character < 0x20) {
                        builder.append(String.format("\\u%04x", (int) character));
                    } else {
                        builder.append(character);
                    }
                }
            }
        }
        builder.append('"');
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    private static AppleModels.AppleRoutePointRow withElevation(AppleModels.AppleRoutePointRow point,
            BigDecimal value) {
        return new AppleModels.AppleRoutePointRow(point.time(), point.lon(), point.lat(), value, point.speed(),
                point.course());
    }

    private static AppleModels.AppleRoutePointRow withTime(AppleModels.AppleRoutePointRow point, Instant time) {
        return new AppleModels.AppleRoutePointRow(time, point.lon(), point.lat(), point.elevation(), point.speed(),
                point.course());
    }

    private static AppleModels.AppleRoutePointRow withSpeed(AppleModels.AppleRoutePointRow point, BigDecimal value) {
        return new AppleModels.AppleRoutePointRow(point.time(), point.lon(), point.lat(), point.elevation(), value,
                point.course());
    }

    private static AppleModels.AppleRoutePointRow withCourse(AppleModels.AppleRoutePointRow point, BigDecimal value) {
        return new AppleModels.AppleRoutePointRow(point.time(), point.lon(), point.lat(), point.elevation(),
                point.speed(), value);
    }
}
