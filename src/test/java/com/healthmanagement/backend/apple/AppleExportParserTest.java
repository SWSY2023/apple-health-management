package com.healthmanagement.backend.apple;

import com.healthmanagement.backend.apple.AppleModels.AppleActivitySummaryRow;
import com.healthmanagement.backend.apple.AppleModels.AppleRecordRow;
import com.healthmanagement.backend.apple.AppleModels.AppleRoutePointRow;
import com.healthmanagement.backend.apple.AppleModels.AppleWorkoutRow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppleExportParserTest {
    @TempDir
    Path tempDir;

    private final AppleExportParser parser = new AppleExportParser();

    @Test
    void parsesExportDateMeRecordsWorkoutAndActivitySummary() throws IOException {
        Path xml = tempDir.resolve("export.xml");
        Files.writeString(xml, """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE HealthData [
                <!ELEMENT HealthData (ExportDate,Me,(Record|Workout|ActivitySummary)*)>
                ]>
                <HealthData locale="zh_CN">
                 <ExportDate value="2026-01-02 09:00:00 +0800"/>
                 <Me HKCharacteristicTypeIdentifierDateOfBirth="2000-01-01"
                     HKCharacteristicTypeIdentifierBiologicalSex="HKBiologicalSexMale"/>
                 <Record type="HKQuantityTypeIdentifierBodyMass" sourceName="Keep" unit="kg"
                    creationDate="2025-12-30 08:30:00 +0800" startDate="2025-12-30 08:15:00 +0800"
                    endDate="2025-12-30 08:15:00 +0800" value="70.25">
                  <MetadataEntry key="HKWasUserEntered" value="1"/>
                 </Record>
                 <Record type="HKCategoryTypeIdentifierSleepAnalysis" sourceName="Watch"
                    startDate="2025-12-29 02:00:00 +0800" endDate="2025-12-29 02:20:00 +0800"
                    value="HKCategoryValueSleepAnalysisAsleepDeep"/>
                 <Correlation type="HKCorrelationTypeIdentifierBloodPressure" sourceName="App"
                    startDate="2025-12-29 08:00:00 +0800" endDate="2025-12-29 08:01:00 +0800">
                  <Record type="HKQuantityTypeIdentifierHeartRate" sourceName="App" unit="count/min"
                    startDate="2025-12-29 08:00:00 +0800" endDate="2025-12-29 08:00:00 +0800" value="70"/>
                 </Correlation>
                 <Workout workoutActivityType="HKWorkoutActivityTypeWalking" duration="23.5" durationUnit="min"
                    sourceName="Demo Watch" creationDate="2026-01-01 00:33:40 +0800"
                    startDate="2026-01-01 00:10:00 +0800" endDate="2026-01-01 00:33:30 +0800">
                  <MetadataEntry key="HKIndoorWorkout" value="0"/>
                  <WorkoutEvent type="HKWorkoutEventTypePause" date="2026-01-01 00:33:30 +0800"/>
                  <WorkoutStatistics type="HKQuantityTypeIdentifierHeartRate" sum="12" average="100.125"
                    minimum="98" maximum="129" unit="count/min"/>
                  <WorkoutRoute sourceName="Watch" creationDate="2026-01-01 00:33:50 +0800"
                    startDate="2026-01-01 00:17:01 +0800" endDate="2026-01-01 00:32:00 +0800">
                   <MetadataEntry key="HKMetadataKeySyncIdentifier" value="DEMO0001"/>
                   <FileReference path="/workout-routes/route-example.gpx"/>
                  </WorkoutRoute>
                 </Workout>
                 <ActivitySummary dateComponents="2024-11-30" activeEnergyBurned="150.125"
                    activeEnergyBurnedGoal="390" activeEnergyBurnedUnit="kcal" appleMoveTime="12"
                    appleMoveTimeGoal="30" appleExerciseTime="20" appleExerciseTimeGoal="30"
                    appleStandHours="9" appleStandHoursGoal="12"/>
                </HealthData>
                """);

        List<Object> elements = new ArrayList<>();
        Instant exportDate = null;
        parser.parseExportXml(xml, new AppleModels.Listener() {
            @Override
            public void onExportDate(Instant date) {
                elements.add(date);
            }

            @Override
            public void onMe(Map<String, String> attributes) {
                elements.add(attributes);
            }

            @Override
            public void onRecord(AppleRecordRow record) {
                elements.add(record);
            }

            @Override
            public void onWorkout(AppleWorkoutRow workout) {
                elements.add(workout);
            }

            @Override
            public void onActivitySummary(AppleActivitySummaryRow summary) {
                elements.add(summary);
            }
        });

        assertEquals(Instant.parse("2026-01-02T01:00:00Z"), (Instant) elements.get(0));
        @SuppressWarnings("unchecked")
        Map<String, String> me = (Map<String, String>) elements.get(1);
        assertEquals("2000-01-01", me.get("HKCharacteristicTypeIdentifierDateOfBirth"));

        AppleRecordRow mass = (AppleRecordRow) elements.get(2);
        assertEquals("HKQuantityTypeIdentifierBodyMass", mass.type());
        assertEquals("quantity", mass.kind());
        assertEquals(0, new BigDecimal("70.25").compareTo(mass.numValue()));
        assertEquals(Instant.parse("2025-12-30T00:15:00Z"), mass.startAt());
        assertEquals("Keep", mass.sourceName());
        assertEquals(64, mass.recordKey().length());

        AppleRecordRow sleep = (AppleRecordRow) elements.get(3);
        assertEquals("category", sleep.kind());
        assertNull(sleep.numValue());
        assertEquals("HKCategoryValueSleepAnalysisAsleepDeep", sleep.rawValue());

        // Records nested inside a Correlation are skipped: they reappear as top-level rows.
        assertEquals(6, elements.size());

        AppleWorkoutRow workout = (AppleWorkoutRow) elements.get(4);
        assertEquals("HKWorkoutActivityTypeWalking", workout.activityType());
        assertEquals(0, new BigDecimal("1410.0").compareTo(workout.durationSec()));
        assertEquals("/workout-routes/route-example.gpx", workout.routeFile());
        assertTrue(workout.statisticsJson().contains("HKQuantityTypeIdentifierHeartRate"));
        assertTrue(workout.statisticsJson().contains("100.125"));
        assertTrue(workout.eventsJson().contains("HKWorkoutEventTypePause"));
        assertTrue(workout.metadataJson().contains("HKIndoorWorkout"));
        assertEquals(Instant.parse("2025-12-31T16:10:00Z"), workout.startAt());

        AppleActivitySummaryRow summary = (AppleActivitySummaryRow) elements.get(5);
        assertEquals(LocalDate.of(2024, 11, 30), summary.date());
        assertEquals(0, new BigDecimal("150.125").compareTo(summary.activeEnergyKcal()));
        assertEquals(0, new BigDecimal("390").compareTo(summary.activeEnergyGoalKcal()));
        assertEquals(0, new BigDecimal("9").compareTo(summary.appleStandHours()));
    }

    @Test
    void parsesGpxTrackPointsWithExtensions() throws IOException {
        Path gpx = tempDir.resolve("route.gpx");
        Files.writeString(gpx, """
                <?xml version="1.0" encoding="UTF-8"?>
                <gpx version="1.1" creator="Apple Health Export" xmlns="http://www.topografix.com/GPX/1/1">
                  <trk><name>Route</name><trkseg>
                    <trkpt lon="0.123456" lat="-0.654321"><ele>12.5</ele><time>2025-12-31T16:17:01Z</time>
                      <extensions><speed>1.981155</speed><course>353.62</course></extensions></trkpt>
                    <trkpt lon="0.123457" lat="-0.654322"><ele>0</ele><time>2025-12-31T16:17:02Z</time>
                      <extensions><speed>1.992359</speed></extensions></trkpt>
                  </trkseg></trk>
                </gpx>
                """);
        List<AppleRoutePointRow> points = new ArrayList<>();
        parser.parseRoute(gpx, points::add);

        assertEquals(2, points.size());
        assertEquals(Instant.parse("2025-12-31T16:17:01Z"), points.get(0).time());
        assertEquals(0, new BigDecimal("0.123456").compareTo(points.get(0).lon()));
        assertEquals(0, new BigDecimal("-0.654321").compareTo(points.get(0).lat()));
        assertEquals(0, new BigDecimal("12.5").compareTo(points.get(0).elevation()));
        assertEquals(0, new BigDecimal("1.981155").compareTo(points.get(0).speed()));
        assertEquals(0, new BigDecimal("353.62").compareTo(points.get(0).course()));
        assertNull(points.get(1).course());
    }

    @Test
    void rejectsDtdResolutionAndSkipsRecordsWithoutRequiredAttributes() throws IOException {
        Path xml = tempDir.resolve("minimal.xml");
        Files.writeString(xml, """
                <?xml version="1.0" encoding="UTF-8"?>
                <HealthData locale="zh_CN">
                 <Record type="HKQuantityTypeIdentifierHeartRate" value="70"/>
                 <Record type="HKQuantityTypeIdentifierHeartRate" sourceName="App"
                    startDate="2025-12-29 08:00:00 +0800" endDate="2025-12-29 08:00:00 +0800"
                    value="70" unit="count/min"/>
                </HealthData>
                """);
        List<AppleRecordRow> records = new ArrayList<>();
        parser.parseExportXml(xml, new AppleModels.Listener() {
            @Override
            public void onRecord(AppleRecordRow record) {
                records.add(record);
            }
        });
        assertEquals(1, records.size());
        assertEquals("App", records.getFirst().sourceName());
        assertEquals("8e04a1d687d46945d1f88cee6d351bef3f36b85c75339b4de64a011c5045e258",
                records.getFirst().recordKey());
    }

    @Test
    void ignoresExportAddressesInKeysAndPersistsTheOriginalDeviceDescription() throws IOException {
        String details = ", name:Example Watch, manufacturer:Apple Inc., model:Watch, localIdentifier:watch-1>";
        String firstDescription = "<<HKDevice: 0x1234>" + details;
        String secondDescription = "<<HKDevice: 0xABC1234567>" + details;
        String otherDevice = "<<HKDevice: 0xABC1234567>" + details.replace("watch-1", "watch-2");
        Path xml = tempDir.resolve("device-records.xml");
        Files.writeString(xml, "<HealthData>\n" + stepRecord(firstDescription) + stepRecord(secondDescription)
                + stepRecord(otherDevice) + stepRecord("Pedometer 0x123") + "</HealthData>");
        List<AppleRecordRow> records = new ArrayList<>();
        parser.parseExportXml(xml, new AppleModels.Listener() {
            @Override
            public void onRecord(AppleRecordRow record) {
                records.add(record);
            }
        });

        assertEquals(4, records.size());
        assertEquals(firstDescription, records.get(0).device());
        assertEquals(secondDescription, records.get(1).device());
        assertEquals(records.get(0).recordKey(), records.get(1).recordKey());
        assertNotEquals(records.get(0).recordKey(), records.get(2).recordKey());
        assertEquals("1b5c8bafb80bb1cec9198cb721bb54427997bcb508e86e6352b9a522e20a4ba7",
                records.get(3).recordKey());
    }

    private static String stepRecord(String device) {
        return """
                <Record type="HKQuantityTypeIdentifierStepCount" sourceName="Example" unit="count"
                    startDate="2026-01-01 12:00:00 +0800" endDate="2026-01-01 12:01:00 +0800"
                    value="42" device="%s"/>
                """.formatted(device.replace("<", "&lt;").replace(">", "&gt;"));
    }
}
