package org.avni.server.service.abdm.hiu;

import com.fasterxml.jackson.databind.JsonNode;
import org.avni.server.service.abdm.AbdmJson;
import org.avni.server.service.abdm.AbdmOrgContext;
import org.avni.server.service.abdm.hip.AbdmFlows;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

// The HIU's ABDM state (V1_413, V1_414), all rows role HIU. In abdm_consent a consent request is the row with no consent_id; each
// artefact granted under it is a row of its own carrying the request's consent_request_id. Plain JDBC, autocommitted per
// statement; organisation_id set here. Every lookup names the role: one organisation can be both HIP and HIU, and the
// two sides share consent and transaction ids.
@Component
public class AbdmHiuStore {
    public static final String ROLE = "HIU";

    private final NamedParameterJdbcTemplate jdbc;
    private final AbdmOrgContext orgContext;
    private final AbdmRecordCipher recordCipher;

    public AbdmHiuStore(NamedParameterJdbcTemplate jdbc, AbdmOrgContext orgContext, AbdmRecordCipher recordCipher) {
        this.jdbc = jdbc;
        this.orgContext = orgContext;
        this.recordCipher = recordCipher;
    }

    public record Consent(long id, String uuid, String consentRequestId, String consentId, String initRequestId,
                          String abhaAddress, String hipId, String hiuId, String purposeCode,
                          String hiTypes, Instant dateFrom, Instant dateTo, Instant dataEraseAt, String status,
                          String error, Instant createdAt, Instant updatedAt) {
    }

    public record Artefact(String consentRequestId, String consentId, String status, String dataFlowStatus, long records) {
    }

    public record DataFlow(long id, String uuid, String consentId, String transactionId, String requestId,
                           String encryptedPrivateKey, String publicKey, String nonce, Instant keyExpiry, String status,
                           Integer entries, String error) {
    }

    public record Record(String careContextReference, String hipId, String transactionId, Instant receivedAt,
                         Boolean checksumMatched, JsonNode bundle, String consentId) {
    }

    // A patient of this organisation an ABHA address belongs to (holdsIt), or once did (M1 abha_link and abha_event).
    public record Patient(String name, String abhaNumber, long subjectTypeId, boolean holdsIt) {
        // One patient of another subject type is enough: nothing tells which of them the records are about, and anyone can
        // type the address on a patient they may view.
        static boolean anyOutside(Collection<Long> viewableSubjectTypeIds, List<Patient> patients) {
            return patients.stream().anyMatch(p -> !viewableSubjectTypeIds.contains(p.subjectTypeId()));
        }
    }

    // One status a consent request (consentId null) or an artefact took, and when (V1_414 abdm_consent_status).
    public record StatusChange(String consentRequestId, String consentId, String status, Instant at) {
    }

    // A patient's Eka OID and subject, from the M1 abha_event table.
    public record EkaPatientRow(String ekaOid, String subjectUuid) {
    }

    // A consent update for a request id no request of ours carries yet (V1_414 abdm_parked_event).
    public record ParkedConsentUpdate(long id, String consentRequestId, String status, List<String> artefactIds) {
    }

    // ---- consent requests

    public void insertConsentRequest(String uuid, String abhaAddress, String hiuId, String purposeCode, String hiTypes,
                                     Instant dateFrom, Instant dateTo, Instant dataEraseAt, String initRequestId, String status) {
        jdbc.update("insert into abdm_consent (uuid, organisation_id, role, init_request_id, abha_address, hiu_id, purpose_code, hi_types, " +
                        "date_from, date_to, data_erase_at, status) values (:uuid, :org, 'HIU', :init, :address, :hiu, :purpose, :hiTypes, " +
                        "cast(:from as timestamptz), cast(:to as timestamptz), cast(:erase as timestamptz), :status)",
                params().addValue("uuid", uuid, Types.VARCHAR).addValue("init", initRequestId, Types.VARCHAR)
                        .addValue("address", abhaAddress, Types.VARCHAR).addValue("hiu", hiuId, Types.VARCHAR)
                        .addValue("purpose", purposeCode, Types.VARCHAR).addValue("hiTypes", hiTypes, Types.VARCHAR)
                        .addValue("from", AbdmFlows.iso(dateFrom), Types.VARCHAR).addValue("to", AbdmFlows.iso(dateTo), Types.VARCHAR)
                        .addValue("erase", AbdmFlows.iso(dataEraseAt), Types.VARCHAR).addValue("status", status, Types.VARCHAR));
        history("c.uuid = :uuid", params().addValue("uuid", uuid, Types.VARCHAR), status);
    }

