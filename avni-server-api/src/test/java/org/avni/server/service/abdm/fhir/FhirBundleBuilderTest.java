package org.avni.server.service.abdm.fhir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.avni.server.service.abdm.AbdmJson;
import org.joda.time.LocalDate;
import org.junit.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.Assert.*;

public class FhirBundleBuilderTest {
    private static final String GOLDEN = "/abdm/fhir/op-consultation-sample.json";
    private static final Instant VISIT = Instant.parse("2026-10-20T04:45:00Z");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-26T05:30:00Z"), ZoneOffset.UTC);

    private static Supplier<String> sequentialIds() {
        AtomicInteger n = new AtomicInteger();
        return () -> String.format("7b3e9c1a-5d2f-4a8b-9c0d-%012d", n.incrementAndGet());
    }

    private static FhirBundleBuilder builder() {
        return new FhirBundleBuilder(sequentialIds(), CLOCK);
    }

    private static CareContextDocument doc(String abhaNumber, String abhaAddress, CareContextDocument.Item... items) {
        return new CareContextDocument("2f0c6a1e-8b7d-4c3e-a5f9-1d2e3f4a5b6c", "Hypertension Screening", VISIT,
                "c8a1d2e3-4f5a-4b6c-8d7e-9f0a1b2c3d4e", "Lakshmi Devi", "Female", new LocalDate(1968, 3, 12),
                abhaNumber, abhaAddress, "Kavya R", "test-hip", "Test Health Centre", Arrays.asList(items));
    }

    static CareContextDocument sampleVisit() {
        return doc("91-5555-0000-0042", "lakshmi.devi@sbx",
                new CareContextDocument.Item("Systolic blood pressure", "Numeric", 130, "mmHg"),
                new CareContextDocument.Item("Diastolic blood pressure", "Numeric", 85, "mmHg"),
                new CareContextDocument.Item("Tobacco use", "Coded", "Yes", null));
    }

    private static List<JsonNode> resources(JsonNode bundle, String type) {
        List<JsonNode> out = new ArrayList<>();
        bundle.get("entry").forEach(e -> {
            if (type.equals(e.get("resource").get("resourceType").asText())) out.add(e.get("resource"));
        });
        return out;
    }

    private static JsonNode onlyObservation(CareContextDocument.Item item) {
        List<JsonNode> obs = resources(builder().build(doc(null, null, item)), "Observation");
        assertEquals(1, obs.size());
        return obs.get(0);
    }

