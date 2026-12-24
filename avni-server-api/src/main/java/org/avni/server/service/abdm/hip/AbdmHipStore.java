package org.avni.server.service.abdm.hip;

import org.avni.server.service.abdm.AbdmJson;
import org.avni.server.service.abdm.AbdmOrgContext;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

// The HIP's ABDM state (V1_413): care contexts, patient-led link requests, and a record of each data request Eka relayed.
// Plain JDBC, one autocommitted statement each, so a correlation row is visible to the webhook thread as soon as it is
// written. organisation_id is set here: the Hibernate interceptor does not see these statements.
@Component
public class AbdmHipStore {
    public static final String ROLE = "HIP";

    private final NamedParameterJdbcTemplate jdbc;
    private final AbdmOrgContext orgContext;

    public AbdmHipStore(NamedParameterJdbcTemplate jdbc, AbdmOrgContext orgContext) {
        this.jdbc = jdbc;
        this.orgContext = orgContext;
    }

    public record CareContext(long id, String uuid, long individualId, String hipId, String patientReference, String reference,
                              String display, String hiType, String status, String linkMode, String linkRequestId,
                              String error, Instant updatedAt) {
    }

    // A care context to be: an encounter's uuid and its display.
    public record NewCareContext(String reference, String display) {
    }

    public record LinkRequest(long id, String transactionId, String linkReference, Long individualId, String abhaAddress,
                              List<String> careContextRefs, String status, Instant expiresAt, String hipId) {
    }

    public record Subject(long id, String uuid, String name) {
    }

    public record Candidate(long id, String uuid, String name) {
    }

    public record PatientRow(String subjectUuid, String name, String abhaNumber, String abhaAddress, long encounters, long linked) {
    }

    // ---- subjects

    private static final String NAME = "concat_ws(' ', i.first_name, i.middle_name, i.last_name)";

    public Optional<Subject> findSubjectById(long individualId) {
        return one(jdbc.query("select i.id, i.uuid, " + NAME + " as name from individual i where i.id = :id",
                params().addValue("id", individualId), SUBJECT));
    }

    public Optional<Subject> findSubjectByUuid(String uuid) {
        return one(jdbc.query("select i.id, i.uuid, " + NAME + " as name from individual i where i.uuid = :uuid and i.is_voided = false",
                params().addValue("uuid", uuid, Types.VARCHAR), SUBJECT));
    }

    // Unindexed: a lower() scan of the organisation's ABHA links, made by discovery and the HIU's patient lookups, never on a save.
    public List<Subject> findSubjectsByAbhaAddress(String abhaAddress, String suffix) {
        return jdbc.query("select i.id, i.uuid, " + NAME + " as name from abha_link l join individual i on i.id = l.individual_id " +
                        "where l.organisation_id = :org and l.is_voided = false and i.is_voided = false " +
                        "and (lower(l.abha_address) = lower(:address) or lower(l.abha_address || :suffix) = lower(:address)) order by i.id",
                params().addValue("address", abhaAddress, Types.VARCHAR).addValue("suffix", suffix == null ? "" : suffix, Types.VARCHAR),
                SUBJECT);
    }

    public List<Subject> findSubjectsByAbhaNumber(String digits) {
        return jdbc.query("select i.id, i.uuid, " + NAME + " as name from abha_link l join individual i on i.id = l.individual_id " +
                        "where l.organisation_id = :org and l.is_voided = false and i.is_voided = false and l.abha_number = :number order by i.id",
                params().addValue("number", digits, Types.VARCHAR), SUBJECT);
    }

    // Narrowed in the query, not after it: the list stops at 500, and one narrowed later would come out short.
    public List<PatientRow> patientsWithAbha(String hipId, Collection<Long> subjectTypeIds) {
        if (subjectTypeIds.isEmpty()) return List.of();
        return jdbc.query("select i.uuid, " + NAME + " as name, l.abha_number, l.abha_address, " +
                        "(select count(*) from encounter e where e.individual_id = i.id and e.is_voided = false " +
                        "   and e.encounter_date_time is not null and e.cancel_date_time is null) as encounters, " +
                        "(select count(*) from abdm_care_context c where c.organisation_id = l.organisation_id and c.individual_id = i.id " +
                        "   and c.hip_id = :hip and c.status = 'LINKED') as linked " +
                        "from abha_link l join individual i on i.id = l.individual_id " +
                        "where l.organisation_id = :org and l.is_voided = false and i.is_voided = false " +
                        "and i.subject_type_id in (:subjectTypes) order by i.first_name, i.last_name limit 500",
                params().addValue("hip", hipId, Types.VARCHAR).addValue("subjectTypes", subjectTypeIds),
                (rs, n) -> new PatientRow(rs.getString("uuid"), rs.getString("name"), rs.getString("abha_number"),
                        rs.getString("abha_address"), rs.getLong("encounters"), rs.getLong("linked")));
    }