    public Optional<Consent> findConsentRequestByInitRequest(String initRequestId) {
        if (initRequestId == null) return Optional.empty();
        return one(jdbc.query("select * from abdm_consent where organisation_id = :org and role = 'HIU' and consent_id is null and init_request_id = :init",
                params().addValue("init", initRequestId, Types.VARCHAR), CONSENT));
    }

    public Optional<Consent> findConsentRequest(String consentRequestId) {
        if (consentRequestId == null) return Optional.empty();
        return one(jdbc.query("select * from abdm_consent where organisation_id = :org and role = 'HIU' and consent_id is null and consent_request_id = :cr",
                params().addValue("cr", consentRequestId, Types.VARCHAR), CONSENT));
    }

    public Optional<Consent> findConsentRequestByUuid(String uuid) {
        if (uuid == null) return Optional.empty();
        return one(jdbc.query("select * from abdm_consent where organisation_id = :org and role = 'HIU' and consent_id is null and uuid = :uuid",
                params().addValue("uuid", uuid, Types.VARCHAR), CONSENT));
    }

    public void setConsentRequestId(long id, String consentRequestId, String status) {
        jdbc.update("update abdm_consent set consent_request_id = :cr, status = :status, error = null, updated_at = now() where organisation_id = :org and id = :id",
                params().addValue("id", id).addValue("cr", consentRequestId, Types.VARCHAR).addValue("status", status, Types.VARCHAR));
        history("c.id = :id", params().addValue("id", id), status);
    }

    // Only the id: the status is left as it is. Writing back a status read earlier undid a grant that landed meanwhile
    // (26 Oct: GRANTED, then REQUESTED again within the same second).
    public void mapConsentRequestId(long id, String consentRequestId) {
        jdbc.update("update abdm_consent set consent_request_id = :cr, updated_at = now() where organisation_id = :org and id = :id",
                params().addValue("id", id).addValue("cr", consentRequestId, Types.VARCHAR));
    }

    // Eka gave no clear answer to the create: it may have made the request, so it is neither failed nor sent again.
    public void markConsentUnknown(long id, String error) {
        jdbc.update("update abdm_consent set status = 'UNKNOWN', error = :error, updated_at = now() where organisation_id = :org and id = :id",
                params().addValue("id", id).addValue("error", error, Types.VARCHAR));
        history("c.id = :id", params().addValue("id", id), "UNKNOWN");
    }

    // Requests Eka gave no clear answer to, newest first.
    public List<Consent> unknownConsentRequests() {
        return jdbc.query("select * from abdm_consent where organisation_id = :org and role = 'HIU' and consent_id is null " +
                "and status = 'UNKNOWN' order by created_at desc, id desc", params(), CONSENT);
    }

    // An UNKNOWN request found at Eka: it carries the id and waits for the patient's answer. False when another path
    // settled it first.
    public boolean settleUnknownConsent(long id, String consentRequestId) {
        int updated = jdbc.update("update abdm_consent set consent_request_id = :cr, status = 'REQUESTED', error = null, updated_at = now() " +
                        "where organisation_id = :org and id = :id and status = 'UNKNOWN'",
                params().addValue("id", id).addValue("cr", consentRequestId, Types.VARCHAR));
        if (updated == 1) history("c.id = :id", params().addValue("id", id), "REQUESTED");
        return updated == 1;
    }

    public void failConsent(long id, String error) {
        jdbc.update("update abdm_consent set status = 'FAILED', error = :error, updated_at = now() where organisation_id = :org and id = :id",
                params().addValue("id", id).addValue("error", error, Types.VARCHAR));
        history("c.id = :id", params().addValue("id", id), "FAILED");
    }

    public int setConsentRequestStatus(String consentRequestId, String status) {
        int updated = jdbc.update("update abdm_consent set status = :status, updated_at = now() " +
                        "where organisation_id = :org and role = 'HIU' and consent_id is null and consent_request_id = :cr",
                params().addValue("cr", consentRequestId, Types.VARCHAR).addValue("status", status, Types.VARCHAR));
        history("c.consent_id is null and c.consent_request_id = :cr", params().addValue("cr", consentRequestId, Types.VARCHAR), status);
        return updated;
    }

    // Requests still waiting for the patient's answer under Eka's id, newest first: the only ones an ABDM id we do not
    // know yet can belong to. An answered request is filed under ABDM's id already.
    public List<Consent> waitingConsentRequests() {
        return jdbc.query("select * from abdm_consent where organisation_id = :org and role = 'HIU' and consent_id is null " +
                "and status = 'REQUESTED' and consent_request_id is not null order by created_at desc, id desc", params(), CONSENT);
    }

