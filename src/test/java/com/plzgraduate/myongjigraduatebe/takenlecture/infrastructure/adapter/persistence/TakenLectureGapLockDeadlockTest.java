package com.plzgraduate.myongjigraduatebe.takenlecture.infrastructure.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.plzgraduate.myongjigraduatebe.lecture.domain.model.Lecture;
import com.plzgraduate.myongjigraduatebe.takenlecture.application.port.DeleteTakenLecturePort;
import com.plzgraduate.myongjigraduatebe.takenlecture.application.port.SaveTakenLecturePort;
import com.plzgraduate.myongjigraduatebe.takenlecture.application.port.TakenLectureRevisionPort;
import com.plzgraduate.myongjigraduatebe.takenlecture.domain.model.Semester;
import com.plzgraduate.myongjigraduatebe.takenlecture.domain.model.TakenLecture;
import com.plzgraduate.myongjigraduatebe.user.application.port.FindUserPort;
import com.plzgraduate.myongjigraduatebe.user.application.port.UpdateUserPort;
import com.plzgraduate.myongjigraduatebe.user.domain.model.User;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 성적표 등록의 "수강 내역 전체 삭제 → 재저장" 구간을 실제 MySQL(InnoDB)에서 두 트랜잭션으로 겹쳐 실행한다.
 * 실행 순서는 래치로 고정한다: T1 삭제 → T2 삭제 → T1 저장 → T2 저장.
 */
@ActiveProfiles("test")
@SpringBootTest
class TakenLectureGapLockDeadlockTest {

    private static final String LECTURE_ID = "GAPLOCK01";
    private static final String AUTH_PREFIX = "gaplock-";

    @Autowired
    private TakenLectureRevisionPort takenLectureRevisionPort;
    @Autowired
    private DeleteTakenLecturePort deleteTakenLecturePort;
    @Autowired
    private SaveTakenLecturePort saveTakenLecturePort;
    @Autowired
    private FindUserPort findUserPort;
    @Autowired
    private UpdateUserPort updateUserPort;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;

    private Long newUserA;
    private Long newUserB;