    // ---- the link queue (AbdmHousekeepingJob.linkQueuedVisits)

    // Eka's link webhook comes within minutes; a link it has said nothing about for half an hour is tried again, and each
    // later unanswered one waits twice as long as the last, so an outage of hours does not use up the tries.
    public static final Duration LINK_ANSWER_DEADLINE = Duration.ofMinutes(30);
    // A try that may pass later waits an hour, then twice as long each time; the sixth, about a day and a half on, gives up.
    public static final int LINK_ATTEMPTS = 6;
    static final Duration LINK_RETRY_WAIT = Duration.ofHours(1);

    // Why a visit voided, cancelled, or of an enrolment voided, is given up: it is no longer the patient's to share.
    public static final String VISIT_REMOVED = "The visit was removed";
    // Statuses of a visit not yet linked nor being linked, which a removed visit leaves; one Eka may be linking is Eka's.
    private static final String NOT_YET_SENT = "('PENDING', 'QUEUED', 'FAILED', 'AWAITING_VERIFIED_ABHA')";
    // A visit's care context whose visit is still the patient's, read as AbdmHipLinkingService.visits reads it: done, not
    // cancelled, not voided, in an enrolment not voided. Another record type is not a visit.
    private static final String VISIT_IS_CURRENT = "(c.hi_type <> '" + AbdmHipLinkingService.HI_TYPE + "' " +
            "or exists (select 1 from encounter e where e.uuid = c.reference and e.individual_id = c.individual_id and not e.is_voided " +
            "  and e.encounter_date_time is not null and e.cancel_date_time is null) " +
            "or exists (select 1 from program_encounter pe join program_enrolment pen on pen.id = pe.program_enrolment_id " +
            "  where pe.uuid = c.reference and pen.individual_id = c.individual_id and not pe.is_voided and not pen.is_voided " +
            "  and pe.encounter_date_time is not null and pe.cancel_date_time is null))";

    // Queued on save, or failed in a way a later try may not and past its wait.
    private static final String DUE = "(c.status = 'QUEUED' or (c.status = 'FAILED' and (c.next_attempt_at is null or c.next_attempt_at <= now())))";

    // Ends the reason of every visit given up when its tries ran out, and of no other: what requeueGivenUp takes back.
    private static final String GIVEN_UP_AFTER = "; given up after ";

    // One more try that did not settle the link: FAILED until the next, waiting twice as long as the last; FAILED_FINAL,
    // with the count, at the cap.
    private static final String COUNTED_FAILURE = "attempts = c.attempts + 1, " +
            "status = case when c.attempts + 1 >= :maxAttempts then 'FAILED_FINAL' else 'FAILED' end, " +
            "error = case when c.attempts + 1 >= :maxAttempts then :error || '" + GIVEN_UP_AFTER + "' || (c.attempts + 1) || ' tries' else :error end, " +
            "next_attempt_at = now() + make_interval(secs => :firstWait * power(2, least(c.attempts, 20))), updated_at = now()";

    // Patients with visits due, longest waiting first; a removed patient is never taken.
    public List<String> subjectsToLink(String hipId, int limit) {
        return jdbc.queryForList("select i.uuid from abdm_care_context c join individual i on i.id = c.individual_id " +
                        "where c.organisation_id = :org and c.hip_id = :hip and i.is_voided = false and " + DUE + " " +
                        "group by i.uuid order by min(c.updated_at), i.uuid limit :limit",
                params().addValue("hip", hipId, Types.VARCHAR).addValue("limit", limit), String.class);
    }

    // The patient's visits under this HIP ID that are due, for the job to link.
    public List<CareContext> findCareContextsDue(long individualId, String hipId) {
        return jdbc.query("select * from abdm_care_context c where c.organisation_id = :org and c.individual_id = :ind and c.hip_id = :hip and " +
                        DUE + " order by c.id",
                params().addValue("ind", individualId).addValue("hip", hipId, Types.VARCHAR), CARE_CONTEXT);
    }