    public List<Consent> listConsentRequests() {
        return jdbc.query("select * from abdm_consent where organisation_id = :org and role = 'HIU' and consent_id is null order by created_at desc limit 200",
                params(), CONSENT);
    }

    // ---- parked consent updates

    public void parkConsentUpdate(String consentRequestId, String status, List<String> artefactIds) {
        String detail = AbdmJson.write(AbdmJson.M.createObjectNode().set("artefacts", AbdmJson.M.valueToTree(artefactIds == null ? List.of() : artefactIds)));
        jdbc.update("insert into abdm_parked_event (organisation_id, kind, reference, status, detail) " +
                        "values (:org, 'consent_update', :ref, :status, cast(:detail as jsonb))",
                params().addValue("ref", consentRequestId, Types.VARCHAR).addValue("status", status, Types.VARCHAR)
                        .addValue("detail", detail, Types.VARCHAR));
    }

    // Oldest first, so they are applied in the order they came.
    public List<ParkedConsentUpdate> parkedConsentUpdates(String consentRequestId) {
        if (consentRequestId == null) return new ArrayList<>();
        return jdbc.query("select id, reference, status, detail from abdm_parked_event where organisation_id = :org " +
                        "and kind = 'consent_update' and reference = :ref and resolved_at is null order by id",
                params().addValue("ref", consentRequestId, Types.VARCHAR),
                (rs, n) -> {
                    List<String> artefacts = new ArrayList<>();
                    JsonNode ids = AbdmJson.at(AbdmJson.read(rs.getString("detail")), "artefacts");
                    if (ids != null && ids.isArray()) ids.forEach(id -> artefacts.add(id.asText()));
                    return new ParkedConsentUpdate(rs.getLong("id"), rs.getString("reference"), rs.getString("status"), artefacts);
                });
    }

    // The ids updates are parked for, for the hourly retry, newest first so one that never matches holds back none parked
    // after it. One parked over a week ago is left: no request of ours took it.
    public List<String> parkedConsentRequestIds() {
        return jdbc.queryForList("select reference from abdm_parked_event where organisation_id = :org and kind = 'consent_update' " +
                "and resolved_at is null and created_at > now() - interval '7 days' group by reference order by max(id) desc limit 100",
                params(), String.class);
    }

    // Taken by one path only: two reaching the same update at once (the hourly run, a push, an approval, a webhook)
    // apply it once.
    public boolean claimParked(long id) {
        return jdbc.update("update abdm_parked_event set resolved_at = now() where organisation_id = :org and id = :id and resolved_at is null",
                params().addValue("id", id)) == 1;
    }

    // An update whose apply failed goes back for the next try.
    public void releaseParked(long id) {
        jdbc.update("update abdm_parked_event set resolved_at = null where organisation_id = :org and id = :id", params().addValue("id", id));
    }

    // The id an update naming this artefact is parked under, the newest when several.
    public Optional<String> parkedReferenceOf(String artefactId) {
        if (artefactId == null) return Optional.empty();
        return one(jdbc.queryForList("select reference from abdm_parked_event where organisation_id = :org and kind = 'consent_update' " +
                        "and resolved_at is null and detail -> 'artefacts' @> jsonb_build_array(cast(:artefact as text)) order by id desc limit 1",
                params().addValue("artefact", artefactId, Types.VARCHAR), String.class));
    }

    // ---- artefacts

    // An artefact notified twice keeps one row.
    public void upsertArtefact(String consentRequestId, String consentId, String abhaAddress, String hiuId, String status) {
        MapSqlParameterSource p = params().addValue("cr", consentRequestId, Types.VARCHAR).addValue("consentId", consentId, Types.VARCHAR)
                .addValue("address", abhaAddress, Types.VARCHAR).addValue("hiu", hiuId, Types.VARCHAR)
                .addValue("status", status, Types.VARCHAR);
        int updated = jdbc.update("update abdm_consent set consent_request_id = coalesce(:cr, consent_request_id), status = :status, " +
                "updated_at = now() where organisation_id = :org and role = 'HIU' and consent_id = :consentId", p);
        if (updated == 0) {
            jdbc.update("insert into abdm_consent (uuid, organisation_id, role, consent_request_id, consent_id, abha_address, hiu_id, status) " +
                    "values (:uuid, :org, 'HIU', :cr, :consentId, :address, :hiu, :status)", p.addValue("uuid", UUID.randomUUID().toString(), Types.VARCHAR));
        }
        history("c.consent_id = :consentId", params().addValue("consentId", consentId, Types.VARCHAR), status);
    }

