package com.plzgraduate.myongjigraduatebe.auth.infrastructure.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.plzgraduate.myongjigraduatebe.auth.infrastructure.adapter.persistence.entity.RefreshTokenJpaEntity;
import com.plzgraduate.myongjigraduatebe.auth.infrastructure.adapter.persistence.repository.RefreshTokenRepository;
import com.plzgraduate.myongjigraduatebe.support.PersistenceTestSupport;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RefreshTokenPersistenceAdapterTest extends PersistenceTestSupport {

    private static final Long USER_ID = 1L;
    private static final Long OTHER_USER_ID = 2L;

    @Autowired
    private RefreshTokenPersistenceAdapter refreshTokenPersistenceAdapter;
    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @DisplayName("저장한 리프레시 토큰으로 회원 ID를 조회한다.")
    @Test
    void saveAndFind() {
        refreshTokenPersistenceAdapter.saveRefreshToken("refresh-token", USER_ID);
        flushAndClear();

        assertThat(refreshTokenPersistenceAdapter.findByRefreshToken("refresh-token")).contains(USER_ID);
    }

    @DisplayName("토큰 원문이 아닌 SHA-256 해시를 저장하고 만료 시각을 15일 뒤로 기록한다.")
    @Test
    void storesHashAndExpiry() {
        LocalDateTime before = LocalDateTime.now();

        refreshTokenPersistenceAdapter.saveRefreshToken("refresh-token", USER_ID);
        flushAndClear();

        List<RefreshTokenJpaEntity> tokens = refreshTokenRepository.findAll();
        assertThat(tokens).hasSize(1);
        RefreshTokenJpaEntity token = tokens.get(0);
        assertThat(token.getTokenHash()).isEqualTo(sha256("refresh-token")).isNotEqualTo("refresh-token");
        assertThat(token.getUserId()).isEqualTo(USER_ID);
        assertThat(token.getExpiresAt())
            .isAfterOrEqualTo(before.plus(RefreshTokenPersistenceAdapter.REFRESH_TOKEN_TTL).minusSeconds(1))
            .isBeforeOrEqualTo(LocalDateTime.now().plus(RefreshTokenPersistenceAdapter.REFRESH_TOKEN_TTL).plusSeconds(1));
    }

    @DisplayName("저장하지 않은 토큰과 null 토큰은 조회되지 않는다.")
    @Test
    void unknownTokenIsEmpty() {
        refreshTokenPersistenceAdapter.saveRefreshToken("refresh-token", USER_ID);
        flushAndClear();

        assertThat(refreshTokenPersistenceAdapter.findByRefreshToken("other-token")).isEmpty();
        assertThat(refreshTokenPersistenceAdapter.findByRefreshToken(null)).isEmpty();
    }

    @DisplayName("만료된 토큰은 조회되지 않는다.")
    @Test
    void expiredTokenIsEmpty() {
        saveExpired("expired-token", USER_ID);
        flushAndClear();

        assertThat(refreshTokenPersistenceAdapter.findByRefreshToken("expired-token")).isEmpty();
    }

    @DisplayName("토큰 저장 시 해당 회원의 만료 토큰만 정리하고 유효 토큰과 다른 회원의 토큰은 유지한다.")
    @Test
    void saveRemovesOnlyExpiredTokensOfSameUser() {
        saveExpired("expired-token", USER_ID);
        saveExpired("other-expired-token", OTHER_USER_ID);
        refreshTokenPersistenceAdapter.saveRefreshToken("first-device", USER_ID);
        flushAndClear();

        refreshTokenPersistenceAdapter.saveRefreshToken("second-device", USER_ID);
        flushAndClear();

        assertThat(refreshTokenRepository.findByTokenHash(sha256("expired-token"))).isEmpty();
        assertThat(refreshTokenRepository.findByTokenHash(sha256("other-expired-token"))).isPresent();
        assertThat(refreshTokenPersistenceAdapter.findByRefreshToken("first-device")).contains(USER_ID);
        assertThat(refreshTokenPersistenceAdapter.findByRefreshToken("second-device")).contains(USER_ID);
    }

    @DisplayName("회원의 리프레시 토큰을 모두 삭제하고 다른 회원의 토큰은 유지한다.")
    @Test
    void deleteAllByUserId() {
        refreshTokenPersistenceAdapter.saveRefreshToken("first-device", USER_ID);
        refreshTokenPersistenceAdapter.saveRefreshToken("second-device", USER_ID);
        refreshTokenPersistenceAdapter.saveRefreshToken("other-user", OTHER_USER_ID);
        flushAndClear();

        refreshTokenPersistenceAdapter.deleteAllByUserId(USER_ID);
        flushAndClear();

        assertThat(refreshTokenPersistenceAdapter.findByRefreshToken("first-device")).isEmpty();
        assertThat(refreshTokenPersistenceAdapter.findByRefreshToken("second-device")).isEmpty();
        assertThat(refreshTokenPersistenceAdapter.findByRefreshToken("other-user")).contains(OTHER_USER_ID);
    }

    @DisplayName("토큰이 없는 회원의 삭제 요청은 아무 것도 지우지 않는다.")
    @Test
    void deleteAllByUserIdWithoutTokens() {
        refreshTokenPersistenceAdapter.saveRefreshToken("other-user", OTHER_USER_ID);
        flushAndClear();

        refreshTokenPersistenceAdapter.deleteAllByUserId(USER_ID);
        flushAndClear();

        assertThat(refreshTokenRepository.count()).isEqualTo(1);
    }

    private void saveExpired(String refreshToken, Long userId) {
        LocalDateTime now = LocalDateTime.now();
        refreshTokenRepository.save(RefreshTokenJpaEntity.builder()
            .tokenHash(sha256(refreshToken))
            .userId(userId)
            .expiresAt(now.minusSeconds(1))
            .createdAt(now.minusDays(16))
            .build());
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