    // Before each run: a link Eka took and has said nothing about past its wait (the deadline, doubled for each earlier
    // try) is queued again, counted as a try, whether Avni or the patient's app asked for it, so none shows as being
    // linked for ever; one Eka may have taken while failing for everyone is queued again past its deadline with no try
    // counted (awaitLinkAnswer); a removed patient's waiting visits are given up, and so are waiting visits no longer the
    // patient's (voided or cancelled since they were queued), so none is linked and none holds the queue.
    public void settleLinkQueue(String hipId) {
        jdbc.update("update abdm_care_context c set attempts = c.attempts + 1, " +
                        "status = case when c.attempts + 1 >= :maxAttempts then 'FAILED_FINAL' else 'QUEUED' end, " +
                        "error = case when c.attempts + 1 >= :maxAttempts then 'Eka never said whether it linked them" + GIVEN_UP_AFTER + "' " +
                        "  || (c.attempts + 1) || ' tries' else 'Eka gave no answer about the link; queued again' end, " +
                        "next_attempt_at = null, updated_at = now() " +
                        "where c.organisation_id = :org and c.hip_id = :hip and c.status = 'LINK_REQUESTED' " +
                        "and c.next_attempt_at is null and c.updated_at < now() - make_interval(secs => :deadline * power(2, least(c.attempts, 20)))",
                params().addValue("hip", hipId, Types.VARCHAR).addValue("maxAttempts", LINK_ATTEMPTS)
                        .addValue("deadline", LINK_ANSWER_DEADLINE.toSeconds()));
        jdbc.update("update abdm_care_context c set status = 'QUEUED', error = 'Eka gave no clear answer about the link; queued again', " +
                        "next_attempt_at = null, updated_at = now() " +
                        "where c.organisation_id = :org and c.hip_id = :hip and c.status = 'LINK_REQUESTED' and c.next_attempt_at <= now()",
                params().addValue("hip", hipId, Types.VARCHAR));
        jdbc.update("update abdm_care_context c set status = 'FAILED_FINAL', error = 'The patient was removed', updated_at = now() " +
                        "from individual i where i.id = c.individual_id and i.is_voided = true and c.organisation_id = :org " +
                        "and c.hip_id = :hip and c.status in ('QUEUED', 'FAILED', 'AWAITING_VERIFIED_ABHA')",
                params().addValue("hip", hipId, Types.VARCHAR));
        jdbc.update("update abdm_care_context c set status = 'FAILED_FINAL', error = :removed, next_attempt_at = null, updated_at = now() " +
                        "where c.organisation_id = :org and c.hip_id = :hip and c.status in ('QUEUED', 'FAILED', 'AWAITING_VERIFIED_ABHA') " +
                        "and not " + VISIT_IS_CURRENT,
                params().addValue("hip", hipId, Types.VARCHAR).addValue("removed", VISIT_REMOVED, Types.VARCHAR));
    }

    // Visits found no longer the patient's (voided, cancelled) by the Link button, the job or the save that removed them:
    // given up under these HIP IDs while not yet linked nor being linked.
    public void giveUpRemovedVisits(Collection<String> hipIds, Collection<String> references) {
        if (hipIds == null || hipIds.isEmpty() || references == null || references.isEmpty()) return;
        jdbc.update("update abdm_care_context set status = 'FAILED_FINAL', error = :removed, next_attempt_at = null, updated_at = now() " +
                        "where organisation_id = :org and hip_id in (:hips) and reference in (:refs) and status in " + NOT_YET_SENT,
                params().addValue("hips", hipIds).addValue("refs", references).addValue("removed", VISIT_REMOVED, Types.VARCHAR));
    }

    // A patient whose visits could not be linked, in a way a later try may not: counted, and tried again after the wait.
    public void failQueued(String subjectUuid, String hipId, String reason) {
        jdbc.update("update abdm_care_context c set " + COUNTED_FAILURE + " from individual i " +
                        "where i.id = c.individual_id and i.uuid = :uuid and c.organisation_id = :org and c.hip_id = :hip " +
                        "and c.status in ('QUEUED', 'FAILED')",
                counted(reason).addValue("uuid", subjectUuid, Types.VARCHAR).addValue("hip", hipId, Types.VARCHAR));
    }

    // A patient whose ABHA Eka has not verified: their visits wait, untried, for a verified one (requeueForVerifiedAbha).
    // The database's time, for a write that must move only rows unchanged since then (awaitVerifiedAbha).
    public Instant databaseNow() {
        return jdbc.queryForObject("select now()", new MapSqlParameterSource(), Timestamp.class).toInstant();
    }