    public Optional<Consent> findArtefact(String consentId) {
        if (consentId == null) return Optional.empty();
        return one(jdbc.query("select * from abdm_consent where organisation_id = :org and role = 'HIU' and consent_id = :consentId",
                params().addValue("consentId", consentId, Types.VARCHAR), CONSENT));
    }

    public void setArtefactStatus(Collection<String> consentIds, String status) {
        if (consentIds == null || consentIds.isEmpty()) return;
        jdbc.update("update abdm_consent set status = :status, updated_at = now() where organisation_id = :org and role = 'HIU' and consent_id in (:ids)",
                params().addValue("ids", consentIds).addValue("status", status, Types.VARCHAR));
        history("c.consent_id in (:ids)", params().addValue("ids", consentIds), status);
    }

    public List<Artefact> findArtefacts(Collection<String> consentRequestIds) {
        if (consentRequestIds == null || consentRequestIds.isEmpty()) return new ArrayList<>();
        return jdbc.query("select c.consent_request_id, c.consent_id, c.status, " +
                        "(select f.status from abdm_data_flow f where f.organisation_id = c.organisation_id and f.role = 'HIU' " +
                        "   and f.consent_id = c.consent_id order by f.created_at desc limit 1) as data_flow_status, " +
                        "(select count(*) from abdm_health_information h where h.organisation_id = c.organisation_id " +
                        "   and h.consent_id = c.consent_id) as records " +
                        "from abdm_consent c where c.organisation_id = :org and c.role = 'HIU' and c.consent_id is not null " +
                        "and c.consent_request_id in (:ids) order by c.id",
                params().addValue("ids", consentRequestIds),
                (rs, n) -> new Artefact(rs.getString("consent_request_id"), rs.getString("consent_id"), rs.getString("status"),
                        rs.getString("data_flow_status"), rs.getLong("records")));
    }

    // ---- data flows

    public long insertDataFlow(String consentId, String requestId, String encryptedPrivateKey, String publicKey, String nonce,
                               Instant keyExpiry, String status) {
        Long id = jdbc.queryForObject("insert into abdm_data_flow (uuid, organisation_id, role, consent_id, request_id, encrypted_private_key, " +
                        "public_key, nonce, key_expiry, status) values (:uuid, :org, 'HIU', :consentId, :req, :priv, :pub, :nonce, " +
                        "cast(:expiry as timestamptz), :status) returning id",
                params().addValue("uuid", UUID.randomUUID().toString(), Types.VARCHAR).addValue("consentId", consentId, Types.VARCHAR)
                        .addValue("req", requestId, Types.VARCHAR).addValue("priv", encryptedPrivateKey, Types.VARCHAR)
                        .addValue("pub", publicKey, Types.VARCHAR).addValue("nonce", nonce, Types.VARCHAR)
                        .addValue("expiry", AbdmFlows.iso(keyExpiry), Types.VARCHAR).addValue("status", status, Types.VARCHAR), Long.class);
        return id == null ? 0 : id;
    }

    // Newest first. The HIU keysets are kept as flows of a consent id of their own (EkaHiuService.KEYSET_CONSENT_ID).
    public List<DataFlow> findDataFlowsByConsent(String consentId) {
        if (consentId == null) return new ArrayList<>();
        return jdbc.query("select * from abdm_data_flow where organisation_id = :org and role = 'HIU' and consent_id = :consentId order by id desc",
                params().addValue("consentId", consentId, Types.VARCHAR), DATA_FLOW);
    }

    public Optional<DataFlow> findDataFlowByTransaction(String transactionId) {
        if (transactionId == null) return Optional.empty();
        return one(jdbc.query("select * from abdm_data_flow where organisation_id = :org and role = 'HIU' and transaction_id = :tx order by id desc",
                params().addValue("tx", transactionId, Types.VARCHAR), DATA_FLOW));
    }

    public void setTransaction(long id, String transactionId, String status, String error) {
        jdbc.update("update abdm_data_flow set transaction_id = coalesce(:tx, transaction_id), status = :status, error = :error, updated_at = now() " +
                        "where organisation_id = :org and id = :id",
                params().addValue("id", id).addValue("tx", transactionId, Types.VARCHAR).addValue("status", status, Types.VARCHAR)
                        .addValue("error", error, Types.VARCHAR));
    }

