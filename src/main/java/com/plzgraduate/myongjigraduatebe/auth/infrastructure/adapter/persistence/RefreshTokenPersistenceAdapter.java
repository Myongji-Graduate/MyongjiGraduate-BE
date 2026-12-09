package com.plzgraduate.myongjigraduatebe.auth.infrastructure.adapter.persistence;

import com.plzgraduate.myongjigraduatebe.auth.application.port.DeleteRefreshTokenPort;
import com.plzgraduate.myongjigraduatebe.auth.application.port.FindRefreshTokenPort;
import com.plzgraduate.myongjigraduatebe.auth.application.port.SaveRefreshTokenPort;
import com.plzgraduate.myongjigraduatebe.auth.infrastructure.adapter.persistence.entity.RefreshTokenJpaEntity;
import com.plzgraduate.myongjigraduatebe.auth.infrastructure.adapter.persistence.repository.RefreshTokenRepository;
import com.plzgraduate.myongjigraduatebe.core.meta.PersistenceAdapter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;

@PersistenceAdapter
@RequiredArgsConstructor
public class RefreshTokenPersistenceAdapter implements FindRefreshTokenPort, SaveRefreshTokenPort,
    DeleteRefreshTokenPort {

    static final Duration REFRESH_TOKEN_TTL = Duration.ofDays(15);

    private final RefreshTokenRepository refreshTokenRepository;

    @Override
    @Transactional
    public void saveRefreshToken(String refreshToken, Long userId) {
        LocalDateTime now = LocalDateTime.now();
        deleteByIds(refreshTokenRepository.findExpiredIdsByUserId(userId, now));
        refreshTokenRepository.save(RefreshTokenJpaEntity.builder()
            .tokenHash(hash(refreshToken))
            .userId(userId)
            .expiresAt(now.plus(REFRESH_TOKEN_TTL))
            .createdAt(now)
            .build());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> findByRefreshToken(String refreshToken) {
        if (refreshToken == null) {
            return Optional.empty();
        }
        LocalDateTime now = LocalDateTime.now();
        return refreshTokenRepository.findByTokenHash(hash(refreshToken))
            .filter(token -> token.getExpiresAt().isAfter(now))
            .map(RefreshTokenJpaEntity::getUserId);
    }

    @Override
    @Transactional
    public void deleteAllByUserId(Long userId) {
        deleteByIds(refreshTokenRepository.findIdsByUserId(userId));
    }

    // user_id 범위 DELETE는 지울 행이 없어도 Gap Lock을 걸어, 같은 트랜잭션의 INSERT와 만나면
    // 동시에 처음 로그인하는 회원끼리 데드락이 날 수 있다. id를 조회해 PK로만 지우고, 없으면 DELETE를 보내지 않는다.
    private void deleteByIds(List<Long> ids) {
        if (ids.isEmpty()) {
            return;
        }
        refreshTokenRepository.deleteAllByIdIn(ids);
    }

    private static String hash(String refreshToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(refreshToken.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