    // Only rows unchanged since lookedAt, when the job found no verified ABHA: a visit queued again meanwhile by a verified
    // ABHA being saved stays queued.
    public void awaitVerifiedAbha(String subjectUuid, String hipId, String reason, Instant lookedAt) {
        jdbc.update("update abdm_care_context c set status = 'AWAITING_VERIFIED_ABHA', error = :reason, next_attempt_at = null, updated_at = now() " +
                        "from individual i where i.id = c.individual_id and i.uuid = :uuid and c.organisation_id = :org and c.hip_id = :hip " +
                        "and c.status in ('QUEUED', 'FAILED') and c.updated_at < :lookedAt",
                params().addValue("uuid", subjectUuid, Types.VARCHAR).addValue("hip", hipId, Types.VARCHAR)
                        .addValue("reason", reason, Types.VARCHAR).addValue("lookedAt", Timestamp.from(lookedAt)));
    }

    // The patient's ABHA is verified now: their visits waiting for that, or failed or given up for want of it, are queued
    // afresh under every HIP ID. Their other queued or failed visits are touched first: that locks them, so a job about to
    // set them waiting (awaitVerifiedAbha) blocks, and once this commits finds them changed since it looked and leaves
    // them. Returns how many were queued afresh.
    public int requeueForVerifiedAbha(String subjectUuid) {
        MapSqlParameterSource p = params().addValue("uuid", subjectUuid, Types.VARCHAR).addValue("noEkaId", AbdmHipLinkingService.NO_EKA_ID, Types.VARCHAR);
        jdbc.update("update abdm_care_context c set updated_at = now() from individual i where i.id = c.individual_id and i.uuid = :uuid " +
                "and c.organisation_id = :org and c.status in ('QUEUED', 'FAILED') and c.updated_at < now()", p);
        return jdbc.update("update abdm_care_context c set status = 'QUEUED', attempts = 0, error = null, next_attempt_at = null, updated_at = now() " +
                        "from individual i where i.id = c.individual_id and i.uuid = :uuid and c.organisation_id = :org " +
                        "and (" + WAITING_FOR_VERIFIED_ABHA + ")", p);
    }

    // A visit waiting for a verified ABHA, or failed or given up for want of one.
    private static final String WAITING_FOR_VERIFIED_ABHA = "c.status = 'AWAITING_VERIFIED_ABHA' or " +
            "(c.status in ('FAILED', 'FAILED_FINAL') and position(:noEkaId in coalesce(c.error, '')) = 1)";