    public void finishDataFlow(long id, String status, int entries, String error) {
        jdbc.update("update abdm_data_flow set status = :status, entries = :entries, error = :error, updated_at = now() where organisation_id = :org and id = :id",
                params().addValue("id", id).addValue("status", status, Types.VARCHAR).addValue("entries", entries)
                        .addValue("error", error, Types.VARCHAR));
    }

    // ---- health information

    // Encrypted under AbdmRecordCipher's own key (AVNI-14); erased by eraseRecordsOfEndedConsents. Throws
    // AbdmRecordCipher.NoKeyException, storing nothing, when that key is not set.
    public void insertHealthInformation(long dataFlowId, String transactionId, String consentId, String hipId,
                                        String careContextReference, Boolean checksumMatched, String fhirBundleJson) {
        String encrypted = recordCipher.encrypt(fhirBundleJson);
        jdbc.update("insert into abdm_health_information (organisation_id, data_flow_id, transaction_id, consent_id, hip_id, " +
                        "care_context_reference, checksum_matched, fhir_bundle_encrypted) values (:org, :flow, :tx, :consentId, :hip, :ref, :matched, :bundle)",
                params().addValue("flow", dataFlowId).addValue("tx", transactionId, Types.VARCHAR)
                        .addValue("consentId", consentId, Types.VARCHAR).addValue("hip", hipId, Types.VARCHAR)
                        .addValue("ref", careContextReference, Types.VARCHAR).addValue("matched", checksumMatched, Types.BOOLEAN)
                        .addValue("bundle", encrypted, Types.VARCHAR));
    }

    // A webhook delivered twice, or a push in several parts, keeps one record per care context.
    public boolean hasHealthInformation(String transactionId, String careContextReference) {
        if (transactionId == null) return false;
        Integer count = jdbc.queryForObject("select count(*) from abdm_health_information where organisation_id = :org and transaction_id = :tx " +
                        "and care_context_reference is not distinct from :ref",
                params().addValue("tx", transactionId, Types.VARCHAR).addValue("ref", careContextReference, Types.VARCHAR), Integer.class);
        return count != null && count > 0;
    }

    // Read-only: the Eka OID of the latest live ABHA event (M1) naming one of these ABHA addresses.
    public Optional<EkaPatientRow> findEkaPatientByAbhaAddress(Collection<String> abhaAddresses) {
        List<String> addresses = abhaAddresses == null ? List.of() : abhaAddresses.stream().filter(a -> a != null && !a.isBlank())
                .map(a -> a.trim().toLowerCase(Locale.ROOT)).distinct().toList();
        if (addresses.isEmpty()) return Optional.empty();
        return one(jdbc.query("select eka_oid, subject_uuid from abha_event where organisation_id = :org and is_voided = false " +
                        "and eka_oid is not null and action <> 'removed' and lower(abha_address) in (:addresses) " +
                        "order by created_date_time desc, id desc limit 1",
                params().addValue("addresses", addresses),
                (rs, n) -> new EkaPatientRow(rs.getString("eka_oid"), rs.getString("subject_uuid"))));
    }

    // Every record received under the consent request's artefacts.
    public List<Record> records(String consentRequestId) {
        if (consentRequestId == null) return new ArrayList<>();
        return jdbc.query("select h.care_context_reference, h.hip_id, h.transaction_id, h.received_at, h.checksum_matched, h.fhir_bundle::text as fhir_bundle, " +
                        "h.fhir_bundle_encrypted, h.consent_id " +
                        "from abdm_health_information h join abdm_consent c on c.organisation_id = h.organisation_id and c.role = 'HIU' " +
                        "and c.consent_id = h.consent_id where h.organisation_id = :org and c.consent_request_id = :cr order by h.received_at, h.id",
                params().addValue("cr", consentRequestId, Types.VARCHAR),
                (rs, n) -> new Record(rs.getString("care_context_reference"), rs.getString("hip_id"), rs.getString("transaction_id"),
                        instant(rs, "received_at"), (Boolean) rs.getObject("checksum_matched"), bundleOf(rs), rs.getString("consent_id")));
    }

    // Rows from before V1_414 hold the bundle in plaintext; they go when their consent ends.
    private JsonNode bundleOf(ResultSet rs) throws SQLException {
        String encrypted = rs.getString("fhir_bundle_encrypted");
        return AbdmJson.read(encrypted != null ? recordCipher.decrypt(encrypted) : rs.getString("fhir_bundle"));
    }

