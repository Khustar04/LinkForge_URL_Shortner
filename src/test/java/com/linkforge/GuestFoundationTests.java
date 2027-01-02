package com.linkforge;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GuestFoundationTests {
    private final String schema = "foundation_" + UUID.randomUUID().toString().replace("-", "");
    private Connection db;
    private String url;
    private String user;
    private String password;

    @BeforeEach
    void isolate() throws SQLException {
        Map<String, Supplier<Object>> settings = new HashMap<>();
        PostgresTestDatabase.configure(settings::put, System.getenv());
        url = settings.get("spring.datasource.url").get().toString();
        user = settings.get("spring.datasource.username").get().toString();
        password = settings.get("spring.datasource.password").get().toString();
        db = DriverManager.getConnection(url, user, password);
        execute("CREATE SCHEMA " + schema);
        db.setSchema(schema);
    }

    @AfterEach
    void release() throws SQLException {
        if (db == null) return;
        try (var connection = db) {
            if (!connection.getAutoCommit()) connection.rollback();
            connection.setAutoCommit(true);
            execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    private Flyway flyway(String target) {
        return Flyway.configure().dataSource(url, user, password).defaultSchema(schema)
                .schemas(schema).target(target).load();
    }

    private void execute(String sql) throws SQLException {
        try (var statement = db.createStatement()) {
            statement.execute(sql);
        }
    }

    private List<String> rows(String sql) throws SQLException {
        try (var statement = db.createStatement(); var result = statement.executeQuery(sql)) {
            var values = new ArrayList<String>();
            while (result.next()) values.add(result.getString(1));
            return values;
        }
    }

    private void reject(String state, String constraint, String sql) throws SQLException {
        db.setAutoCommit(false);
        try {
            var error = assertThrows(PSQLException.class, () -> {
                execute(sql);
                db.commit(); // includes deferred pairing failures
            });
            assertThat(error.getSQLState()).as(sql).isEqualTo(state);
            if (constraint != null) assertThat(error.getServerErrorMessage().getConstraint()).isEqualTo(constraint);
        } finally {
            db.rollback();
            db.setAutoCommit(true);
        }
    }

    private static final String IDENTITY = """
            INSERT INTO guest_identity(verifier,issued,expires)
            VALUES (sha256('fixture'),now(),now()+interval '720 hours')
            """;
    private static final String GUEST = """
            INSERT INTO urls(original_url,short_code,created_at,guest_id,deadline)
            VALUES ('https://example.test','TestG01',now(),1,now()+interval '360 hours');
            """;
    private static final String SUCCESS = """
            INSERT INTO guest_success VALUES
            (1, gen_random_uuid(), sha256('request'), 2, sha256('network'), now(), 'TestG01', 'https://s.test/TestG01')
            """;

    @Test
    void freshInstallValidatesAndNeverReapplies() throws SQLException {
        var f = flyway("latest");
        assertThat(f.migrate().migrationsExecuted).isEqualTo(7);
        f.validate();
        assertThat(f.migrate().migrationsExecuted).isZero();
        assertThat(rows("SELECT version FROM flyway_schema_history ORDER BY installed_rank"))
                .containsExactly("1","2","3","4","5","6","7");
        assertThat(rows("SELECT version FROM flyway_schema_history WHERE NOT success")).isEmpty();
        assertThat(rows("SELECT mode || epoch::text FROM guest_control")).containsExactly("A1");
    }

    private static final String CHECKED = GUEST + SUCCESS + "; SET CONSTRAINTS ALL IMMEDIATE; ";
    private static final String REATTACH = SUCCESS.replace("now()", "(SELECT created_at FROM urls)");

    private void assertCommitted(int urls, int successes) throws SQLException {
        try (var observer = DriverManager.getConnection(url, user, password)) {
            observer.setSchema(schema);
            try (var statement = observer.createStatement();
                 var result = statement.executeQuery("""
                         SELECT (SELECT count(*) FROM urls), (SELECT count(*) FROM guest_success),
                                (SELECT count(*) FROM guest_success s JOIN urls u
                                   ON s.code=u.short_code AND s.guest_id=u.guest_id AND s.at_time=u.created_at)
                         """)) {
                assertThat(result.next()).isTrue();
                assertThat(result.getInt(1)).isEqualTo(urls);
                assertThat(result.getInt(2)).isEqualTo(successes);
                assertThat(result.getInt(3)).isEqualTo(successes);
            }
        }
    }

    private void preparePair() throws SQLException {
        flyway("latest").migrate();
        execute(IDENTITY);
    }

    @Test // P112-PAIR-01
    void earlyChecksCannotReleaseTheNewLedgerEvenAfterDiscardingTemporaryState() throws SQLException {
        preparePair();
        for (String sql : List.of(CHECKED, "SAVEPOINT child; " + CHECKED + "RELEASE child; DISCARD TEMP; ")) {
            reject("23514", "guest_birth_immutable", sql + "DELETE FROM guest_success");
            assertCommitted(0, 0);
        }
        reject("23514", "guest_success_immutable", CHECKED + "TRUNCATE guest_success");
        assertCommitted(0, 0);
    }

    @Test // P112-PAIR-02
    void ledgerIsImmutableIncludingReplayAndAccountingFields() throws SQLException {
        preparePair();
        execute(IDENTITY.replace("sha256('fixture')", "NULL"));
        for (String edit : List.of("guest_id=2", "at_time=at_time+interval '1 second'",
                "request_id=gen_random_uuid()", "short_url='changed'", "fingerprint=sha256('other')",
                "ip_kid=3", "ip_tag=sha256('other')")) {
            reject("23514", "guest_success_immutable", CHECKED + "UPDATE guest_success SET " + edit);
            assertCommitted(0, 0);
        }
        reject("23514", "guest_success_immutable", GUEST + SUCCESS
                + "; UPDATE guest_success SET fingerprint=sha256('changed')");
        reject("23514", "guest_success_immutable", CHECKED
                + "INSERT INTO urls(original_url,short_code,created_at) VALUES('https://example.test','Other',now());"
                + "UPDATE guest_success SET code='Other'");
        assertCommitted(0, 0);
    }

    @Test // P112-PAIR-03
    void earlyChecksCannotReleaseTheGuestUrl() throws SQLException {
        preparePair();
        execute(IDENTITY.replace("sha256('fixture')", "NULL"));
        for (String edit : List.of("guest_id=2", "created_at=created_at-interval '1 second'",
                "guest_id=NULL,deadline=NULL", "original_url='https://example.test/changed'")) {
            reject("23514", "guest_birth_immutable", CHECKED + "UPDATE urls SET " + edit);
            assertCommitted(0, 0);
        }
        reject("23503", "guest_success_code_fkey", CHECKED + "UPDATE urls SET short_code='Changed'");
        assertCommitted(0, 0);
    }

    @Test // P112-PAIR-04
    void preexistingScratchAndShadowLedgerCannotSupplyEvidence() throws SQLException {
        preparePair();
        for (String columns : List.of("url_id bigint primary key", "bad text")) {
            reject("23514", "guest_birth_marker", "CREATE TEMP TABLE linkforge_birth (" + columns + ");" + GUEST);
            assertCommitted(0, 0);
        }
        // An unqualified ledger lookup would resolve to this shadow on the same connection.
        reject("23514", "guest_birth_pair", "CREATE TEMP TABLE guest_success AS SELECT * FROM guest_success;"
                + GUEST + SUCCESS);
        assertCommitted(0, 0);
    }

    @Test // P112-PAIR-05
    void successfulCommitClearsEvidenceAndTheSameConnectionCanAllocateAgain() throws SQLException {
        preparePair();
        var pid = rows("SELECT pg_backend_pid()");
        execute(GUEST + SUCCESS);
        assertCommitted(1, 1);
        assertThat(rows("SELECT url_id FROM pg_temp.linkforge_birth")).isEmpty();
        execute((GUEST + SUCCESS).replace("TestG01", "TestG02"));
        assertThat(rows("SELECT pg_backend_pid()")).isEqualTo(pid);
        assertCommitted(2, 2);
    }

    @Test // P112-PAIR-06
    void failedCommitRollsBackMarkersOnAnAlreadyUsedConnection() throws SQLException {
        preparePair();
        var pid = rows("SELECT pg_backend_pid()");
        execute(GUEST + SUCCESS);
        reject("23514", "guest_birth_pair", GUEST.replace("TestG01", "TestG02"));
        assertCommitted(1, 1);
        assertThat(rows("SELECT url_id FROM pg_temp.linkforge_birth")).isEmpty();
        execute((GUEST + SUCCESS).replace("TestG01", "TestG02"));
        assertThat(rows("SELECT pg_backend_pid()")).isEqualTo(pid);
        assertCommitted(2, 2);
    }

    @Test // P112-PAIR-07
    void laterRetentionCanRemoveOnlyTheExpiredSuccess() throws SQLException {
        preparePair();
        execute((GUEST + SUCCESS).replace("now()", "(now()-interval '25 hours')"));
        assertCommitted(1, 1);
        execute("DELETE FROM guest_success WHERE at_time <= now()-interval '24 hours'");
        assertCommitted(1, 0);
        assertThat(rows("SELECT short_code FROM urls")).containsExactly("TestG01");
    }

    @Test // P112-PAIR-08
    void anUpdateToAnOlderUrlCannotMintFreshInsertEvidence() throws SQLException {
        preparePair();
        execute(GUEST + SUCCESS);
        execute("DELETE FROM guest_success");
        reject("23514", "guest_birth_pair", "UPDATE urls SET deadline=deadline+interval '1 hour';" + REATTACH);
        assertCommitted(1, 0);
        reject("23514", "guest_birth_marker", "DISCARD TEMP; CREATE TEMP TABLE linkforge_birth(url_id bigint);"
                + "INSERT INTO linkforge_birth SELECT id FROM urls;" + REATTACH);
        assertCommitted(1, 0);
    }

    private List<String> snapshot() throws SQLException {
        var data = rows("SELECT row_to_json(u)::text FROM users u ORDER BY id");
        data.addAll(rows("SELECT row_to_json(u)::text FROM (SELECT id,original_url,short_code,created_at,"
                + "user_id,expires_at,deleted_at FROM urls ORDER BY id) u"));
        data.addAll(rows("SELECT row_to_json(c)::text FROM click_events c ORDER BY id"));
        data.addAll(rows("SELECT checksum::text FROM flyway_schema_history WHERE installed_rank <= 5 ORDER BY installed_rank"));
        return data;
    }

    @Test
    void case18PreservesEveryV5ValueAndRelationship() throws SQLException {
        flyway("5").migrate();
        execute("""
                INSERT INTO users(name,email,password_hash,created_at)
                VALUES ('A','a@example.test','fixture',now()),('B','b@example.test','fixture',now());
                INSERT INTO urls(original_url,short_code,created_at,user_id,expires_at,deleted_at) VALUES
                ('https://example.test/1','Legacy1',now(),null,null,null),
                ('https://example.test/2','legacy1',now(),1,null,null),
                ('https://example.test/3','expired',now(),2,now()-interval '1 hour',null),
                ('https://example.test/4','Deleted',now(),1,null,now());
                INSERT INTO click_events(url_id,clicked_at,referrer_domain,browser,operating_system,device_type)
                SELECT id,now(),'example.test','Other','Other','Other' FROM urls
                """);
        var before = snapshot();
        assertThat(flyway("latest").migrate().migrationsExecuted).isEqualTo(2);
        flyway("latest").validate();
        assertThat(snapshot()).isEqualTo(before);
        assertThat(rows("SELECT id FROM urls WHERE guest_id IS NOT NULL OR reserved")).isEmpty();
        reject("23505","urls_short_code_key",GUEST.replace("TestG01","Legacy1").replace(",1,",",null,")
                .replace("now()+interval '360 hours'", "null"));
        reject("23503","click_events_url_fk","DELETE FROM urls WHERE id=1");
        reject("23503","urls_user_id_fkey","DELETE FROM users WHERE id=1");
    }

    @Test
    void transactionalV7FailureLeavesV6IntactAndRetryable() throws SQLException {
        flyway("6").migrate();
        execute("INSERT INTO urls(original_url,short_code,created_at) VALUES ('https://example.test','Old',now())");
        var before = snapshot();
        execute("CREATE TABLE receipt_cleanup (id int)");
        assertThatThrownBy(() -> flyway("latest").migrate()).isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("receipt_cleanup");
        assertThat(rows("SELECT to_regclass('"+schema+".guest_success') IS NULL")).containsExactly("t");
        assertThat(rows("SELECT version FROM flyway_schema_history WHERE NOT success OR version='7'")).isEmpty();
        assertThat(snapshot()).isEqualTo(before);
        execute("DROP TABLE receipt_cleanup");
        assertThat(flyway("latest").migrate().migrationsExecuted).isOne();
        flyway("latest").validate();
    }

    @Test
    void rev13HistoricalMarkerCannotDisappearOrDowngrade() throws SQLException {
        flyway("latest").migrate();
        reject("23505","guest_control_pkey","INSERT INTO guest_control SELECT * FROM guest_control");
        reject("23514","guest_control_transition","UPDATE guest_control SET mode='X',epoch=2");
        // Historical fixture in this test schema only. No server uses this schema.
        execute("UPDATE guest_control SET mode='B',epoch=2");
        for (String statement : List.of("UPDATE guest_control SET mode='A',epoch=3",
                "UPDATE guest_control SET mode='C'", "DELETE FROM guest_control","TRUNCATE guest_control")) {
            reject("23514","guest_control_transition",statement);
            assertThat(rows("SELECT mode || epoch::text FROM guest_control")).containsExactly("B2");
        }
    }

    @Test
    void identityAndOwnershipRejectInvalidNullableShapes() throws SQLException {
        flyway("latest").migrate();
        execute(IDENTITY);
        reject("23505","guest_identity_verifier_key",IDENTITY);
        reject("23514","identity_duration",IDENTITY.replace("720","719"));
        reject("23514","identity_revocation","UPDATE guest_identity SET revoked=issued-interval '1 second'");
        reject("23514","mac32_check",IDENTITY.replace("sha256('fixture')","'x'"));
        execute(IDENTITY.replace("sha256('fixture')","NULL"));
        execute(IDENTITY.replace("sha256('fixture')","NULL"));
        execute("INSERT INTO users(name,email,password_hash,created_at) VALUES ('A','a@example.test','fixture',now())");
        execute(GUEST + SUCCESS);
        for (String edit : List.of("user_id=1","creator_kid=1","creator_tag=sha256('tag')","deadline=NULL",
                "guest_id=NULL","deadline=created_at","reserved=true","inactive_at=deadline","expires_at=now()","deleted_at=now()")) {
            reject("23514","ownership_shape","UPDATE urls SET "+edit);
        }
        reject("23503","urls_guest_fk","UPDATE urls SET guest_id=999");
        reject("23502",null,"UPDATE urls SET original_url=NULL");
        reject("23502",null,"UPDATE urls SET created_at=NULL");
        assertThat(rows("SELECT short_code FROM urls WHERE guest_id=1 AND NOT reserved AND user_id IS NULL"))
                .containsExactly("TestG01");
    }

    @Test
    void deferredBirthRejectsMissingMismatchedAndReattachedSuccess() throws SQLException {
        flyway("latest").migrate();
        execute(IDENTITY);
        reject("23514","guest_birth_pair",GUEST);
        reject("23514","guest_birth_pair",GUEST + SUCCESS.replace("now()", "now()+interval '1 second'"));
        reject("23503","guest_success_code_fkey",SUCCESS);
        reject("23514","mac32_check",GUEST + SUCCESS.replace("sha256('network')","'x'"));
        reject("23514","mac32_check",GUEST + SUCCESS.replace("sha256('request')","'x'"));
        assertThat(rows("SELECT id FROM urls")).isEmpty();
        assertThat(rows("SELECT code FROM guest_success")).isEmpty();
        execute(GUEST + SUCCESS);
        reject("23505","guest_success_pkey",GUEST.replace("TestG01","Other")
                + "INSERT INTO guest_success SELECT guest_id,request_id,fingerprint,ip_kid,ip_tag,now(),'Other','https://s.test/Other' FROM guest_success");
        assertThat(rows("SELECT short_code FROM urls")).containsExactly("TestG01");
        execute("DELETE FROM guest_success");
        reject("23514","guest_birth_pair",SUCCESS.replace("now()","(SELECT created_at FROM urls)"));
        assertThat(rows("SELECT code FROM guest_success")).isEmpty();
        assertThat(rows("SELECT short_code FROM urls")).containsExactly("TestG01");
    }

    @Test
    void metadataKeysAndParentsSurviveFailedWrites() throws SQLException {
        flyway("latest").migrate();
        execute(IDENTITY);
        execute(GUEST + SUCCESS);
        execute("INSERT INTO guest_activity(url_id,accepted) VALUES(1,now()),(1,now())");
        execute("INSERT INTO guest_repeat VALUES(1,1,sha256('visitor'),now())");
        execute("INSERT INTO guest_sweep VALUES(1,now(),now())");
        reject("23505","guest_repeat_pkey","INSERT INTO guest_repeat SELECT * FROM guest_repeat");
        reject("23505","guest_sweep_pkey","INSERT INTO guest_sweep SELECT * FROM guest_sweep");
        for (String table : List.of("guest_activity","guest_repeat","guest_sweep")) {
            reject("23503",table+"_url_id_fkey","UPDATE "+table+" SET url_id=999");
        }
        assertThat(rows("SELECT id FROM guest_activity WHERE url_id=1 ORDER BY accepted DESC,id DESC"))
                .containsExactly("2","1");
        assertThat(rows("SELECT url_id FROM guest_repeat")).containsExactly("1");
        assertThat(rows("SELECT url_id FROM guest_sweep")).containsExactly("1");
    }

    @Test
    void claimSnapshotsAreBoundedAndAccountScoped() throws SQLException {
        flyway("latest").migrate();
        execute("""
                INSERT INTO users(name,email,password_hash,created_at)
                VALUES ('A','a@example.test','fixture',now()),('B','b@example.test','fixture',now());
                INSERT INTO claim_receipt VALUES(1,gen_random_uuid(),sha256('request'),now(),ARRAY['A']);
                INSERT INTO claim_receipt SELECT 2,request_id,fingerprint,claimed,
                  ARRAY(SELECT i::text FROM generate_series(1,100) i) FROM claim_receipt
                """);
        reject("23505","claim_receipt_pkey","INSERT INTO claim_receipt SELECT * FROM claim_receipt");
        reject("23503","claim_receipt_account_fkey","UPDATE claim_receipt SET account=999 WHERE account=1");
        reject("23514","receipt_size","UPDATE claim_receipt SET codes='{}'");
        reject("23514","receipt_size","UPDATE claim_receipt SET codes=array_fill('a'::varchar,ARRAY[101])");
        reject("23514","mac32_check","UPDATE claim_receipt SET fingerprint='bad'");
        assertThat(rows("SELECT cardinality(codes) FROM claim_receipt ORDER BY account")).containsExactly("1","100");
    }

    @Test
    void catalogHasOnlyApprovedGuestFieldsValidatedConstraintsAndIndexes() throws SQLException {
        flyway("latest").migrate();
        assertThat(rows("""
                SELECT table_name || ':' || string_agg(column_name,',' ORDER BY ordinal_position)
                FROM information_schema.columns WHERE table_schema=current_schema()
                  AND (table_name LIKE 'guest_%' OR table_name IN ('claim_receipt','urls')) GROUP BY table_name
                """)).containsExactlyInAnyOrder(
                "guest_control:singleton,mode,epoch,reader_floor,policy_digest",
                "guest_identity:id,verifier,issued,expires,revoked",
                "guest_success:guest_id,request_id,fingerprint,ip_kid,ip_tag,at_time,code,short_url",
                "guest_repeat:url_id,kid,visitor,accepted",
                "guest_activity:id,url_id,accepted",
                "guest_sweep:url_id,first_queued,queued",
                "claim_receipt:account,request_id,fingerprint,claimed,codes",
                "urls:id,original_url,short_code,created_at,user_id,expires_at,deleted_at,guest_id,reserved,deadline,inactive_at,creator_tag,creator_kid");
        assertThat(rows("""
                SELECT conname FROM pg_constraint WHERE connamespace=current_schema()::regnamespace
                AND (NOT convalidated OR (contype='f' AND (confdeltype<>'a' OR confupdtype<>'a')))
                """)).isEmpty();
        assertThat(rows("SELECT indexname FROM pg_indexes WHERE schemaname=current_schema()"))
                .contains("due_guest","purge_guest","by_guest","creator_cleanup","expired_identity",
                        "guest_count","network_count","success_cleanup","recent_three","repeat_cleanup",
                        "click_purge","sweep_age","receipt_cleanup");
        assertThat(rows("SELECT indexdef FROM pg_indexes WHERE schemaname=current_schema() AND indexname='recent_three'"))
                .singleElement().asString().contains("(url_id, accepted DESC, id DESC)");
    }
}