    @BeforeEach
    void setUp() {
        cleanUp();
        jdbc.update("insert into lecture (id, name, credit, duplicate_code, is_revoked) values (?, ?, 3, null, 0)",
            LECTURE_ID, "갭락테스트과목");
        Long existingUserId = insertUser("existing", "60000001");
        newUserA = insertUser("new-a", "60000002");
        newUserB = insertUser("new-b", "60000003");
        // 수강 내역이 있는 기존 회원: 신규 회원들은 이 회원의 마지막 행 뒤 같은 인덱스 간격에 놓인다
        for (int i = 0; i < 2; i++) {
            jdbc.update("insert into taken_lecture (user_id, lecture_id, year, semester, created_at, updated_at) "
                + "values (?, ?, 2024, 'FIRST', now(6), now(6))", existingUserId, LECTURE_ID);
        }
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete tl from taken_lecture tl join `user` u on tl.user_id = u.id where u.auth_id like ?",
            AUTH_PREFIX + "%");
        jdbc.update("delete from `user` where auth_id like ?", AUTH_PREFIX + "%");
        jdbc.update("delete from lecture where id = ?", LECTURE_ID);
    }

    @DisplayName("[기준선] user_id 범위 DELETE는 신규 회원 동시 첫 등록에서 Gap Lock 데드락을 낸다")
    @Test
    void rangeDeleteDeadlocksBetweenNewMembers() throws Exception {
        Outcome outcome = runInterleaved(newUserA, newUserB, this::rangeDeleteByUserId);

        assertThat(outcome.deadlocks()).hasSize(1);
    }

    @DisplayName("서로 다른 신규 회원이 동시에 첫 등록해도 데드락 없이 모두 저장된다")
    @Test
    void differentNewMembersRegisterConcurrently() throws Exception {
        Outcome outcome = runInterleaved(newUserA, newUserB, deleteTakenLecturePort::deleteAllTakenLecturesByUser);

        assertThat(outcome.errors).isEmpty();
        assertThat(outcome.t1SawT2Delete).isTrue();
        assertThat(countTakenLectures(newUserA)).isEqualTo(2);
        assertThat(countTakenLectures(newUserB)).isEqualTo(2);
    }

    @DisplayName("같은 신규 회원의 중복 제출은 회원 행 잠금으로 순서대로 처리되어 중복 저장되지 않는다")
    @Test
    void sameNewMemberDuplicateSubmitIsSerialized() throws Exception {
        Outcome outcome = runInterleaved(newUserA, newUserA, deleteTakenLecturePort::deleteAllTakenLecturesByUser);

        assertThat(outcome.errors).isEmpty();
        assertThat(outcome.t1SawT2Delete).isFalse();
        assertThat(countTakenLectures(newUserA)).isEqualTo(2);
    }

    /**
     * ParsingTextService와 같은 순서: 회원 행 잠금 → 회원 조회 → 회원 UPDATE → 수강 내역 삭제 → 수강 과목 저장.
     * T1은 삭제 후 T2의 삭제 완료를 최대 3초 기다린 뒤 저장하고, T2는 삭제 후 0.5초 쉬었다가 저장한다.
     */
    private Outcome runInterleaved(Long t1User, Long t2User, Consumer<User> deleter) throws InterruptedException {
        CountDownLatch t1Deleted = new CountDownLatch(1);
        CountDownLatch t2Deleted = new CountDownLatch(1);
        Outcome outcome = new Outcome();
        ExecutorService pool = Executors.newFixedThreadPool(2);

        Future<?> f1 = pool.submit(() -> tx().executeWithoutResult(status -> {
            User user = prepare(t1User);
            deleter.accept(user);
            t1Deleted.countDown();
            outcome.t1SawT2Delete = await(t2Deleted, 3);
            saveTakenLecturePort.saveTakenLectures(twoLectures(user));
        }));

        Future<?> f2 = pool.submit(() -> {
            await(t1Deleted, 10);
            tx().executeWithoutResult(status -> {
                User user = prepare(t2User);
                deleter.accept(user);
                t2Deleted.countDown();
                sleep(500);
                saveTakenLecturePort.saveTakenLectures(twoLectures(user));
            });
        });

        collect(f1, "T1", outcome);
        collect(f2, "T2", outcome);
        pool.shutdown();
        pool.awaitTermination(10, TimeUnit.SECONDS);
        return outcome;
    }

    private User prepare(Long userId) {
        takenLectureRevisionPort.lockForChange(userId);
        User user = findUserPort.findUserById(userId).orElseThrow();
        updateUserPort.updateUser(user);
        return user;
    }

    /** 수정 전 쿼리: DELETE FROM taken_lecture WHERE user_id = ? */
    private void rangeDeleteByUserId(User user) {
        jdbc.update("delete from taken_lecture where user_id = ?", user.getId());
    }

    private List<TakenLecture> twoLectures(User user) {
        Lecture lecture = Lecture.builder().id(LECTURE_ID).name("갭락테스트과목").credit(3).build();
        return List.of(
            TakenLecture.of(user, lecture, 2025, Semester.FIRST),
            TakenLecture.of(user, lecture, 2025, Semester.SECOND));
    }

    private Long insertUser(String suffix, String studentNumber) {
        String authId = AUTH_PREFIX + suffix;
        jdbc.update("insert into `user` (auth_id, password, student_number, entry_year, total_credit, taken_credit, "
                + "graduated, honors_college, transfer_credit, exchange_credit, created_at, updated_at) "
                + "values (?, 'pw', ?, 20, 0, 0, false, false, '0/0/0/0', '0', now(6), now(6))",
            authId, studentNumber);
        return jdbc.queryForObject("select id from `user` where auth_id = ?", Long.class, authId);
    }

    private int countTakenLectures(Long userId) {
        return jdbc.queryForObject("select count(*) from taken_lecture where user_id = ?", Integer.class, userId);
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactionManager);
    }

    private static boolean await(CountDownLatch latch, int seconds) {
        try {
            return latch.await(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void collect(Future<?> future, String name, Outcome outcome) throws InterruptedException {
        try {
            future.get(30, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            outcome.errors.add(name + ": " + causeChain(e));
        } catch (TimeoutException e) {
            outcome.errors.add(name + ": TIMEOUT");
        }
    }

    private static String causeChain(Throwable t) {
        List<String> chain = new ArrayList<>();
        for (Throwable c = t; c != null && chain.size() < 8; c = c.getCause()) {
            chain.add(c.getClass().getSimpleName() + "(" + c.getMessage() + ")");
        }
        return String.join(" <- ", chain);
    }

    private static class Outcome {
        volatile boolean t1SawT2Delete;
        final List<String> errors = Collections.synchronizedList(new ArrayList<>());

        List<String> deadlocks() {
            return errors.stream().filter(e -> e.contains("Deadlock found")).toList();
        }
    }
}