    private static void walk(JsonNode node, String path, List<String> nulls, List<String> references) {
        if (node.isNull() || node.isMissingNode()) {
            nulls.add(path);
        } else if (node.isObject()) {
            node.fields().forEachRemaining(f -> {
                if (f.getKey().equals("reference")) references.add(f.getValue().asText());
                walk(f.getValue(), path + "." + f.getKey(), nulls, references);
            });
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) walk(node.get(i), path + "[" + i + "]", nulls, references);
        }
    }

    @Test
    public void bundleIsAnNrcesDocumentBundle() {
        ObjectNode bundle = builder().build(sampleVisit());

        assertEquals("Bundle", bundle.get("resourceType").asText());
        assertEquals("document", bundle.get("type").asText());
        assertEquals("https://nrces.in/ndhm/fhir/r4/StructureDefinition/DocumentBundle", bundle.at("/meta/profile/0").asText());
        assertEquals("http://hip.in", bundle.at("/identifier/system").asText());
        assertEquals(bundle.get("id").asText(), bundle.at("/identifier/value").asText());
        assertEquals("2026-10-26T05:30:00.000Z", bundle.get("timestamp").asText());
    }

    @Test
    public void compositionIsTheFirstEntry() {
        JsonNode composition = builder().build(sampleVisit()).at("/entry/0/resource");

        assertEquals("Composition", composition.get("resourceType").asText());
        assertEquals("https://nrces.in/ndhm/fhir/r4/StructureDefinition/OPConsultRecord", composition.at("/meta/profile/0").asText());
        assertEquals("final", composition.get("status").asText());
        assertEquals("371530004", composition.at("/type/coding/0/code").asText());
        assertEquals("Hypertension Screening — Test Health Centre", composition.get("title").asText());
        assertEquals("2026-10-20T04:45:00.000Z", composition.get("date").asText());
        assertEquals(3, composition.at("/section/0/entry").size());
    }

    @Test
    public void everyReferenceResolvesToAnEntryFullUrl() {
        ObjectNode bundle = builder().build(sampleVisit());
        Set<String> fullUrls = new HashSet<>();
        bundle.get("entry").forEach(e -> {
            assertTrue(e.get("fullUrl").asText().startsWith("urn:uuid:"));
            assertEquals("urn:uuid:" + e.at("/resource/id").asText(), e.get("fullUrl").asText());
            fullUrls.add(e.get("fullUrl").asText());
        });
        List<String> references = new ArrayList<>();
        walk(bundle, "$", new ArrayList<>(), references);

        assertTrue(references.size() >= 8);
        for (String reference : references) assertTrue(reference, fullUrls.contains(reference));
        assertEquals(bundle.get("entry").size(), fullUrls.size());
    }

    @Test
    public void noNullValuesAnywhere() {
        CareContextDocument sparse = new CareContextDocument(null, null, null, null, null, null, null, null, null, null, null, null,
                Arrays.asList(new CareContextDocument.Item("Remarks", "Text", null, null),
                        new CareContextDocument.Item(null, "Text", "x", null),
                        new CareContextDocument.Item("Weight", "Numeric", 61.5, null)));
        List<String> nulls = new ArrayList<>();
        walk(builder().build(sparse), "$", nulls, new ArrayList<>());
        walk(builder().build(sampleVisit()), "$", nulls, new ArrayList<>());

        assertEquals(Collections.emptyList(), nulls);
    }

    @Test
    public void numericBecomesAQuantity() {
        JsonNode obs = onlyObservation(new CareContextDocument.Item("Systolic blood pressure", "Numeric", 130, "mmHg"));

        assertEquals("Systolic blood pressure", obs.at("/code/text").asText());
        assertEquals("final", obs.get("status").asText());
        assertEquals(130, obs.at("/valueQuantity/value").asInt());
        assertTrue(obs.at("/valueQuantity/value").isIntegralNumber());
        assertEquals("mmHg", obs.at("/valueQuantity/unit").asText());
        assertEquals("2026-10-20T04:45:00.000Z", obs.get("effectiveDateTime").asText());

        JsonNode decimal = onlyObservation(new CareContextDocument.Item("Temperature", "Numeric", "98.6", null));
        assertEquals(98.6, decimal.at("/valueQuantity/value").asDouble(), 0.0001);
        assertTrue(decimal.at("/valueQuantity/unit").isMissingNode());
    }

    @Test
    public void codedBecomesACodeableConceptText() {
        assertEquals("Yes", onlyObservation(new CareContextDocument.Item("Tobacco use", "Coded", "Yes", null)).at("/valueCodeableConcept/text").asText());
        assertEquals("Headache, Fever", onlyObservation(new CareContextDocument.Item("Symptoms", "Coded", Arrays.asList("Headache", "Fever"), null))
                .at("/valueCodeableConcept/text").asText());
    }

    @Test
    public void datesBecomeValueDateTime() {
        assertEquals("2026-09-01", onlyObservation(new CareContextDocument.Item("LMP", "Date", new LocalDate(2026, 9, 1), null)).get("valueDateTime").asText());
        assertEquals("2026-09-01", onlyObservation(new CareContextDocument.Item("LMP", "Date", "2026-09-01", null)).get("valueDateTime").asText());
        assertEquals("2026-10-19T10:15:00.000Z", onlyObservation(new CareContextDocument.Item("Last dose", "DateTime", Instant.parse("2026-10-19T10:15:00Z"), null))
                .get("valueDateTime").asText());
    }

    @Test
    public void textBecomesAString() {
        assertEquals("Advised low salt diet", onlyObservation(new CareContextDocument.Item("Advice", "Notes", "Advised low salt diet", null)).get("valueString").asText());
    }

    @Test
    public void mediaAndReferenceTypesAreNotShared() {
        CareContextDocument d = doc(null, null,
                new CareContextDocument.Item("Photo", "Image", "a.jpg", null),
                new CareContextDocument.Item("Photo 2", "ImageV2", "[]", null),
                new CareContextDocument.Item("Video", "Video", "v.mp4", null),
                new CareContextDocument.Item("Audio", "Audio", "a.mp3", null),
                new CareContextDocument.Item("File", "File", "f.pdf", null),
                new CareContextDocument.Item("Mother", "Subject", "uuid", null),
                new CareContextDocument.Item("Village", "Location", "uuid", null),
                new CareContextDocument.Item("Card number", "Id", "X1", null),
                new CareContextDocument.Item("Members", "QuestionGroup", Collections.singletonMap("a", "b"), null),
                new CareContextDocument.Item("Pulse", "Numeric", 72, "bpm"));
        ObjectNode bundle = builder().build(d);

        List<JsonNode> obs = resources(bundle, "Observation");
        assertEquals(1, obs.size());
        assertEquals("Pulse", obs.get(0).at("/code/text").asText());
        assertEquals(1, bundle.at("/entry/0/resource/section/0/entry").size());
    }

    // F11: a phone number is not shared, whether kept as Avni keeps it ({phoneNumber, verified}) or as plain text, and
    // neither it nor an identifier (Id, from an identifier source) is printed in the visit's PDF.
    @Test
    public void phoneAndIdentifierAnswersAreNotShared_norPrintedInThePdf() {
        Map<String, Object> phone = new LinkedHashMap<>();
        phone.put("phoneNumber", "9000000001");
        phone.put("verified", false);
        CareContextDocument d = doc(null, null,
                new CareContextDocument.Item("Mobile", "PhoneNumber", phone, null),
                new CareContextDocument.Item("Alternate mobile", "PhoneNumber", "9000000002", null),
                new CareContextDocument.Item("Card number", "Id", "CARD-0001", null),
                new CareContextDocument.Item("Pulse", "Numeric", 72, "bpm"));
        ObjectNode bundle = builder().build(d);

        List<JsonNode> obs = resources(bundle, "Observation");
        assertEquals(1, obs.size());
        assertEquals("Pulse", obs.get(0).at("/code/text").asText());
        String pdf = new String(java.util.Base64.getDecoder().decode(resources(bundle, "DocumentReference").get(0)
                .at("/content/0/attachment/data").asText()), StandardCharsets.ISO_8859_1);
        assertTrue(pdf.contains("Pulse: 72 bpm"));
        for (String withheld : List.of("Mobile", "9000000001", "9000000002", "Card number", "CARD-0001")) {
            assertFalse(withheld, pdf.contains(withheld));
        }
        assertFalse(AbdmJson.write(bundle).contains("900000000"));
    }

    private static String pdfOf(JsonNode bundle) {
        return new String(java.util.Base64.getDecoder().decode(resources(bundle, "DocumentReference").get(0)
                .at("/content/0/attachment/data").asText()), StandardCharsets.ISO_8859_1);
    }

    // Avni keeps a Date answer of 1 September as 2026-08-31T18:30:00.000Z: printed raw, a doctor reads the day before.
    @Test
    public void thePdfPrintsDateAnswersAsTheirDayInIndia() {
        String pdf = pdfOf(builder().build(doc(null, null,
                new CareContextDocument.Item("LMP", "Date", "2026-08-31T18:30:00.000Z", null),
                new CareContextDocument.Item("Next visit", "Date", new LocalDate(2026, 11, 5), null),
                new CareContextDocument.Item("Last dose", "DateTime", "2026-10-19T20:15:00.000Z", null),
                new CareContextDocument.Item("Onset", "Date", "last week", null))));

        assertTrue(pdf, pdf.contains("(LMP: 1 Sep 2026)"));
        assertTrue(pdf, pdf.contains("(Next visit: 5 Nov 2026)"));
        assertTrue(pdf, pdf.contains("(Last dose: 20 Oct 2026, 01:45 IST)"));
        assertTrue("a date that cannot be read prints as it is", pdf.contains("(Onset: last week)"));
    }

    // "Nil Known" is a doctor's word that there is nothing to find. Avni never knows that of a visit.
    @Test
    public void aVisitWhoseEveryAnswerIsWithheldSaysSo_neverThatNothingIsKnown() {
        ObjectNode bundle = builder().build(doc(null, null,
                new CareContextDocument.Item("Photo", "Image", "a.jpg", null),
                new CareContextDocument.Item("Members", "QuestionGroup", Collections.singletonMap("a", "b"), null)));

        JsonNode reason = bundle.at("/entry/0/resource/section/0/emptyReason/coding/0");
        assertEquals("withheld", reason.get("code").asText());
        assertEquals("Information Withheld", reason.get("display").asText());
        assertTrue(pdfOf(bundle).contains("(This visit has answers that are not shared in this record.)"));
    }

    @Test
    public void aVisitWithNoAnswersSaysTheyAreUnavailable_neverThatNothingIsKnown() {
        ObjectNode bundle = builder().build(doc(null, null));

        assertEquals("unavailable", bundle.at("/entry/0/resource/section/0/emptyReason/coding/0/code").asText());
        assertFalse(pdfOf(bundle).contains("not shared in this record"));
    }

    // NRCES tells the two apart by type code (ndhm-identifier-type-code HIN = the number, ABHA = the address) and publishes
    // no system for the address; NRCES's own samples carry the number as MR under healthid.ndhm.gov.in, so the number
    // carries both codes (abdm-docs shared.fhir.abha-identifiers).
    @Test
    public void patientCarriesAbhaIdentifiersOnlyWhenGiven_toldApartByNrcesTypeCodes() {
        JsonNode patient = resources(builder().build(sampleVisit()), "Patient").get(0);
        assertEquals(2, patient.get("identifier").size());
        assertEquals("https://healthid.ndhm.gov.in", patient.at("/identifier/0/system").asText());
        assertEquals("https://nrces.in/ndhm/fhir/r4/CodeSystem/ndhm-identifier-type-code", patient.at("/identifier/0/type/coding/0/system").asText());
        assertEquals("HIN", patient.at("/identifier/0/type/coding/0/code").asText());
        assertEquals("MR", patient.at("/identifier/0/type/coding/1/code").asText());
        assertEquals("91-5555-0000-0042", patient.at("/identifier/0/value").asText());
        assertEquals("ABHA", patient.at("/identifier/1/type/coding/0/code").asText());
        assertEquals(1, patient.at("/identifier/1/type/coding").size());
        assertFalse(patient.at("/identifier/1").has("system"));
        assertEquals("lakshmi.devi@sbx", patient.at("/identifier/1/value").asText());
        assertEquals("Lakshmi Devi", patient.at("/name/0/text").asText());
        assertEquals("female", patient.get("gender").asText());
        assertEquals("1968-03-12", patient.get("birthDate").asText());

        JsonNode onlyAddress = resources(builder().build(doc(null, "lakshmi.devi@sbx")), "Patient").get(0);
        assertEquals(1, onlyAddress.get("identifier").size());
        assertEquals("ABHA", onlyAddress.at("/identifier/0/type/coding/0/code").asText());

        assertFalse(resources(builder().build(doc(null, null)), "Patient").get(0).has("identifier"));
    }

    // AVNI-08, Health_RECORD_CREATION_101: "kindly ensure to implement SNOMED CT/ LOINC codes".
    @Test
    public void anAnswerWhoseQuestionHasAStandardCodeIsCodedWithIt() {
        JsonNode observation = onlyObservation(new CareContextDocument.Item("Systolic blood pressure", "Numeric", 130, "mmHg",
                List.of(new CareContextDocument.Code("http://loinc.org", "8480-6"), new CareContextDocument.Code("http://snomed.info/sct", "271649006"))));

        assertEquals("http://loinc.org", observation.at("/code/coding/0/system").asText());
        assertEquals("8480-6", observation.at("/code/coding/0/code").asText());
        assertEquals("Systolic blood pressure", observation.at("/code/coding/0/display").asText());
        assertEquals("271649006", observation.at("/code/coding/1/code").asText());
        assertEquals("Systolic blood pressure", observation.at("/code/text").asText());

        JsonNode uncoded = onlyObservation(new CareContextDocument.Item("Tobacco use", "Coded", "Yes", null));
        assertFalse(uncoded.get("code").has("coding"));
    }

    // NHA's simple form: a PDF of the record as a DocumentReference, listed in the Composition.
    @Test
    public void aPdfOfTheVisitTravelsWithItAsADocument() {
        ObjectNode bundle = builder().build(sampleVisit());

        JsonNode document = resources(bundle, "DocumentReference").get(0);
        assertEquals("application/pdf", document.at("/content/0/attachment/contentType").asText());
        String pdf = new String(java.util.Base64.getDecoder().decode(document.at("/content/0/attachment/data").asText()), StandardCharsets.ISO_8859_1);
        assertTrue(pdf.startsWith("%PDF-"));
        assertTrue(pdf.contains("Systolic blood pressure: 130 mmHg"));
        assertTrue("dashes print as a hyphen, not '?'", pdf.contains("(Hypertension Screening - Test Health Centre)"));
        assertTrue("the visit's date and time read as they were in India", pdf.contains("(Date: 20 Oct 2026, 10:15 IST)"));
        boolean listed = false;
        for (JsonNode section : bundle.at("/entry/0/resource/section")) {
            for (JsonNode ref : section.path("entry")) {
                if (ref.get("reference").asText().equals("urn:uuid:" + document.get("id").asText())) listed = true;
            }
        }
        assertTrue(listed);
    }

    @Test
    public void genderMapsToFhirCodes() {
        assertEquals("male", FhirBundleBuilder.fhirGender("M"));
        assertEquals("male", FhirBundleBuilder.fhirGender("Male"));
        assertEquals("female", FhirBundleBuilder.fhirGender("F"));
        assertEquals("other", FhirBundleBuilder.fhirGender("Other"));
        assertEquals("unknown", FhirBundleBuilder.fhirGender(null));
        assertEquals("unknown", FhirBundleBuilder.fhirGender("Transgender"));
    }

    @Test
    public void practitionerOrganisationAndEncounter() {
        ObjectNode bundle = builder().build(sampleVisit());
        assertEquals("Kavya R", resources(bundle, "Practitioner").get(0).at("/name/0/text").asText());
        JsonNode org = resources(bundle, "Organization").get(0);
        assertEquals("https://facility.ndhm.gov.in", org.at("/identifier/0/system").asText());
        assertEquals("test-hip", org.at("/identifier/0/value").asText());
        assertEquals("Test Health Centre", org.get("name").asText());
        JsonNode encounter = resources(bundle, "Encounter").get(0);
        assertEquals("finished", encounter.get("status").asText());
        assertEquals("AMB", encounter.at("/class/code").asText());
        assertEquals("2026-10-20T04:45:00.000Z", encounter.at("/period/start").asText());

        CareContextDocument noPractitioner = new CareContextDocument(null, "Hypertension Screening", VISIT, null, "A", "M", null, null, null, null,
                "test-hip", "Test Health Centre", List.of());
        assertEquals("Health worker", resources(builder().build(noPractitioner), "Practitioner").get(0).at("/name/0/text").asText());
    }

    @Test
    public void defaultConstructorGivesFreshUuids() {
        FhirBundleBuilder b = new FhirBundleBuilder();
        String first = b.build(sampleVisit()).get("id").asText();
        assertNotEquals(first, b.build(sampleVisit()).get("id").asText());
        assertEquals(36, first.length());
    }

    // Regenerate with: ABDM_WRITE_GOLDEN=1 ./gradlew :avni-server-api:test --tests '*FhirBundleBuilderTest' --offline
    @Test
    public void theSampleVisitMatchesTheGoldenFile() throws Exception {
        ObjectNode built = builder().build(sampleVisit());
        if (System.getenv("ABDM_WRITE_GOLDEN") != null) {
            Path path = Path.of(System.getProperty("user.dir"), "src/test/resources" + GOLDEN);
            Files.createDirectories(path.getParent());
            Files.writeString(path, AbdmJson.M.writerWithDefaultPrettyPrinter().writeValueAsString(built) + "\n", StandardCharsets.UTF_8);
        }
        try (InputStream in = getClass().getResourceAsStream(GOLDEN)) {
            assertNotNull("golden sample missing: " + GOLDEN, in);
            // Through text, so an int read back equals the long that was built.
            assertEquals(AbdmJson.M.readTree(in), AbdmJson.read(AbdmJson.write(built)));
        }
    }
}
