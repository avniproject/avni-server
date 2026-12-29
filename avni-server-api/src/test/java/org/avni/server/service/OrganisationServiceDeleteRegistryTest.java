package org.avni.server.service;

import org.junit.Test;
import org.mockito.Mockito;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.Assert.assertTrue;

public class OrganisationServiceDeleteRegistryTest {

    @Test
    public void txJpaTableListContainsAttendanceEntitiesInFkSafeOrder() throws Exception {
        List<String> list = invokeTableList("getTxJpaTableList");
        assertTrue("attendance_record must be in the transactional table list", list.contains("attendance_record"));
        assertTrue("session must be in the transactional table list", list.contains("session"));
        assertTrue("attendance_record must be deleted before session (FK attendance_record.session_id -> session.id)",
                list.indexOf("attendance_record") < list.indexOf("session"));
        assertTrue("attendance_record must be deleted before individual (FK on subject_id)",
                list.indexOf("attendance_record") < list.indexOf("individual"));
        assertTrue("session must be deleted before individual (FK on group_subject_id)",
                list.indexOf("session") < list.indexOf("individual"));
    }

    @Test
    public void metadataJpaTableListContainsCalendarAndAttendanceTypeInFkSafeOrder() throws Exception {
        List<String> list = invokeTableList("getMetadataJpaTableList");
        assertTrue("calendar_date_marker must be in the metadata table list", list.contains("calendar_date_marker"));
        assertTrue("calendar must be in the metadata table list", list.contains("calendar"));
        assertTrue("attendance_type must be in the metadata table list", list.contains("attendance_type"));
        assertTrue("calendar_date_marker must be deleted before calendar (FK calendar_date_marker.calendar_id -> calendar.id)",
                list.indexOf("calendar_date_marker") < list.indexOf("calendar"));
        assertTrue("attendance_type must be deleted before subject_type (FK attendance_type.subject_type_id -> subject_type.id)",
                list.indexOf("attendance_type") < list.indexOf("subject_type"));
    }

    @Test
    public void metadataJpaTableListContainsCustomCardConfigInFkSafeOrder() throws Exception {
        List<String> list = invokeTableList("getMetadataJpaTableList");
        assertTrue("custom_card_config must be in the metadata table list", list.contains("custom_card_config"));
        assertTrue("report_card must be deleted before custom_card_config (FK report_card.custom_card_config_id -> custom_card_config.id)",
                list.indexOf("report_card") < list.indexOf("custom_card_config"));
    }

    @Test
    public void metadataJpaTableListContainsDownloadableContentForOrgDeleteAndReset() throws Exception {
        List<String> list = invokeTableList("getMetadataJpaTableList");
        assertTrue("downloadable_content must be in the metadata table list (org delete/reset coverage)",
                list.contains("downloadable_content"));
    }

    @Test
    public void metadataJpaTableListContainsModelKeyForOrgDeleteAndReset() throws Exception {
        List<String> list = invokeTableList("getMetadataJpaTableList");
        assertTrue("model_key must be in the metadata table list (org delete/reset coverage)",
                list.contains("model_key"));
    }

    @Test
    public void metadataJpaTableListContainsOrgStorageCredentialForOrgDeleteAndReset() throws Exception {
        List<String> list = invokeTableList("getMetadataJpaTableList");
        assertTrue("org_storage_credential must be in the metadata table list (org delete/reset coverage)",
                list.contains("org_storage_credential"));
    }

    @Test
    public void metadataJpaTableListDeletesNoticesBeforeSubjectTypes() throws Exception {
        List<String> list = invokeTableList("getMetadataJpaTableList");
        assertTrue("published_consent_notice must be in the metadata table list", list.contains("published_consent_notice"));
        assertTrue("published_consent_notice must be deleted before consent_notice_version (FK consent_notice_version_id)",
                list.indexOf("published_consent_notice") < list.indexOf("consent_notice_version"));
        assertTrue("consent_notice_version must be deleted before subject_type (FK subject_type_id)",
                list.indexOf("consent_notice_version") < list.indexOf("subject_type"));
    }

    @Test
    public void metadataTableListDeletesNoticePartsBeforeVersionsAndTypes() throws Exception {
        List<String> list = invokeTableList("getMetadataJpaTableList");
        List<String> parts = List.of("consent_notice_purpose_link", "consent_notice_recipient", "consent_notice_purpose", "consent_personal_data_item");
        for (int i = 0; i < parts.size(); i++) {
            assertTrue(parts.get(i) + " must be in the metadata table list", list.contains(parts.get(i)));
            if (i > 0) assertTrue(parts.get(i - 1) + " before " + parts.get(i), list.indexOf(parts.get(i - 1)) < list.indexOf(parts.get(i)));
        }
        assertTrue("links reference encounter types, programmes and subject types",
                list.indexOf("consent_notice_purpose_link") < list.indexOf("operational_encounter_type"));
        assertTrue("purposes reference their version", list.indexOf("consent_notice_purpose") < list.indexOf("consent_notice_version"));
        assertTrue(list.indexOf("consent_notice_recipient") < list.indexOf("consent_notice_version"));
    }

    @Test
    public void txJpaTableListDeletesConsentsBeforeIndividualAndNotices() throws Exception {
        List<String> tx = invokeTableList("getTxJpaTableList");
        assertTrue("consent_withdrawal must be in the transactional table list", tx.contains("consent_withdrawal"));
        assertTrue("consent must be in the transactional table list", tx.contains("consent"));
        assertTrue("consent_withdrawal before consent (FK consent_id)", tx.indexOf("consent_withdrawal") < tx.indexOf("consent"));
        assertTrue("consent before individual (FK individual_id)", tx.indexOf("consent") < tx.indexOf("individual"));
        // Notices are metadata, and ImplementationService deletes transactional data before metadata.
        assertTrue("published notices are not transactional data", !tx.contains("published_consent_notice"));
        assertTrue(invokeTableList("getMetadataJpaTableList").contains("published_consent_notice"));
    }

    @SuppressWarnings("unchecked")
    private List<String> invokeTableList(String methodName) throws Exception {
        OrganisationService svc = Mockito.mock(OrganisationService.class, Mockito.CALLS_REAL_METHODS);
        Method m = OrganisationService.class.getDeclaredMethod(methodName);
        m.setAccessible(true);
        return (List<String>) m.invoke(svc);
    }
}