    // For a save of the patient that left their ABHA as it was: whether any visit of theirs waits for a verified ABHA.
    public boolean hasVisitsWaitingForVerifiedAbha(long individualId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from abdm_care_context c where c.organisation_id = :org " +
                        "and c.individual_id = :ind and (" + WAITING_FOR_VERIFIED_ABHA + "))",
                params().addValue("ind", individualId).addValue("noEkaId", AbdmHipLinkingService.NO_EKA_ID, Types.VARCHAR), Boolean.class));
    }

    // A patient Avni cannot link (removed, a verified ABHA with neither address nor number): no later try changes that.
    public void failQueuedForGood(String subjectUuid, String hipId, String reason) {
        jdbc.update("update abdm_care_context c set status = 'FAILED_FINAL', error = :reason, next_attempt_at = null, updated_at = now() " +
                        "from individual i where i.id = c.individual_id and i.uuid = :uuid and c.organisation_id = :org and c.hip_id = :hip " +
                        "and c.status in ('QUEUED', 'FAILED')",
                params().addValue("uuid", subjectUuid, Types.VARCHAR).addValue("hip", hipId, Types.VARCHAR)
                        .addValue("reason", reason, Types.VARCHAR));
    }

    // A link call that failed in a way a later try may not, for its visits still LINK_REQUESTED: counted, tried again later.
    public void failLinkRequest(String linkRequestId, String error) {
        jdbc.update("update abdm_care_context c set " + COUNTED_FAILURE + " " +
                        "where c.organisation_id = :org and c.link_request_id = :req and c.status = 'LINK_REQUESTED'",
                counted(error).addValue("req", linkRequestId, Types.VARCHAR));
    }

    // Eka failed as it would for any patient and may have taken the link (a server error, or no answer to a call it
    // received): the visits still LINK_REQUESTED wait for its webhook, and are queued again after the deadline with no try
    // counted (settleLinkQueue). A LINKED its webhook already gave stays.
    public void awaitLinkAnswer(String linkRequestId, String error) {
        jdbc.update("update abdm_care_context set error = :error, next_attempt_at = now() + make_interval(secs => :deadline), updated_at = now() " +
                        "where organisation_id = :org and link_request_id = :req and status = 'LINK_REQUESTED'",
                params().addValue("req", linkRequestId, Types.VARCHAR).addValue("error", error, Types.VARCHAR)
                        .addValue("deadline", LINK_ANSWER_DEADLINE.toSeconds()));
    }

    // Eka failed as it would for any patient and took nothing (its login, 401, 403, a call never made): the visits still
    // LINK_REQUESTED are queued again with no try counted, behind the patients already waiting.
    public void putBackLinkRequest(String linkRequestId, String error) {
        jdbc.update("update abdm_care_context set status = 'QUEUED', error = :error, next_attempt_at = null, updated_at = now() " +
                        "where organisation_id = :org and link_request_id = :req and status = 'LINK_REQUESTED'",
                params().addValue("req", linkRequestId, Types.VARCHAR).addValue("error", error, Types.VARCHAR));
    }

    // The status page's requeue: visits given up when their tries ran out, under these HIP IDs, are queued afresh. Eka
    // failing for everyone used them up; a visit Eka refused, one removed, and a removed patient's are never taken back.
    // Returns how many were queued.
    public int requeueGivenUp(Collection<String> hipIds) {
        if (hipIds == null || hipIds.isEmpty()) return 0;
        return jdbc.update("update abdm_care_context c set status = 'QUEUED', attempts = 0, error = null, next_attempt_at = null, updated_at = now() " +
                        "from individual i where i.id = c.individual_id and i.is_voided = false and c.organisation_id = :org " +
                        "and c.hip_id in (:hips) and c.status = 'FAILED_FINAL' and position(:givenUp in coalesce(c.error, '')) > 0 " +
                        "and " + VISIT_IS_CURRENT,
                params().addValue("hips", hipIds).addValue("givenUp", GIVEN_UP_AFTER, Types.VARCHAR));
    }

    // {status: how many} of the organisation's visits, for the admin page's status.
    public Map<String, Long> linkQueueCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        jdbc.query("select status, count(*) as n from abdm_care_context where organisation_id = :org group by status order by status",
                params(), rs -> {
                    counts.put(rs.getString("status"), rs.getLong("n"));
                });
        return counts;
    }

    // The organisation's shares (HIP data flows) that ended FAILED since the time given, for the admin page's status.
    public long failedSharesSince(Instant since) {
        return sharesSince("FAILED", since);
    }

    // The organisation's shares Eka never answered, so may have taken, since the time given, for the admin page's status.
    public long unansweredSharesSince(Instant since) {
        return sharesSince("UNANSWERED", since);
    }

    // Whether a share of this transaction was sent, or may have been: a later try must not post it again.
    public boolean shareSent(String transactionId) {
        if (transactionId == null) return false;
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from abdm_data_flow where organisation_id = :org and role = 'HIP' " +
                "and transaction_id = :tx and status in ('TRANSFERRED', 'UNANSWERED'))", params().addValue("tx", transactionId, Types.VARCHAR), Boolean.class));
    }

    private long sharesSince(String status, Instant since) {
        Long shares = jdbc.queryForObject("select count(*) from abdm_data_flow where organisation_id = :org and role = 'HIP' " +
                "and status = :status and updated_at >= :since", params().addValue("status", status, Types.VARCHAR)
                .addValue("since", Timestamp.from(since)), Long.class);
        return shares == null ? 0 : shares;
    }

    private MapSqlParameterSource counted(String error) {
        return params().addValue("error", error, Types.VARCHAR).addValue("maxAttempts", LINK_ATTEMPTS)
                .addValue("firstWait", LINK_RETRY_WAIT.toSeconds());
    }

    // ---- care contexts

    // New ones start PENDING; an existing row keeps its status.
    public void ensureCareContexts(long individualId, String hipId, String patientReference, String hiType, List<NewCareContext> careContexts) {
        for (NewCareContext c : careContexts) {
            jdbc.update("insert into abdm_care_context (uuid, organisation_id, individual_id, hip_id, patient_reference, reference, display, hi_type, status) " +
                            "values (:uuid, :org, :ind, :hip, :patient, :ref, :display, :hiType, 'PENDING') " +
                            "on conflict (organisation_id, hip_id, reference) do update set display = excluded.display",
                    params().addValue("uuid", UUID.randomUUID().toString(), Types.VARCHAR).addValue("ind", individualId)
                            .addValue("hip", hipId, Types.VARCHAR).addValue("patient", patientReference, Types.VARCHAR)
                            .addValue("ref", c.reference(), Types.VARCHAR).addValue("display", c.display(), Types.VARCHAR)
                            .addValue("hiType", hiType, Types.VARCHAR));
        }
    }

    // A visit saved while linking on save is on: QUEUED for AbdmHousekeepingJob. A row already known as PENDING (seen by
    // discovery or listed) is queued too, and so is one given up as removed, as the visit saved done is the patient's
    // again, with every try ahead of it; one being linked, linked or failed keeps its status.
    public void queueCareContexts(long individualId, String hipId, String patientReference, String hiType, List<NewCareContext> careContexts) {
        String requeued = "(abdm_care_context.status = 'PENDING' or (abdm_care_context.status = 'FAILED_FINAL' and abdm_care_context.error = :removed))";
        for (NewCareContext c : careContexts) {
            jdbc.update("insert into abdm_care_context (uuid, organisation_id, individual_id, hip_id, patient_reference, reference, display, hi_type, status) " +
                            "values (:uuid, :org, :ind, :hip, :patient, :ref, :display, :hiType, 'QUEUED') " +
                            "on conflict (organisation_id, hip_id, reference) do update set display = excluded.display, " +
                            "status = case when " + requeued + " then 'QUEUED' else abdm_care_context.status end, " +
                            "error = case when " + requeued + " then null else abdm_care_context.error end, " +
                            "attempts = case when " + requeued + " then 0 else abdm_care_context.attempts end",
                    params().addValue("uuid", UUID.randomUUID().toString(), Types.VARCHAR).addValue("ind", individualId)
                            .addValue("hip", hipId, Types.VARCHAR).addValue("patient", patientReference, Types.VARCHAR)
                            .addValue("ref", c.reference(), Types.VARCHAR).addValue("display", c.display(), Types.VARCHAR)
                            .addValue("hiType", hiType, Types.VARCHAR).addValue("removed", VISIT_REMOVED, Types.VARCHAR));
        }
    }

    public List<CareContext> findCareContexts(long individualId, String hipId) {
        return jdbc.query("select * from abdm_care_context where organisation_id = :org and individual_id = :ind and hip_id = :hip order by id",
                params().addValue("ind", individualId).addValue("hip", hipId, Types.VARCHAR), CARE_CONTEXT);
    }

    public List<CareContext> findCareContextsByReferences(String hipId, Collection<String> references) {
        if (references == null || references.isEmpty()) return new ArrayList<>();
        return jdbc.query("select * from abdm_care_context where organisation_id = :org and hip_id = :hip and reference in (:refs) order by id",
                params().addValue("hip", hipId, Types.VARCHAR).addValue("refs", references), CARE_CONTEXT);
    }

    // linkRequestId null while the link token is still awaited.
    public void markLinkRequested(String hipId, Collection<String> references, String linkRequestId) {
        if (references == null || references.isEmpty()) return;
        jdbc.update("update abdm_care_context set status = 'LINK_REQUESTED', link_mode = 'HIP', link_request_id = :req, error = null, " +
                        "next_attempt_at = null, updated_at = now() " +
                        "where organisation_id = :org and hip_id = :hip and reference in (:refs)",
                params().addValue("hip", hipId, Types.VARCHAR).addValue("refs", references).addValue("req", linkRequestId, Types.VARCHAR));
    }

    // A link call's outcome for its visits still LINK_REQUESTED: one Eka's webhook has already settled keeps its status.
    public void settleLinkRequest(String linkRequestId, String status, String error) {
        jdbc.update("update abdm_care_context set status = :status, error = :error, updated_at = now() " +
                        "where organisation_id = :org and link_request_id = :req and status = 'LINK_REQUESTED'",
                params().addValue("req", linkRequestId, Types.VARCHAR).addValue("status", status, Types.VARCHAR)
                        .addValue("error", error, Types.VARCHAR));
    }

    // A visit already LINKED stays so whatever Eka says of a later link of it.
    public int markByLinkRequest(String linkRequestId, String status, String error) {
        return jdbc.update("update abdm_care_context set status = :status, error = :error, updated_at = now() " +
                        "where organisation_id = :org and link_request_id = :req and (status <> 'LINKED' or :status = 'LINKED')",
                params().addValue("req", linkRequestId, Types.VARCHAR).addValue("status", status, Types.VARCHAR)
                        .addValue("error", error, Types.VARCHAR));
    }

    // Never on a visit already LINKED: a failure Eka reports for a later link of it does not undo the link.
    public void markStatus(String hipId, Collection<String> references, String status, String error) {
        if (references == null || references.isEmpty()) return;
        jdbc.update("update abdm_care_context set status = :status, error = :error, updated_at = now() " +
                        "where organisation_id = :org and hip_id = :hip and reference in (:refs) and status <> 'LINKED'",
                params().addValue("hip", hipId, Types.VARCHAR).addValue("refs", references)
                        .addValue("status", status, Types.VARCHAR).addValue("error", error, Types.VARCHAR));
    }

    // Only rows still PENDING when this runs: a visit linked, queued on save or failed by another path in the meantime keeps
    // its status, and a queued one is still linked by the job.
    public void markLinkRequestedIfPending(String hipId, Collection<String> references, String error) {
        if (references == null || references.isEmpty()) return;
        jdbc.update("update abdm_care_context set status = 'LINK_REQUESTED', error = :error, updated_at = now() " +
                        "where organisation_id = :org and hip_id = :hip and reference in (:refs) and status = 'PENDING'",
                params().addValue("hip", hipId, Types.VARCHAR).addValue("refs", references).addValue("error", error, Types.VARCHAR));
    }

    public void markLinked(String hipId, Collection<String> references, String linkMode) {
        if (references == null || references.isEmpty()) return;
        jdbc.update("update abdm_care_context set status = 'LINKED', link_mode = :mode, error = null, updated_at = now() " +
                        "where organisation_id = :org and hip_id = :hip and reference in (:refs)",
                params().addValue("hip", hipId, Types.VARCHAR).addValue("refs", references).addValue("mode", linkMode, Types.VARCHAR));
    }

    // ---- user-initiated link requests

    public void insertLinkRequest(String transactionId, String linkReference, Long individualId, String abhaAddress,
                                  List<String> careContextRefs, String status, Instant expiresAt, String hipId) {
        jdbc.update("insert into abdm_link_request (organisation_id, transaction_id, link_reference, individual_id, abha_address, care_context_refs, " +
                        "status, expires_at, hip_id) values (:org, :tx, :ref, :ind, :address, cast(:refs as jsonb), :status, " +
                        "cast(:expires as timestamptz), :hip)",
                params().addValue("tx", transactionId, Types.VARCHAR).addValue("ref", linkReference, Types.VARCHAR)
                        .addValue("ind", individualId, Types.BIGINT).addValue("address", abhaAddress, Types.VARCHAR)
                        .addValue("refs", AbdmJson.write(AbdmJson.M.valueToTree(careContextRefs)), Types.VARCHAR)
                        .addValue("status", status, Types.VARCHAR).addValue("expires", AbdmFlows.iso(expiresAt), Types.VARCHAR)
                        .addValue("hip", hipId, Types.VARCHAR));
    }

    public Optional<LinkRequest> findLinkRequest(String linkReference) {
        if (linkReference == null) return Optional.empty();
        return one(jdbc.query("select * from abdm_link_request where organisation_id = :org and link_reference = :ref",
                params().addValue("ref", linkReference, Types.VARCHAR), LINK_REQUEST));
    }

    // Search limit for one mobile: past it, Avni cannot say that no one else on the number matches.
    public static final int PHONE_SEARCH_LIMIT = 20;

    // Live subjects whose phone, read as IndividualService.findPhoneNumber reads it (the PhoneNumber value first, else
    // the contact-number text), ends in these ten digits, of this gender letter and year of birth, and who hold no ABHA:
    // discovery searches by phone only when the asking ABHA matched no patient here, so one holding an ABHA is someone
    // else, such as a relative on the family phone. At most PHONE_SEARCH_LIMIT + 1 rows, so a caller can tell the limit
    // was passed. The year of birth is a date range, so the date-of-birth index (V1_391) narrows the rows read; the phone
    // has no index.
    static final String BORN_IN_YEAR = "i.date_of_birth >= :bornFrom and i.date_of_birth < :bornBefore";
    static final String PHONE_SEARCH_SQL = "select i.id, i.uuid, " + NAME + " as name from individual i left join gender g on g.id = i.gender_id " +
            "where i.organisation_id = :org and i.is_voided = false " +
            "and right(regexp_replace(coalesce(i.observations -> :pn ->> 'phoneNumber', i.observations ->> :text, ''), '[^0-9]', '', 'g'), 10) = :digits " +
            "and upper(left(g.name, 1)) = :gender and " + BORN_IN_YEAR + " " +
            "and not exists (select 1 from abha_link al where al.individual_id = i.id and al.is_voided = false) order by i.id limit :limit";

    public List<Candidate> findSubjectsByPhone(AbdmPatientPhones.PhoneConcepts concepts, String lastTenDigits, String genderLetter, int yearOfBirth) {
        if (concepts == null || (concepts.phoneNumberConceptUuid() == null && concepts.contactNumberConceptUuid() == null)
                || lastTenDigits == null || !lastTenDigits.matches("[0-9]{10}") || genderLetter == null) return new ArrayList<>();
        return jdbc.query(PHONE_SEARCH_SQL,
                params().addValue("pn", concepts.phoneNumberConceptUuid(), Types.VARCHAR)
                        .addValue("text", concepts.contactNumberConceptUuid(), Types.VARCHAR)
                        .addValue("digits", lastTenDigits, Types.VARCHAR).addValue("gender", genderLetter, Types.VARCHAR)
                        .addValue("bornFrom", LocalDate.of(yearOfBirth, 1, 1)).addValue("bornBefore", LocalDate.of(yearOfBirth + 1, 1, 1))
                        .addValue("limit", PHONE_SEARCH_LIMIT + 1),
                (rs, n) -> new Candidate(rs.getLong("id"), rs.getString("uuid"), rs.getString("name")));
    }

    // One more wrong code on a link request; returns how many so far.
    public int countLinkAttempt(long id) {
        Integer attempts = jdbc.queryForObject("update abdm_link_request set attempts = attempts + 1, updated_at = now() " +
                "where organisation_id = :org and id = :id returning attempts", params().addValue("id", id), Integer.class);
        return attempts == null ? 0 : attempts;
    }

    public void setLinkRequestStatus(long id, String status) {
        jdbc.update("update abdm_link_request set status = :status, updated_at = now() where organisation_id = :org and id = :id",
                params().addValue("id", id).addValue("status", status, Types.VARCHAR));
    }

    // ---- data flows (role HIP)

    public long insertDataFlow(String consentId, String transactionId, String requestId, String dataPushUrl, String status, String error) {
        Long id = jdbc.queryForObject("insert into abdm_data_flow (uuid, organisation_id, role, consent_id, transaction_id, request_id, data_push_url, status, error) " +
                        "values (:uuid, :org, 'HIP', :consentId, :tx, :req, :url, :status, :error) returning id",
                params().addValue("uuid", UUID.randomUUID().toString(), Types.VARCHAR).addValue("consentId", consentId, Types.VARCHAR)
                        .addValue("tx", transactionId, Types.VARCHAR).addValue("req", requestId, Types.VARCHAR)
                        .addValue("url", dataPushUrl, Types.VARCHAR).addValue("status", status, Types.VARCHAR)
                        .addValue("error", error, Types.VARCHAR), Long.class);
        return id == null ? 0 : id;
    }

    public void finishDataFlow(long id, String status, int entries, String error) {
        jdbc.update("update abdm_data_flow set status = :status, entries = :entries, error = :error, updated_at = now() where organisation_id = :org and id = :id",
                params().addValue("id", id).addValue("status", status, Types.VARCHAR).addValue("entries", entries)
                        .addValue("error", error, Types.VARCHAR));
    }

    // ---- plumbing

    private MapSqlParameterSource params() {
        return new MapSqlParameterSource("org", orgContext.organisationId());
    }

    private static <T> Optional<T> one(List<T> rows) {
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }

    static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }

    private static final RowMapper<Subject> SUBJECT = (rs, n) -> new Subject(rs.getLong("id"), rs.getString("uuid"), rs.getString("name"));

    private static final RowMapper<CareContext> CARE_CONTEXT = (rs, n) -> new CareContext(rs.getLong("id"), rs.getString("uuid"),
            rs.getLong("individual_id"), rs.getString("hip_id"), rs.getString("patient_reference"), rs.getString("reference"),
            rs.getString("display"), rs.getString("hi_type"), rs.getString("status"), rs.getString("link_mode"),
            rs.getString("link_request_id"), rs.getString("error"), instant(rs, "updated_at"));

    private static final RowMapper<LinkRequest> LINK_REQUEST = (rs, n) -> new LinkRequest(rs.getLong("id"), rs.getString("transaction_id"),
            rs.getString("link_reference"), nullableLong(rs, "individual_id"), rs.getString("abha_address"),
            AbdmFlows.texts(AbdmJson.read(rs.getString("care_context_refs")), null), rs.getString("status"), instant(rs, "expires_at"),
            rs.getString("hip_id"));

}