    // By ABHA address as given (any case, suffix or not): the patients here who hold it or ever did, those holding it now
    // first. The address is an answer on a form, so two patients can hold one, and it can be changed or its patient deleted
    // while records received under it are still kept: AbhaLink has the present answer, the ABHA events what was found before.
    // A number's default address, its 14 digits, is matched to the number.
    public java.util.Map<String, List<Patient>> patientsByAbhaAddress(Collection<String> abhaAddresses) {
        java.util.Map<String, List<Patient>> out = new java.util.LinkedHashMap<>();
        if (abhaAddresses != null) for (String a : abhaAddresses) if (a != null) out.put(a, new ArrayList<>());
        if (out.isEmpty()) return out;
        java.util.Map<String, List<Patient>> byName = new java.util.HashMap<>();
        jdbc.query("select h.name_part, concat_ws(' ', i.first_name, i.middle_name, i.last_name) as name, h.abha_number, i.subject_type_id, " +
                        "(h.live and not i.is_voided) as holds_it from (" +
                        "select split_part(lower(abha_address), '@', 1) as name_part, individual_id, abha_number, not is_voided as live " +
                        "from abha_link where organisation_id = :org and split_part(lower(abha_address), '@', 1) in (:names) " +
                        "union all select abha_number, individual_id, abha_number, not is_voided " +
                        "from abha_link where organisation_id = :org and abha_number in (:names) " +
                        "union all select split_part(lower(e.abha_address), '@', 1), s.id, e.abha_number, false " +
                        "from abha_event e join individual s on s.uuid = e.subject_uuid and s.organisation_id = e.organisation_id " +
                        "where e.organisation_id = :org and split_part(lower(e.abha_address), '@', 1) in (:names) " +
                        "union all select e.abha_number, s.id, e.abha_number, false " +
                        "from abha_event e join individual s on s.uuid = e.subject_uuid and s.organisation_id = e.organisation_id " +
                        "where e.organisation_id = :org and e.abha_number in (:names)" +
                        ") h join individual i on i.id = h.individual_id order by holds_it desc, i.id",
                params().addValue("names", out.keySet().stream().map(AbdmHiuStore::namePart).collect(java.util.stream.Collectors.toSet())),
                rs -> {
                    byName.computeIfAbsent(rs.getString("name_part"), k -> new ArrayList<>()).add(new Patient(rs.getString("name"),
                            rs.getString("abha_number"), rs.getLong("subject_type_id"), rs.getBoolean("holds_it")));
                });
        out.replaceAll((address, none) -> byName.getOrDefault(namePart(address), none));
        return out;
    }

    private static String namePart(String abhaAddress) {
        return abhaAddress.trim().toLowerCase(Locale.ROOT).split("@", 2)[0];
    }

    // Each status the requests took, oldest first.
    public List<StatusChange> statusHistory(Collection<String> consentRequestIds) {
        if (consentRequestIds == null || consentRequestIds.isEmpty()) return new ArrayList<>();
        return jdbc.query("select c.consent_request_id, c.consent_id, s.status, s.changed_at from abdm_consent_status s " +
                        "join abdm_consent c on c.id = s.consent_row_id where s.organisation_id = :org and c.role = 'HIU' " +
                        "and c.consent_request_id in (:ids) order by s.changed_at, s.id",
                params().addValue("ids", consentRequestIds),
                (rs, n) -> new StatusChange(rs.getString("consent_request_id"), rs.getString("consent_id"), rs.getString("status"),
                        instant(rs, "changed_at")));
    }

    // What the patient granted, which may be narrower than what was asked: kept on the request and its artefacts.
    public void setGrantedTerms(String consentRequestId, String hiTypes, Instant dateFrom, Instant dateTo, Instant dataEraseAt) {
        jdbc.update("update abdm_consent set hi_types = coalesce(:hiTypes, hi_types), date_from = coalesce(cast(:from as timestamptz), date_from), " +
                        "date_to = coalesce(cast(:to as timestamptz), date_to), data_erase_at = coalesce(cast(:erase as timestamptz), data_erase_at), " +
                        "updated_at = now() where organisation_id = :org and role = 'HIU' and consent_request_id = :cr",
                params().addValue("cr", consentRequestId, Types.VARCHAR).addValue("hiTypes", hiTypes, Types.VARCHAR)
                        .addValue("from", AbdmFlows.iso(dateFrom), Types.VARCHAR).addValue("to", AbdmFlows.iso(dateTo), Types.VARCHAR)
                        .addValue("erase", AbdmFlows.iso(dataEraseAt), Types.VARCHAR));
    }

