package org.avni.server.service.consent;

import org.avni.server.application.OrganisationConfigSettingKey;
import org.avni.server.domain.Locale;
import org.avni.server.util.BadRequestError;
import org.avni.server.util.PhoneNumberUtil;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The rules for the organisation's data protection contact, kept in organisation config under
 * {@link #KEY}. Every field is required. Translations are optional (avniproject/avni-server#1156).
 */
public final class DataProtectionContactValidator {
    public static final String KEY = OrganisationConfigSettingKey.dataProtectionContact.name();
    public static final List<String> REQUIRED_FIELDS = List.of("publicName", "role", "name", "phone", "email", "staffTerm", "website");
    public static final List<String> TRANSLATABLE_FIELDS = List.of("publicName", "role", "staffTerm");
    private static final String TRANSLATIONS = "translations";
    // Not commons-validator: the bundled 1.4.1 knows only the domain endings of 2015 and refuses .app or .health.
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s.]+(\\.[^@\\s.]+)+$");
    private static final Pattern HOST = Pattern.compile("^[^.\\s]+(\\.[^.\\s]+)+$");

    private DataProtectionContactValidator() {
    }

    private static boolean isWebAddress(String website) {
        try {
            URI uri = new URI(website);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    && host != null && HOST.matcher(host).matches();
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /**
     * Throws BadRequestError("Data protection contact: ...") listing every problem. The contact cannot be
     * cleared, so null is refused.
     */
    public static void validate(Object contact, String region) {
        List<String> errors = new ArrayList<>();
        if (contact == null) {
            errors.add("contact is required");
        } else if (!(contact instanceof Map)) {
            errors.add("contact must be an object");
        } else {
            Map<?, ?> map = (Map<?, ?>) contact;
            for (String field : missingRequiredFields(contact)) {
                errors.add(field + " is required");
            }
            String email = text(map.get("email"));
            if (email != null && !EMAIL.matcher(email).matches()) {
                errors.add("email is not a valid email address");
            }
            String phone = text(map.get("phone"));
            if (phone != null && !PhoneNumberUtil.isValidPhoneNumber(phone, region)) {
                errors.add("phone is not a valid phone number");
            }
            String website = text(map.get("website"));
            if (website != null && !isWebAddress(website)) {
                errors.add("website is not a valid web address");
            }
            validateTranslations(map.get(TRANSLATIONS), errors);
        }
        if (!errors.isEmpty()) {
            throw new BadRequestError("Data protection contact: %s", String.join("; ", errors));
        }
    }

    /** Required fields that are absent or blank; never throws. */
    public static List<String> missingRequiredFields(Object contact) {
        if (!(contact instanceof Map)) {
            return REQUIRED_FIELDS;
        }
        Map<?, ?> map = (Map<?, ?>) contact;
        List<String> missing = new ArrayList<>();
        for (String field : REQUIRED_FIELDS) {
            if (text(map.get(field)) == null) {
                missing.add(field);
            }
        }
        return missing;
    }

    private static void validateTranslations(Object translations, List<String> errors) {
        if (translations == null) {
            return;
        }
        if (!(translations instanceof Map)) {
            errors.add("translations must be an object");
            return;
        }
        for (Map.Entry<?, ?> byLocale : ((Map<?, ?>) translations).entrySet()) {
            String localeName = String.valueOf(byLocale.getKey());
            if (!isLocale(localeName)) {
                errors.add("translations has an unknown locale " + localeName);
                continue;
            }
            if (!(byLocale.getValue() instanceof Map)) {
                errors.add("translations for " + localeName + " must be an object");
                continue;
            }
            for (Map.Entry<?, ?> byField : ((Map<?, ?>) byLocale.getValue()).entrySet()) {
                String field = String.valueOf(byField.getKey());
                if (!TRANSLATABLE_FIELDS.contains(field)) {
                    errors.add("translations for " + localeName + " cannot include " + field);
                } else if (!(byField.getValue() instanceof Map)) {
                    errors.add("translations for " + localeName + " " + field + " must be an object");
                }
            }
        }
    }

    private static boolean isLocale(String name) {
        try {
            Locale.valueOf(name);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String text(Object value) {
        if (!(value instanceof String)) {
            return null;
        }
        String trimmed = ((String) value).trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
