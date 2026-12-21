package com.plzgraduate.myongjigraduatebe.deployment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.plzgraduate.myongjigraduatebe.user.domain.model.College;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * 직접 만든 최소 스키마와 합성 데이터로 V17을 검증한다. 스냅샷·운영 DB·Spring 기동을 쓰지 않는다.
 */
class LegacyMajorNameMigrationIntegrationTest {

    private static final String MIGRATION = "V17__rename_legacy_major_names.sql";
    private static final int LEGACY_ENTRY_YEAR = 20;
    private static final Map<String, String> EXPECTED = new LinkedHashMap<>();

    static {
        EXPECTED.put("국어국문학과", "국어국문학전공");
        EXPECTED.put("영어영문학과", "영어영문학전공");
        EXPECTED.put("중어중문학과", "중어중문학전공");
        EXPECTED.put("일어일문학과", "일어일문학전공");
        EXPECTED.put("문헌정보학과", "문헌정보학전공");
        EXPECTED.put("아랍지역학과", "아랍지역학전공");
        EXPECTED.put("행정학과", "행정학전공");
        EXPECTED.put("경제학과", "경제학전공");
        EXPECTED.put("정치외교학과", "정치외교학전공");
        EXPECTED.put("디지털미디어학과", "디지털미디어학부");
        EXPECTED.put("아동학과", "아동학전공");
        EXPECTED.put("청소년지도학과", "청소년지도학전공");
        EXPECTED.put("경영학과", "경영학전공");
    }

    @TempDir
    Path migrations;

    @DisplayName("새 전공명은 모두 해당 학번의 소속 단과대를 찾을 수 있고, 옛 전공명은 찾지 못한다.")
    @Test
    void currentNamesResolveCollegeButLegacyNamesDoNot() {
        EXPECTED.forEach((legacy, current) -> {
            assertThatCode(() -> College.findBelongingCollege(current, LEGACY_ENTRY_YEAR))
                .as(current).doesNotThrowAnyException();
            assertThatCode(() -> College.findBelongingCollege(legacy, LEGACY_ENTRY_YEAR))
                .as(legacy).isInstanceOf(IllegalArgumentException.class);
        });
    }

    @DisplayName("V17은 옛 전공명을 새 전공명으로 바꾸고, 바뀐 사용자만 revision을 올린다.")
    @Test
    void renamesLegacyMajorNames() throws Exception {
        Files.copy(Path.of("src/main/resources/db/migration", MIGRATION), migrations.resolve(MIGRATION));
        String password = UUID.randomUUID().toString();
        try (var mysql = new GenericContainer<>("mysql:8.4.8")
            .withExposedPorts(3306).withImagePullPolicy(ignored -> false).withReuse(false)
            .withEnv("MYSQL_DATABASE", "synthetic_legacy_major").withEnv("MYSQL_ROOT_PASSWORD", password)
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", 0), new ExposedPort(3306))))
            .waitingFor(Wait.forLogMessage(".*ready for connections.*port: 3306.*\\n", 1))
            .withStartupTimeout(Duration.ofMinutes(2))) {
            mysql.start();
            var dataSource = new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + mysql.getMappedPort(3306)
                + "/synthetic_legacy_major?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8",
                "root", password);
            var sql = new JdbcTemplate(dataSource);
            sql.execute("create table user (id bigint primary key, major varchar(255), dual_major varchar(255), "
                + "sub_major varchar(255), taken_lecture_revision bigint not null default 0) "
                + "engine=InnoDB default charset=utf8mb4 collate=utf8mb4_general_ci");
            long id = 1;
            for (String legacy : EXPECTED.keySet()) {
                sql.update("insert into user (id, major, taken_lecture_revision) values (?, ?, 3)", id++, legacy);
            }
            long dualOnly = id++;
            sql.update("insert into user (id, major, dual_major, taken_lecture_revision) values (?, '사학과', '경영학과', 5)", dualOnly);
            long unchanged = id++;
            sql.update("insert into user (id, major, dual_major, sub_major, taken_lecture_revision) "
                + "values (?, '경영학전공', '행정학전공', null, 7)", unchanged);
            long subOnly = id;
            sql.update("insert into user (id, major, sub_major, taken_lecture_revision) values (?, '법학과', '경제학과', 0)", subOnly);

            // Baseline 16은 이 합성 스키마만을 뜻하며 운영 설정과 무관하다.
            var flyway = Flyway.configure().dataSource(dataSource).locations("filesystem:" + migrations)
                .baselineOnMigrate(true).baselineVersion("16").load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
            flyway.validate();
            assertThat(flyway.migrate().migrationsExecuted).isZero();

            id = 1;
            for (String current : EXPECTED.values()) {
                assertThat(sql.queryForObject("select major from user where id = ?", String.class, id)).isEqualTo(current);
                assertThat(sql.queryForObject("select taken_lecture_revision from user where id = ?", Long.class, id)).isEqualTo(4);
                id++;
            }
            assertThat(sql.queryForMap("select major, dual_major, taken_lecture_revision from user where id = ?", dualOnly))
                .containsEntry("major", "사학과").containsEntry("dual_major", "경영학전공")
                .containsEntry("taken_lecture_revision", 6L);
            assertThat(sql.queryForMap("select major, dual_major, sub_major, taken_lecture_revision from user where id = ?", unchanged))
                .containsEntry("major", "경영학전공").containsEntry("dual_major", "행정학전공")
                .containsEntry("sub_major", null).containsEntry("taken_lecture_revision", 7L);
            assertThat(sql.queryForMap("select major, sub_major, taken_lecture_revision from user where id = ?", subOnly))
                .containsEntry("major", "법학과").containsEntry("sub_major", "경제학전공")
                .containsEntry("taken_lecture_revision", 1L);
            assertThat(sql.queryForObject("select count(*) from user where major in ("
                + String.join(",", EXPECTED.keySet().stream().map(name -> "'" + name + "'").toList()) + ")", Integer.class))
                .isZero();
        }
    }
}