    // Organisations with an HIU consent still open (UNKNOWN may be open at Eka) or a received record still held, for the
    // hourly expiry and erase, which is owed whatever their switches. Across organisations: called by the job runner
    // before it acts as each.
    public List<Long> organisationsHoldingConsentsOrRecords() {
        return jdbc.queryForList("select organisation_id from abdm_consent where role = 'HIU' and status in ('REQUESTED', 'GRANTED', 'UNKNOWN') " +
                "union select organisation_id from abdm_health_information order by 1", new MapSqlParameterSource(), Long.class);
    }

    // Whether the organisation has an HIU consent still open or a received record still held. Names the organisation, as
    // the webhook asks it before acting as any.
    public boolean holdsConsentsOrRecords(long organisationId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from abdm_consent where organisation_id = :org and role = 'HIU' " +
                "and status in ('REQUESTED', 'GRANTED', 'UNKNOWN')) or exists (select 1 from abdm_health_information where organisation_id = :org)",
                new MapSqlParameterSource("org", organisationId), Boolean.class));
    }

    // Requests and artefacts past their erase date become EXPIRED (HIU_FLOW_301). Returns the requests expired.
    public int expireOverdueConsents() {
        Long organisationId = orgContext.organisationId();
        return organisationId == null ? 0 : expireOverdueConsents(organisationId);
    }

    // The same for the organisation named, needing no user.
    public int expireOverdueConsents(long organisationId) {
        int requests = jdbc.update("update abdm_consent set status = 'EXPIRED', updated_at = now() where organisation_id = :org and role = 'HIU' " +
                "and consent_id is null and status in ('GRANTED', 'REQUESTED', 'UNKNOWN') and data_erase_at is not null and data_erase_at < now()", params(organisationId));
        jdbc.update("update abdm_consent a set status = 'EXPIRED', updated_at = now() where a.organisation_id = :org and a.role = 'HIU' " +
                "and a.consent_id is not null and a.status = 'GRANTED' and ((a.data_erase_at is not null and a.data_erase_at < now()) " +
                "or exists (select 1 from abdm_consent r where r.organisation_id = a.organisation_id and r.role = 'HIU' and r.consent_id is null " +
                "   and r.consent_request_id = a.consent_request_id and r.status = 'EXPIRED'))", params(organisationId));
        history("c.status = 'EXPIRED'", params(organisationId), "EXPIRED");
        return requests;
    }

    // Records whose artefact is no longer granted, or whose request was withdrawn, refused, expired or is past its erase
    // date, are deleted (HIU_FLOW_202, HIU_FLOW_301, AVNI-14). Returns how many.
    public int eraseRecordsOfEndedConsents() {
        Long organisationId = orgContext.organisationId();
        return organisationId == null ? 0 : eraseRecordsOfEndedConsents(organisationId);
    }

    // The same for the organisation named, needing no user.
    public int eraseRecordsOfEndedConsents(long organisationId) {
        return jdbc.update("delete from abdm_health_information h where h.organisation_id = :org and (" +
                "not exists (select 1 from abdm_consent a where a.organisation_id = h.organisation_id and a.role = 'HIU' and a.consent_id = h.consent_id " +
                "   and a.status = 'GRANTED' and (a.data_erase_at is null or a.data_erase_at > now())) " +
                "or exists (select 1 from abdm_consent a join abdm_consent r on r.organisation_id = a.organisation_id and r.role = 'HIU' " +
                "   and r.consent_id is null and r.consent_request_id = a.consent_request_id " +
                "   where a.organisation_id = h.organisation_id and a.role = 'HIU' and a.consent_id = h.consent_id " +
                "   and (r.status in ('REVOKED', 'EXPIRED', 'DENIED') or (r.data_erase_at is not null and r.data_erase_at < now()))))", params(organisationId));
    }

    // An ending applied as EkaHiuService.apply applies it, for the organisation named, needing no user; it supersedes updates
    // parked earlier for its requests. False when it names what only a logged-in try can place: a request not held here, or
    // an artefact a parked grant will make. An artefact held nowhere else is ignored, as the logged-in path ignores it.
    public boolean endWithoutLogin(long organisationId, String consentRequestId, Collection<String> artefactIds, String status) {
        List<String> artefacts = artefactIds == null ? List.of() : artefactIds.stream().filter(a -> a != null && !a.isBlank()).distinct().toList();
        Set<String> requests = new LinkedHashSet<>();
        boolean whole = true;
        if (consentRequestId != null) {
            Boolean held = jdbc.queryForObject("select exists (select 1 from abdm_consent where organisation_id = :org and role = 'HIU' " +
                    "and consent_id is null and consent_request_id = :cr)", params(organisationId).addValue("cr", consentRequestId, Types.VARCHAR), Boolean.class);
            if (Boolean.TRUE.equals(held)) requests.add(consentRequestId);
            else whole = false;
        }
        if (!artefacts.isEmpty()) {
            List<Map<String, Object>> rows = jdbc.queryForList("select consent_id, consent_request_id from abdm_consent where organisation_id = :org " +
                    "and role = 'HIU' and consent_id in (:ids)", params(organisationId).addValue("ids", artefacts));
            if (consentRequestId == null) {
                Set<Object> held = new HashSet<>();
                rows.forEach(r -> {
                    held.add(r.get("consent_id"));
                    if (r.get("consent_request_id") != null) requests.add((String) r.get("consent_request_id"));
                });
                for (String artefact : artefacts) {
                    if (!held.contains(artefact) && awaitsParkedGrant(organisationId, artefact)) whole = false;
                }
            }
            jdbc.update("update abdm_consent set status = :status, updated_at = now() where organisation_id = :org and role = 'HIU' " +
                    "and consent_id in (:ids)", params(organisationId).addValue("ids", artefacts).addValue("status", status, Types.VARCHAR));
            history("c.consent_id in (:ids)", params(organisationId).addValue("ids", artefacts), status);
        }
        for (String request : requests) {
            jdbc.update("update abdm_consent set status = :status, updated_at = now() where organisation_id = :org and role = 'HIU' " +
                            "and consent_id is null and consent_request_id = :cr",
                    params(organisationId).addValue("cr", request, Types.VARCHAR).addValue("status", status, Types.VARCHAR));
            history("c.consent_id is null and c.consent_request_id = :cr", params(organisationId).addValue("cr", request, Types.VARCHAR), status);
            jdbc.update("update abdm_parked_event set resolved_at = now() where organisation_id = :org and kind = 'consent_update' " +
                    "and reference = :cr and resolved_at is null", params(organisationId).addValue("cr", request, Types.VARCHAR));
        }
        eraseRecordsOfEndedConsents(organisationId);
        return whole;
    }

    // Whether an update parked for the organisation names this artefact: its grant is still to be applied.
    private boolean awaitsParkedGrant(long organisationId, String artefactId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from abdm_parked_event where organisation_id = :org " +
                        "and kind = 'consent_update' and resolved_at is null and detail -> 'artefacts' @> jsonb_build_array(cast(:artefact as text)))",
                params(organisationId).addValue("artefact", artefactId, Types.VARCHAR), Boolean.class));
    }

    // One row in abdm_consent_status per change, keyed by the abdm_consent row so it survives the request id being mapped.
    private void history(String rowFilter, MapSqlParameterSource p, String status) {
        if (status == null) return;
        jdbc.update("insert into abdm_consent_status (organisation_id, consent_row_id, status) select c.organisation_id, c.id, :historyStatus " +
                        "from abdm_consent c where c.organisation_id = :org and c.role = 'HIU' and " + rowFilter + " and coalesce((select s.status " +
                        "from abdm_consent_status s where s.consent_row_id = c.id order by s.id desc limit 1), '') <> :historyStatus",
                p.addValue("historyStatus", status, Types.VARCHAR));
    }

    // ---- plumbing

    private MapSqlParameterSource params() {
        return new MapSqlParameterSource("org", orgContext.organisationId());
    }

    private static MapSqlParameterSource params(long organisationId) {
        return new MapSqlParameterSource("org", organisationId);
    }

    private static <T> Optional<T> one(List<T> rows) {
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }

    private static final RowMapper<Consent> CONSENT = (rs, n) -> new Consent(rs.getLong("id"), rs.getString("uuid"),
            rs.getString("consent_request_id"), rs.getString("consent_id"), rs.getString("init_request_id"),
            rs.getString("abha_address"), rs.getString("hip_id"), rs.getString("hiu_id"),
            rs.getString("purpose_code"), rs.getString("hi_types"), instant(rs, "date_from"), instant(rs, "date_to"),
            instant(rs, "data_erase_at"), rs.getString("status"),
            rs.getString("error"), instant(rs, "created_at"), instant(rs, "updated_at"));

    private static final RowMapper<DataFlow> DATA_FLOW = (rs, n) -> new DataFlow(rs.getLong("id"), rs.getString("uuid"),
            rs.getString("consent_id"), rs.getString("transaction_id"), rs.getString("request_id"),
            rs.getString("encrypted_private_key"), rs.getString("public_key"), rs.getString("nonce"), instant(rs, "key_expiry"),
            rs.getString("status"), nullableInt(rs, "entries"), rs.getString("error"));
}
