-- avni-server#1143. The privilege for changing an organisation's consent notice.
--
-- Deliberately no group_privilege insert. V1_389 auto-granted ManageCalendars to every non-admin
-- group on every organisation, which made the privilege a no-op because every user inherited it,
-- and V1_392 had to delete those rows. New privileges are opt-in via the User Groups screen, as
-- with V1_304 (Messaging), V1_379 (Share*) and V1_408 (EditApproval, EditRejection). A group with
-- all privileges passes without a row.
--
-- entity_type is NonTransaction, which is what makes it reachable by the Avni admin user
-- without a grant (PrivilegeRepository.isAllowedForAdmin), and what lists it with the other
-- organisation-level privileges on the User Groups screen (PrivilegeEntityType.NotMappedViaForms).
--
-- The Consent and ConsentWithdrawal form types need no statement here: form.form_type is free text,
-- and the mapping rule for them is in check_form_mapping_uniqueness in R__Functions.sql, the only
-- live copy of that function.
INSERT INTO privilege(uuid, name, entity_type, type, description, last_modified_date_time, created_date_time, is_voided)
VALUES (uuid_generate_v4(), 'Edit consent notice', 'NonTransaction', 'EditConsentNotice',
        'Ability to create and change the consent notice shown to beneficiaries', now(), now(), false);
