package org.avni.server.service.consent;

import org.avni.server.domain.JsonObject;
import org.avni.server.util.BadRequestError;
import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class DataProtectionContactValidatorTest {
    private static Map<String, Object> completeContact() {
        Map<String, Object> contact = new HashMap<>();
        contact.put("publicName", "Example Trust");
        contact.put("role", "Data Protection Officer");
        contact.put("name", "A. Person");
        contact.put("phone", "9876543210");
        contact.put("email", "dpo@example.org");
        contact.put("staffTerm", "our team");
        contact.put("website", "https://example.org");
        return contact;
    }

    private static String refusalOf(Object contact) {
        try {
            DataProtectionContactValidator.validate(contact, "IN");
        } catch (BadRequestError e) {
            return e.getMessage();
        }
        fail("expected the contact to be refused");
        return null;
    }

    @Test
    public void aCompleteContactPasses() {
        DataProtectionContactValidator.validate(completeContact(), "IN");
    }

    @Test
    public void aContactSavedAsJsonObjectPasses() {
        DataProtectionContactValidator.validate(new JsonObject(completeContact()), "IN");
    }

    @Test
    public void nullIsRefusedBecauseTheContactCannotBeCleared() {
        assertTrue(refusalOf(null).contains("is required"));
    }

    @Test
    public void anEmptyObjectIsRefusedNamingEveryField() {
        String message = refusalOf(new HashMap<>());
        for (String field : DataProtectionContactValidator.REQUIRED_FIELDS) {
            assertTrue(message, message.contains(field + " is required"));
        }
    }

    @Test
    public void aMissingRequiredFieldIsRefusedByName() {
        Map<String, Object> contact = completeContact();
        contact.remove("role");
        contact.put("staffTerm", "  ");
        String message = refusalOf(contact);
        assertTrue(message, message.contains("role is required"));
        assertTrue(message, message.contains("staffTerm is required"));
    }

    @Test
    public void aMissingWebsiteIsRefused() {
        Map<String, Object> contact = completeContact();
        contact.remove("website");
        assertTrue(refusalOf(contact).contains("website is required"));
    }

    @Test
    public void anInvalidWebsiteIsRefused() {
        Map<String, Object> contact = completeContact();
        contact.put("website", "not a url");
        assertTrue(refusalOf(contact).contains("website is not a valid web address"));
        contact.put("website", "ftp://example.org");
        assertTrue(refusalOf(contact).contains("website is not a valid web address"));
    }

    // The bundled commons-validator (1.4.1) knows only the domain endings of 2015, so .app and .health would be refused.
    @Test
    public void aWebsiteOrEmailOnANewerDomainEndingPasses() {
        Map<String, Object> contact = completeContact();
        contact.put("website", "https://abc.app");
        contact.put("email", "dpo@abc.health");
        DataProtectionContactValidator.validate(contact, "IN");
        contact.put("website", "https://www.abc.health/privacy");
        contact.put("email", "a@b.app");
        DataProtectionContactValidator.validate(contact, "IN");
    }

    @Test
    public void aWebsiteWithNoHostIsRefused() {
        Map<String, Object> contact = completeContact();
        contact.put("website", "https://");
        assertTrue(refusalOf(contact).contains("website is not a valid web address"));
        contact.put("website", "https://nodot");
        assertTrue(refusalOf(contact).contains("website is not a valid web address"));
    }

    @Test
    public void anEmailWithSpacesOrNoDomainEndingIsRefused() {
        Map<String, Object> contact = completeContact();
        contact.put("email", "dpo @example.org");
        assertTrue(refusalOf(contact).contains("email is not a valid email address"));
        contact.put("email", "dpo@example");
        assertTrue(refusalOf(contact).contains("email is not a valid email address"));
    }

    @Test
    public void aMalformedEmailIsRefused() {
        Map<String, Object> contact = completeContact();
        contact.put("email", "dpo@");
        assertTrue(refusalOf(contact).contains("email is not a valid email address"));
    }

    @Test
    public void aMalformedPhoneIsRefused() {
        Map<String, Object> contact = completeContact();
        contact.put("phone", "12345");
        assertTrue(refusalOf(contact).contains("phone is not a valid phone number"));
    }

    @Test
    public void aContactThatIsNotAnObjectIsRefused() {
        assertTrue(refusalOf("just a string").contains("must be an object"));
    }

    @Test
    public void aPercentSignInAValueDoesNotBreakTheMessage() {
        Map<String, Object> contact = completeContact();
        contact.put("email", "100%s@");
        assertTrue(refusalOf(contact).contains("email is not a valid email address"));
    }

    @Test
    public void aTranslationForAnUnknownLocaleOrFieldIsRefused() {
        Map<String, Object> contact = completeContact();
        Map<String, Object> text = new HashMap<>();
        text.put("text", "x");
        text.put("source", "y");
        contact.put("translations", map("xx_IN", map("role", text)));
        assertTrue(refusalOf(contact).contains("xx_IN"));

        contact.put("translations", map("hi_IN", map("email", text)));
        String message = refusalOf(contact);
        assertTrue(message, message.contains("email"));
        assertTrue(message, message.contains("hi_IN"));
    }

    @Test
    public void translationsAreOptionalAndOfTheThreeTypedFieldsPass() {
        Map<String, Object> contact = completeContact();
        Map<String, Object> text = new HashMap<>();
        text.put("text", "x");
        text.put("source", "Data Protection Officer");
        contact.put("translations", map("hi_IN", map("role", text)));
        DataProtectionContactValidator.validate(contact, "IN");
    }

    @Test
    public void missingRequiredFieldsListsBlankAndAbsent() {
        Map<String, Object> contact = completeContact();
        contact.remove("role");
        contact.put("staffTerm", "  ");
        assertEquals(Arrays.asList("role", "staffTerm"), DataProtectionContactValidator.missingRequiredFields(contact));
        assertEquals(DataProtectionContactValidator.REQUIRED_FIELDS, DataProtectionContactValidator.missingRequiredFields(null));
        assertTrue(DataProtectionContactValidator.missingRequiredFields(completeContact()).isEmpty());
    }

    private static Map<String, Object> map(String key, Object value) {
        Map<String, Object> m = new HashMap<>();
        m.put(key, value);
        return m;
    }
}
